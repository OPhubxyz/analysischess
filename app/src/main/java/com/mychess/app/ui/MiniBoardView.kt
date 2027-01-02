package com.mychess.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.mychess.app.model.BoardRegion
import com.mychess.app.model.ChessMove
import com.mychess.app.model.ChessPiece
import com.mychess.app.vision.FenBuilder
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * In-app chessboard preview showing a FEN position and Stockfish 19's recommended move arrow.
 */
class MiniBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var board: Array<Array<ChessPiece?>> =
        FenBuilder.parseBoard(FenBuilder.STARTING_FEN) ?: Array(8) { arrayOfNulls(8) }
    private var bestMove: ChessMove? = null
    private var isFlipped: Boolean = false

    private val lightSquarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6EBD8")
    }
    private val darkSquarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6E9960")
    }
    private val pieceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val pieceShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.argb(140, 0, 0, 0)
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(215, 16, 185, 129)
    }
    private val arrowOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = Color.argb(190, 10, 20, 15)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#334155")
    }
    private val arrowPath = Path()

    fun setState(fen: String, move: ChessMove?, flipped: Boolean) {
        FenBuilder.parseBoard(fen)?.let { board = it }
        bestMove = move
        isFlipped = flipped
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val size = if (w > 0) w else (300 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val sq = size / 8f
        val left = (width - size) / 2f
        val top = (height - size) / 2f

        for (sr in 0 until 8) {
            for (sc in 0 until 8) {
                val br = if (isFlipped) 7 - sr else sr
                val bc = if (isFlipped) 7 - sc else sc
                val x = left + sc * sq
                val y = top + sr * sq

                val paint = if ((sr + sc) % 2 == 0) lightSquarePaint else darkSquarePaint
                canvas.drawRect(x, y, x + sq, y + sq, paint)

                val piece = board[br][bc] ?: continue
                val textSize = sq * 0.72f
                pieceTextPaint.textSize = textSize
                pieceShadowPaint.textSize = textSize
                pieceTextPaint.color = if (piece.isWhite) Color.WHITE else Color.parseColor("#111827")

                val cx = x + sq / 2f
                val cy = y + sq / 2f - (pieceTextPaint.descent() + pieceTextPaint.ascent()) / 2f
                if (piece.isWhite) {
                    canvas.drawText(piece.unicodeSymbol, cx, cy + 2f, pieceShadowPaint)
                }
                canvas.drawText(piece.unicodeSymbol, cx, cy, pieceTextPaint)
            }
        }

        bestMove?.let { move ->
            val region = BoardRegion(left, top, size)
            drawMoveArrow(canvas, region, move)
        }

        canvas.drawRect(left, top, left + size, top + size, borderPaint)
    }

    private fun drawMoveArrow(canvas: Canvas, region: BoardRegion, move: ChessMove) {
        val (sx, sy) = region.squareCenter(move.fromFile, move.fromRank, isFlipped)
        val (ex, ey) = region.squareCenter(move.toFile, move.toRank, isFlipped)
        val dx = ex - sx
        val dy = ey - sy
        val dist = hypot(dx, dy)
        if (dist < 4f) return

        val sq = region.squareSize
        val shaftW = sq * 0.19f
        val headLen = (shaftW * 2.1f).coerceAtMost(dist * 0.55f)
        val headW = shaftW * 2.3f
        val angle = atan2(dy, dx)
        val cosA = cos(angle)
        val sinA = sin(angle)
        val px = -sinA
        val py = cosA

        val ax = sx + cosA * (sq * 0.12f)
        val ay = sy + sinA * (sq * 0.12f)
        val bx = ex - cosA * (sq * 0.04f)
        val by = ey - sinA * (sq * 0.04f)
        val nx = bx - cosA * headLen
        val ny = by - sinA * headLen

        arrowPath.reset()
        arrowPath.moveTo(ax + px * shaftW / 2f, ay + py * shaftW / 2f)
        arrowPath.lineTo(nx + px * shaftW / 2f, ny + py * shaftW / 2f)
        arrowPath.lineTo(nx + px * headW / 2f, ny + py * headW / 2f)
        arrowPath.lineTo(bx, by)
        arrowPath.lineTo(nx - px * headW / 2f, ny - py * headW / 2f)
        arrowPath.lineTo(nx - px * shaftW / 2f, ny - py * shaftW / 2f)
        arrowPath.lineTo(ax - px * shaftW / 2f, ay - py * shaftW / 2f)
        arrowPath.close()

        canvas.drawPath(arrowPath, arrowPaint)
        canvas.drawPath(arrowPath, arrowOutlinePaint)
    }
}
