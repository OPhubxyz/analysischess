package com.mychess.app.engine

import android.content.Context
import android.util.Log
import com.mychess.app.model.AnalysisResult
import com.mychess.app.model.ChessMove
import com.mychess.app.model.PvLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * UCI client wrapper for Stockfish 19 running as a native Android subprocess.
 *
 * The engine binary is loaded from:
 *   1. `nativeLibraryDir/libstockfish.so` (recommended for Android 10+ W^X compliance)
 *   2. `filesDir/stockfish` (fallback if user imported a binary manually)
 */
class StockfishEngine(private val context: Context) {

    private var process: Process? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null

    private val mutex = Mutex()

    @Volatile
    var engineName: String = "Stockfish 19"
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    private var stopRequested: Boolean = false

    @Volatile
    private var lastBinaryPath: String? = null

    data class EngineAvailability(
        val available: Boolean,
        val binaryPath: String?,
        val message: String
    )

    fun checkAvailability(): EngineAvailability {
        val candidate = locateBinary()
        return if (candidate != null) {
            EngineAvailability(
                available = true,
                binaryPath = candidate.absolutePath,
                message = "Sẵn sàng: ${candidate.name} (${candidate.length() / (1024 * 1024)} MB)"
            )
        } else {
            EngineAvailability(
                available = false,
                binaryPath = null,
                message = "Chưa tích hợp binary Stockfish 19 (libstockfish.so). Hãy build bằng task Gradle downloadStockfish19 hoặc CI GitHub Actions."
            )
        }
    }

    private fun locateBinary(): File? {
        val nativeLib = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")
        if (nativeLib.exists() && nativeLib.length() > 1_000_000L) {
            return nativeLib
        }

        val fallback = File(context.filesDir, "stockfish")
        if (fallback.exists() && fallback.length() > 1_000_000L) {
            if (!fallback.canExecute()) fallback.setExecutable(true)
            return fallback
        }

        return null
    }

    suspend fun start(
        threads: Int = 2,
        hashMb: Int = 64,
        multiPv: Int = 2
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (isRunning && process?.isAlive == true) {
                configureLocked(threads, hashMb, multiPv)
                return@withContext Result.success(engineName)
            }

            val binary = locateBinary()
                ?: return@withContext Result.failure(
                    IllegalStateException("Không tìm thấy binary Stockfish 19 (libstockfish.so).")
                )

            try {
                lastBinaryPath = binary.absolutePath
                val pb = ProcessBuilder(binary.absolutePath)
                pb.redirectErrorStream(true)
                pb.directory(context.filesDir)
                val proc = pb.start()

                process = proc
                reader = BufferedReader(InputStreamReader(proc.inputStream))
                writer = BufferedWriter(OutputStreamWriter(proc.outputStream))

                sendLocked("uci")
                var gotUciOk = false
                while (true) {
                    val line = reader?.readLine() ?: break
                    if (line.startsWith("id name ")) {
                        engineName = line.removePrefix("id name ").trim()
                    }
                    if (line == "uciok") {
                        gotUciOk = true
                        break
                    }
                }

                if (!gotUciOk) {
                    stopLocked()
                    return@withContext Result.failure(
                        IllegalStateException("Stockfish không phản hồi 'uciok'.")
                    )
                }

                isRunning = true
                configureLocked(threads, hashMb, multiPv)
                Log.i(TAG, "Started engine: $engineName from ${binary.absolutePath}")
                Result.success(engineName)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start Stockfish 19", e)
                stopLocked()
                Result.failure(e)
            }
        }
    }

    private fun configureLocked(threads: Int, hashMb: Int, multiPv: Int) {
        sendLocked("setoption name Threads value ${threads.coerceIn(1, 8)}")
        sendLocked("setoption name Hash value ${hashMb.coerceIn(16, 512)}")
        sendLocked("setoption name MultiPV value ${multiPv.coerceIn(1, 5)}")
        sendLocked("isready")
        waitForReadyLocked()
    }

    private fun waitForReadyLocked() {
        while (true) {
            val line = reader?.readLine() ?: break
            if (line == "readyok") break
        }
    }

    fun requestStop() {
        stopRequested = true
        try {
            writer?.apply {
                write("stop\n")
                flush()
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Analyzes [fen] with Stockfish 19 and calls [onUpdate] on intermediate depth updates.
     */
    suspend fun analyze(
        fen: String,
        depth: Int = 16,
        moveTimeMs: Int = 1500,
        multiPv: Int = 2,
        threads: Int = 2,
        hashMb: Int = 64,
        onUpdate: ((AnalysisResult) -> Unit)? = null
    ): Result<AnalysisResult> = withContext(Dispatchers.IO) {
        // Ensure engine is started
        if (!isRunning || process?.isAlive != true) {
            val started = start(threads, hashMb, multiPv)
            if (started.isFailure) {
                return@withContext Result.failure(
                    started.exceptionOrNull() ?: IllegalStateException("Engine start failed")
                )
            }
        }

        // Interrupt any previous search before acquiring the mutex
        requestStop()

        mutex.withLock {
            stopRequested = false
            try {
                configureLocked(threads, hashMb, multiPv)
                sendLocked("position fen $fen")
                sendLocked("go depth ${depth.coerceIn(1, 40)} movetime ${moveTimeMs.coerceIn(200, 30000)}")

                val pvMap = ConcurrentHashMap<Int, PvLine>()
                var bestMove: ChessMove? = null
                var ponderMove: ChessMove? = null
                var lastEmitTime = 0L

                while (true) {
                    val line = reader?.readLine() ?: break

                    if (line.startsWith("info ") && line.contains(" pv ")) {
                        parseInfoLine(line)?.let { pv ->
                            pvMap[pv.multiPvIndex] = pv
                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 150L && onUpdate != null) {
                                lastEmitTime = now
                                val snapshot = buildResult(fen, pvMap, null, null, isFinal = false)
                                onUpdate(snapshot)
                            }
                        }
                    } else if (line.startsWith("bestmove ")) {
                        val tokens = line.split(Regex("\\s+"))
                        bestMove = ChessMove.parseUci(tokens.getOrNull(1))
                        val ponderIdx = tokens.indexOf("ponder")
                        if (ponderIdx != -1) {
                            ponderMove = ChessMove.parseUci(tokens.getOrNull(ponderIdx + 1))
                        }
                        break
                    }
                }

                val finalResult = buildResult(fen, pvMap, bestMove, ponderMove, isFinal = true)
                onUpdate?.invoke(finalResult)
                Result.success(finalResult)
            } catch (ce: CancellationException) {
                requestStop()
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Analysis error for FEN: $fen", e)
                Result.failure(e)
            }
        }
    }

    private fun buildResult(
        fen: String,
        pvMap: Map<Int, PvLine>,
        bestMoveOverride: ChessMove?,
        ponderMove: ChessMove?,
        isFinal: Boolean
    ): AnalysisResult {
        val lines = pvMap.values.sortedBy { it.multiPvIndex }
        val top = lines.firstOrNull()
        val bestMove = bestMoveOverride ?: top?.bestMove
        return AnalysisResult(
            fen = fen,
            engineName = engineName,
            bestMove = bestMove,
            ponderMove = ponderMove,
            scoreText = top?.scoreText ?: "0.00",
            scoreCp = top?.scoreCp,
            mateIn = top?.mateIn,
            depth = top?.depth ?: 0,
            nodes = top?.nodes ?: 0L,
            nps = top?.nps ?: 0L,
            pvText = top?.moves?.take(6)?.joinToString(" ") ?: "",
            lines = lines,
            isFinal = isFinal
        )
    }

    private fun parseInfoLine(line: String): PvLine? {
        val tokens = line.trim().split(Regex("\\s+"))
        var depth = 0
        var multiPv = 1
        var scoreCp: Int? = null
        var mateIn: Int? = null
        var nodes = 0L
        var nps = 0L
        val moves = mutableListOf<String>()

        var i = 1
        while (i < tokens.size) {
            when (tokens[i]) {
                "depth" -> {
                    depth = tokens.getOrNull(i + 1)?.toIntOrNull() ?: depth
                    i += 2
                }
                "multipv" -> {
                    multiPv = tokens.getOrNull(i + 1)?.toIntOrNull() ?: 1
                    i += 2
                }
                "score" -> {
                    val kind = tokens.getOrNull(i + 1)
                    val value = tokens.getOrNull(i + 2)?.toIntOrNull()
                    if (kind == "cp") scoreCp = value
                    else if (kind == "mate") mateIn = value
                    i += 3
                }
                "nodes" -> {
                    nodes = tokens.getOrNull(i + 1)?.toLongOrNull() ?: nodes
                    i += 2
                }
                "nps" -> {
                    nps = tokens.getOrNull(i + 1)?.toLongOrNull() ?: nps
                    i += 2
                }
                "pv" -> {
                    moves.addAll(tokens.subList(i + 1, tokens.size))
                    break
                }
                else -> i++
            }
        }

        if (moves.isEmpty()) return null
        return PvLine(
            multiPvIndex = multiPv,
            depth = depth,
            scoreCp = scoreCp,
            mateIn = mateIn,
            nodes = nodes,
            nps = nps,
            moves = moves
        )
    }

    private fun sendLocked(cmd: String) {
        val w = writer ?: throw IllegalStateException("Engine writer is closed")
        w.write(cmd)
        w.newLine()
        w.flush()
    }

    fun stop() {
        stopLocked()
    }

    private fun stopLocked() {
        isRunning = false
        try {
            writer?.apply {
                write("stop\nquit\n")
                flush()
                close()
            }
        } catch (_: Exception) {
        }
        try {
            reader?.close()
        } catch (_: Exception) {
        }
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
        writer = null
        reader = null
        process = null
    }

    companion object {
        private const val TAG = "StockfishEngine"
    }
}
