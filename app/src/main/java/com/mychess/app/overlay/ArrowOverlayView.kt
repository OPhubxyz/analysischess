package com.mychess.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.mychess.app.model.BoardRegion
import com.mychess.app.model.ChessMove
import com.mychess.app.model.PvLine
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Transparent full-screen overlay view that renders best-move arrows from Stockfish 19
 * directly above the chessboard on screen.
 */
class ArrowOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var boardRegion: BoardRegion? = null
    private var pvLines: List<PvLine> = emptyList()
    private var primaryMove: ChessMove? = null
    private var primaryScore: String = ""
    private var isFlipped: Boolean = false
    private var arrowsVisible: Boolean = true
    private var showGridHint: Boolean = false

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(140, 16, 185, 129)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(65, 16, 185, 129)
    }

    private val originRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(180, 10, 20, 15)
        strokeWidth = 3f
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(225, 15, 23, 42)
    }

    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = Color.rgb(16, 185, 129)
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val arrowPath = Path()
    private val badgeRect = RectF()

    fun updateArrows(
        region: BoardRegion?,
        bestMove: ChessMove?,
        scoreText: String,
        lines: List<PvLine>,
        flipped: Boolean,
        visible: Boolean
    ) {
        this.boardRegion = region
        this.primaryMove = bestMove
        this.primaryScore = scoreText
        this.pvLines = lines
        this.isFlipped = flipped
        this.arrowsVisible = visible
        invalidate()
    }

    fun setShowGridHint(region: BoardRegion?, show: Boolean) {
        if (region != null) this.boardRegion = region
        this.showGridHint = show
        invalidate()
    }

    fun clearArrows() {
        primaryMove = null
        pvLines = emptyList()
        primaryScore = ""
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val region = boardRegion ?: return

        if (showGridHint) {
            drawBoardGrid(canvas, region)
        }

        if (!arrowsVisible) return

        // Draw secondary candidate moves first (back-to-front)
        val secondary = pvLines.drop(1).take(2)
        secondary.asReversed().forEach { line ->
            val move = line.bestMove ?: return@forEach
            val colorPair = when (line.multiPvIndex) {
                2 -> Color.argb(185, 56, 189, 248) to Color.argb(205, 14, 165, 233) // Sky blue
                else -> Color.argb(175, 251, 191, 36) to Color.argb(195, 245, 158, 11) // Amber
            }
            drawArrow(
                canvas = canvas,
                region = region,
                move = move,
                startColor = colorPair.first,
                endColor = colorPair.second,
                thicknessFactor = 0.14f,
                drawScoreBadge = false
            )
        }

        // Draw primary best move arrow on top
        val best = primaryMove ?: pvLines.firstOrNull()?.bestMove ?: return
        drawArrow(
            canvas = canvas,
            region = region,
            move = best,
            startColor = Color.argb(210, 52, 211, 153),
            endColor = Color.argb(245, 16, 185, 129),
            thicknessFactor = 0.21f,
            drawScoreBadge = primaryScore.isNotBlank()
        )
    }

    private fun drawBoardGrid(canvas: Canvas, region: BoardRegion) {
        val rect = region.toRectF()
        canvas.drawRect(rect, borderPaint)
        val sq = region.squareSize
        for (i in 1..7) {
            val x = region.left + i * sq
            val y = region.top + i * sq
            canvas.drawLine(x, region.top, x, region.top + region.size, gridPaint)
            canvas.drawLine(region.left, y, region.left + region.size, y, gridPaint)
        }
    }

    private fun drawArrow(
        canvas: Canvas,
        region: BoardRegion,
        move: ChessMove,
        startColor: Int,
        endColor: Int,
        thicknessFactor: Float,
        drawScoreBadge: Boolean
    ) {
        val (sx, sy) = region.squareCenter(move.fromFile, move.fromRank, isFlipped)
        val (ex, ey) = region.squareCenter(move.toFile, move.toRank, isFlipped)

        val dx = ex - sx
        val dy = ey - sy
        val dist = hypot(dx, dy)
        if (dist < 4f) return

        val sq = region.squareSize
        val shaftWidth = (sq * thicknessFactor).coerceIn(10f, 34f)
        val headLength = (shaftWidth * 2.1f).coerceAtMost(dist * 0.55f)
        val headWidth = shaftWidth * 2.35f

        val angle = atan2(dy, dx)
        val cosA = cos(angle)
        val sinA = sin(angle)

        // Start slightly off center so the origin piece stays visible
        val startOffset = sq * 0.14f
        val ax = sx + cosA * startOffset
        val ay = sy + sinA * startOffset

        // Pull tip slightly inside target square center
        val bx = ex - cosA * (sq * 0.04f)
        val by = ey - sinA * (sq * 0.04f)

        val neckX = bx - cosA * headLength
        val neckY = by - sinA * headLength

        val perpX = -sinA
        val perpY = cosA
        val halfShaft = shaftWidth * 0.5f
        val halfHead = headWidth * 0.5f

        arrowPath.reset()
        arrowPath.moveTo(ax + perpX * halfShaft, ay + perpY * halfShaft)
        arrowPath.lineTo(neckX + perpX * halfShaft, neckY + perpY * halfShaft)
        arrowPath.lineTo(neckX + perpX * halfHead, neckY + perpY * halfHead)
        arrowPath.lineTo(bx, by)
        arrowPath.lineTo(neckX - perpX * halfHead, neckY - perpY * halfHead)
        arrowPath.lineTo(neckX - perpX * halfShaft, neckY - perpY * halfShaft)
        arrowPath.lineTo(ax - perpX * halfShaft, ay - perpY * halfShaft)
        arrowPath.close()

        arrowFillPaint.shader = LinearGradient(
            ax, ay, bx, by,
            startColor, endColor,
            Shader.TileMode.CLAMP
        )

        // Origin circle highlight
        originRingPaint.color = startColor
        canvas.drawCircle(sx, sy, sq * 0.36f, originRingPaint)

        // Arrow outline + gradient fill
        canvas.drawPath(arrowPath, arrowFillPaint)
        canvas.drawPath(arrowPath, arrowStrokePaint)

        // Small score pill near destination square for best move
        if (drawScoreBadge) {
            badgeTextPaint.textSize = (sq * 0.24f).coerceIn(22f, 34f)
            val textWidth = badgeTextPaint.measureText(primaryScore)
            val padX = 14f
            val pillW = textWidth + padX * 2f
            val pillH = badgeTextPaint.textSize + 14f

            var cx = ex
            var cy = ey - sq * 0.58f
            if (cy - pillH / 2f < region.top + 8f) {
                cy = ey + sq * 0.58f
            }
            cx = cx.coerceIn(region.left + pillW / 2f + 4f, region.left + region.size - pillW / 2f - 4f)

            badgeRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f)
            canvas.drawRoundRect(badgeRect, pillH / 2f, pillH / 2f, badgeBgPaint)
            canvas.drawRoundRect(badgeRect, pillH / 2f, pillH / 2f, badgeStrokePaint)

            val textBaseline = cy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(primaryScore, cx, textBaseline, badgeTextPaint)
        }
    }
}
