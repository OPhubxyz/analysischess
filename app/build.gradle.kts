import java.io.FileOutputStream
import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mychess.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mychess.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }

    packaging {
        jniLibs {
            // Required on Android 10+ so libstockfish.so is extracted to nativeLibraryDir
            // where ProcessBuilder can execute it under W^X restrictions.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
}

/**
 * Downloads the official Stockfish 19 (sf_19) Android binary and installs it as
 * app/src/main/jniLibs/<abi>/libstockfish.so so Android can execute it natively.
 *
 * Usage:
 *   ./gradlew downloadStockfish19                   (downloads arm64-v8a)
 *   ./gradlew downloadStockfish19 -PincludeArmv7=true (also downloads armeabi-v7a)
 */
tasks.register("downloadStockfish19") {
    group = "stockfish"
    description = "Download official Stockfish 19 Android binaries into jniLibs"

    val sfTag = "sf_19"
    val baseUrl = "https://github.com/official-stockfish/Stockfish/releases/download/$sfTag"
    val cacheDir = rootProject.file(".stockfish-cache")
    val jniLibsDir = file("src/main/jniLibs")
    val includeArmv7 = project.findProperty("includeArmv7")?.toString()?.toBoolean() ?: false

    val targets = buildList {
        add("arm64-v8a" to "stockfish-android-arm64-universal.tar.gz")
        if (includeArmv7) {
            add("armeabi-v7a" to "stockfish-android-armv7-neon.tar.gz")
        }
    }

    doLast {
        cacheDir.mkdirs()
        targets.forEach { (abi, archiveName) ->
            val outSo = File(jniLibsDir, "$abi/libstockfish.so")
            if (outSo.exists() && outSo.length() > 10_000_000L) {
                println("Stockfish 19 ($abi) already present: ${outSo.absolutePath}")
                return@forEach
            }

            val archiveFile = File(cacheDir, archiveName)
            if (!archiveFile.exists() || archiveFile.length() < 10_000_000L) {
                val url = "$baseUrl/$archiveName"
                println("Downloading Stockfish 19 ($abi) from $url ...")
                URI.create(url).toURL().openStream().use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }

            val extractDir = File(cacheDir, "extract-$abi")
            if (extractDir.exists()) extractDir.deleteRecursively()
            extractDir.mkdirs()

            copy {
                from(tarTree(resources.gzip(archiveFile)))
                into(extractDir)
            }

            val binary = extractDir.walkTopDown()
                .filter { it.isFile && it.name.contains("stockfish") && !it.name.endsWith(".txt") && !it.name.endsWith(".md") && !it.name.endsWith(".nnue") }
                .maxByOrNull { it.length() }
                ?: error("Could not locate Stockfish binary inside $archiveName")

            outSo.parentFile.mkdirs()
            binary.copyTo(outSo, overwrite = true)
            outSo.setExecutable(true)
            println("Installed Stockfish 19 ($abi) -> ${outSo.absolutePath} (${outSo.length() / (1024 * 1024)} MB)")
        }
    }
}
