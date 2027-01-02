package com.mychess.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.mychess.app.model.BoardRegion
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive draggable & resizable square frame overlay so the user can align
 * Mychess precisely over any chessboard app on screen.
 */
class BoardCalibrationView(
    context: Context,
    initialRegion: BoardRegion,
    private val onRegionChanged: (BoardRegion) -> Unit
) : View(context) {

    private var region: BoardRegion = initialRegion

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.rgb(16, 185, 129)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(150, 16, 185, 129)
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 16, 185, 129)
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(16, 185, 129)
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.WHITE
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(225, 15, 23, 42)
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f

    private enum class DragMode { NONE, MOVE, RESIZE_BR }

    fun getRegion(): BoardRegion = region

    fun setRegion(newRegion: BoardRegion) {
        region = clamp(newRegion)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = region.toRectF()

        canvas.drawRect(rect, fillPaint)
        canvas.drawRect(rect, borderPaint)

        // Draw 8x8 alignment grid
        val sq = region.squareSize
        for (i in 1..7) {
            val x = region.left + i * sq
            val y = region.top + i * sq
            canvas.drawLine(x, region.top, x, region.top + region.size, gridPaint)
            canvas.drawLine(region.left, y, region.left + region.size, y, gridPaint)
        }

        // Bottom-right resize handle
        val hx = region.left + region.size
        val hy = region.top + region.size
        canvas.drawCircle(hx, hy, 28f, handlePaint)
        canvas.drawCircle(hx, hy, 28f, handleStrokePaint)

        // Top-center instruction pill
        val label = "Kéo để di chuyển • Kéo góc xanh để chỉnh cỡ"
        val tw = labelTextPaint.measureText(label)
        val pillW = tw + 40f
        val pillH = 58f
        val cx = (region.left + region.size / 2f).coerceIn(pillW / 2f + 16f, width - pillW / 2f - 16f)
        val cy = (region.top - 48f).coerceAtLeast(pillH / 2f + 16f)
        val pillRect = RectF(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f)
        canvas.drawRoundRect(pillRect, 29f, 29f, labelBgPaint)
        val baseline = cy - (labelTextPaint.descent() + labelTextPaint.ascent()) / 2f
        canvas.drawText(label, cx, baseline, labelTextPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.rawX
        val y = event.rawY
        val hx = region.left + region.size
        val hy = region.top + region.size

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = when {
                    hypot(x - hx, y - hy) <= 68f -> DragMode.RESIZE_BR
                    region.toRectF().contains(event.x, event.y) -> DragMode.MOVE
                    else -> DragMode.NONE
                }
                lastX = x
                lastY = y
                return dragMode != DragMode.NONE
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y

                region = when (dragMode) {
                    DragMode.MOVE -> clamp(region.copy(left = region.left + dx, top = region.top + dy))
                    DragMode.RESIZE_BR -> {
                        val delta = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) dx else dy
                        clamp(region.copy(size = region.size + delta))
                    }
                    DragMode.NONE -> region
                }
                invalidate()
                onRegionChanged(region)
                return dragMode != DragMode.NONE
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode != DragMode.NONE) {
                    onRegionChanged(region)
                }
                dragMode = DragMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun clamp(r: BoardRegion): BoardRegion {
        val w = width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()
        val h = height.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.heightPixels.toFloat()
        val minSize = 240f
        val maxSize = min(w, h)
        val size = r.size.coerceIn(minSize, maxSize)
        val left = r.left.coerceIn(0f, (w - size).coerceAtLeast(0f))
        val top = r.top.coerceIn(0f, (h - size).coerceAtLeast(0f))
        return BoardRegion(left, top, size)
    }
}
