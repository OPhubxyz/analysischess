package com.mychess.app.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager

/**
 * Manages Android MediaProjection screen sharing and frame capture into a [Bitmap].
 */
class ScreenCaptureManager(
    private val context: Context,
    private val onProjectionStopped: (() -> Unit)? = null
) {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    var screenWidth: Int = 1080
        private set
    var screenHeight: Int = 2400
        private set
    var screenDensity: Int = 420
        private set

    val isActive: Boolean
        get() = mediaProjection != null && virtualDisplay != null

    @SuppressLint("WrongConstant")
    fun start(resultCode: Int, data: Intent): Boolean {
        stop()

        val projectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, data) ?: return false

        updateDisplayMetrics()

        // Android 14+ requires registering a callback before calling createVirtualDisplay.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                Log.i(TAG, "MediaProjection stopped by system or user")
                releaseInternal()
                onProjectionStopped?.invoke()
            }
        }, mainHandler)

        val reader = ImageReader.newInstance(
            screenWidth,
            screenHeight,
            PixelFormat.RGBA_8888,
            2
        )

        val display = projection.createVirtualDisplay(
            "MychessScreenCapture",
            screenWidth,
            screenHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
        Log.i(TAG, "Screen capture started: ${screenWidth}x${screenHeight} @${screenDensity}dpi")
        return true
    }

    /**
     * Grabs the most recent screen frame as an ARGB_8888 [Bitmap].
     * Caller owns the returned Bitmap and should recycle it when done.
     */
    fun captureFrame(): Bitmap? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(TAG, "acquireLatestImage failed", e)
            null
        } ?: return null

        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenWidth

            val paddedWidth = screenWidth + rowPadding / pixelStride
            val paddedBitmap = Bitmap.createBitmap(
                paddedWidth,
                screenHeight,
                Bitmap.Config.ARGB_8888
            )
            paddedBitmap.copyPixelsFromBuffer(buffer)

            if (rowPadding == 0) {
                paddedBitmap
            } else {
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, screenWidth, screenHeight)
                paddedBitmap.recycle()
                cropped
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed converting Image to Bitmap", e)
            null
        } finally {
            image.close()
        }
    }

    private fun updateDisplayMetrics() {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels.coerceAtLeast(320)
        screenHeight = metrics.heightPixels.coerceAtLeast(480)
        screenDensity = metrics.densityDpi.coerceAtLeast(160)
    }

    fun stop() {
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        releaseInternal()
    }

    private fun releaseInternal() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
    }

    companion object {
        private const val TAG = "ScreenCaptureManager"
    }
}
