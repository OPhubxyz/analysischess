package com.mychess.app.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.mychess.app.model.BoardRegion
import com.mychess.app.model.ChessPiece
import com.mychess.app.model.PieceType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Self-contained chessboard detector and piece classifier operating directly on screen [Bitmap]s.
 *
 * Works best when combined with the manual calibration box (for pixel-perfect alignment),
 * and also includes an automatic 8x8 checkerboard detector for Chess.com, Lichess, etc.
 */
class BoardDetector {

    data class DetectionResult(
        val region: BoardRegion,
        val board: Array<Array<ChessPiece?>>,
        val fen: String,
        val confidence: Float,
        val boardSignature: Long,
        val isAutoDetected: Boolean,
        val hasValidKings: Boolean
    )

    /**
     * Attempts to automatically locate a square 8x8 chessboard in [frame].
     * Returns null if no strong alternating checkerboard grid is found.
     */
    fun autoDetectBoardRegion(frame: Bitmap): BoardRegion? {
        val w = frame.width
        val h = frame.height
        if (w < 200 || h < 200) return null

        // Work on a downscaled copy for fast edge scanning
        val scale = min(1f, 360f / min(w, h).toFloat())
        val sw = (w * scale).toInt().coerceAtLeast(64)
        val sh = (h * scale).toInt().coerceAtLeast(64)
        val small = Bitmap.createScaledBitmap(frame, sw, sh, true)

        try {
            val luma = FloatArray(sw * sh)
            val pixels = IntArray(sw * sh)
            small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            for (i in pixels.indices) {
                luma[i] = luminance(pixels[i])
            }

            // Compute row-wise horizontal edge energy to find board vertical bounds
            val rowEnergy = FloatArray(sh)
            for (y in 1 until sh - 1) {
                var sum = 0f
                for (x in 1 until sw - 1) {
                    val gx = abs(luma[y * sw + x + 1] - luma[y * sw + x - 1])
                    val gy = abs(luma[(y + 1) * sw + x] - luma[(y - 1) * sw + x])
                    if (gx > 22f || gy > 22f) sum += gx + gy
                }
                rowEnergy[y] = sum
            }

            // Search for the best square region centered horizontally matching an 8x8 checkerboard
            var bestScore = -1f
            var bestRegion: BoardRegion? = null

            val candidateSizes = listOf(0.99f, 0.96f, 0.92f, 0.86f)
            for (ratio in candidateSizes) {
                val size = (sw * ratio).toInt()
                if (size > sh - 16) continue
                val left = (sw - size) / 2
                val step = max(4, sh / 90)

                var top = 0
                while (top + size <= sh) {
                    val score = scoreCheckerboard(luma, sw, left, top, size)
                    if (score > bestScore) {
                        bestScore = score
                        bestRegion = BoardRegion(
                            left = left / scale,
                            top = top / scale,
                            size = size / scale
                        )
                    }
                    top += step
                }
            }

            return if (bestScore > 0.35f) bestRegion else null
        } finally {
            if (small !== frame) small.recycle()
        }
    }

    /**
     * Evaluates how closely the square region `(left, top, size)` resembles an 8x8 checkerboard
     * by measuring alternating parity consistency across square corners.
     */
    private fun scoreCheckerboard(
        luma: FloatArray,
        stride: Int,
        left: Int,
        top: Int,
        size: Int
    ): Float {
        val sq = size / 8f
        if (sq < 12f) return -1f

        var evenSum = 0f
        var oddSum = 0f
        var evenCount = 0
        var oddCount = 0
        val evenSamples = FloatArray(32)
        val oddSamples = FloatArray(32)

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                // Sample near the four outer corners of each square (less likely occluded by pieces)
                val sx0 = (left + c * sq + sq * 0.14f).toInt().coerceIn(0, stride - 1)
                val sx1 = (left + c * sq + sq * 0.86f).toInt().coerceIn(0, stride - 1)
                val sy0 = (top + r * sq + sq * 0.14f).toInt()
                val sy1 = (top + r * sq + sq * 0.86f).toInt()

                val v = (
                    luma[sy0 * stride + sx0] +
                        luma[sy0 * stride + sx1] +
                        luma[sy1 * stride + sx0] +
                        luma[sy1 * stride + sx1]
                    ) * 0.25f

                if ((r + c) % 2 == 0) {
                    evenSum += v
                    if (evenCount < 32) evenSamples[evenCount] = v
                    evenCount++
                } else {
                    oddSum += v
                    if (oddCount < 32) oddSamples[oddCount] = v
                    oddCount++
                }
            }
        }

        val evenMean = evenSum / max(1, evenCount)
        val oddMean = oddSum / max(1, oddCount)
        val diff = abs(evenMean - oddMean)
        if (diff < 18f) return -1f

        var varSum = 0f
        for (i in 0 until evenCount) varSum += abs(evenSamples[i] - evenMean)
        for (i in 0 until oddCount) varSum += abs(oddSamples[i] - oddMean)
        val avgDev = varSum / max(1, evenCount + oddCount)

        // Check grid edge alignment on interior 7 vertical + 7 horizontal lines
        var edgeHits = 0
        var edgeTotal = 0
        for (k in 1..7) {
            val lx = (left + k * sq).toInt().coerceIn(1, stride - 2)
            for (s in 0 until 16) {
                val ly = (top + (s + 0.5f) * (size / 16f)).toInt()
                if (abs(luma[ly * stride + lx + 1] - luma[ly * stride + lx - 1]) > 14f) edgeHits++
                edgeTotal++
            }
        }
        val edgeScore = edgeHits.toFloat() / max(1, edgeTotal)
        val parityScore = (diff / (diff + avgDev * 2.2f)).coerceIn(0f, 1f)

        return parityScore * 0.65f + edgeScore * 0.35f
    }

    /**
     * Reads all 64 squares inside [region] and builds a FEN string.
     */
    fun readBoard(
        frame: Bitmap,
        region: BoardRegion,
        isFlipped: Boolean,
        whiteToMove: Boolean,
        isAutoDetected: Boolean
    ): DetectionResult {
        val left = region.left.toInt().coerceIn(0, frame.width - 16)
        val top = region.top.toInt().coerceIn(0, frame.height - 16)
        val size = region.size.toInt().coerceAtMost(min(frame.width - left, frame.height - top))
        val sqSize = size / 8f

        // First pass: estimate background colors for light & dark squares from outer corner medians
        val lightBgSamples = mutableListOf<Float>()
        val darkBgSamples = mutableListOf<Float>()
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val bg = sampleCornerColor(frame, left + c * sqSize, top + r * sqSize, sqSize)
                if ((r + c) % 2 == 0) lightBgSamples.add(bg) else darkBgSamples.add(bg)
            }
        }
        val lightBg = lightBgSamples.sorted()[lightBgSamples.size / 2]
        val darkBg = darkBgSamples.sorted()[darkBgSamples.size / 2]

        // Second pass: classify each square
        val board = Array(8) { arrayOfNulls<ChessPiece>(8) }
        var occupiedCount = 0
        var hash = 1125899906842597L

        for (screenRow in 0 until 8) {
            for (screenCol in 0 until 8) {
                val x0 = left + screenCol * sqSize
                val y0 = top + screenRow * sqSize
                val expectedBg = if ((screenRow + screenCol) % 2 == 0) lightBg else darkBg
                val piece = classifySquare(frame, x0, y0, sqSize, expectedBg)

                val boardRow = if (isFlipped) 7 - screenRow else screenRow
                val boardCol = if (isFlipped) 7 - screenCol else screenCol
                board[boardRow][boardCol] = piece

                if (piece != null) occupiedCount++
                hash = hash * 31L + (piece?.fenChar?.code ?: 46)
            }
        }

        val hasKings = FenBuilder.hasValidKings(board)
        val fen = FenBuilder.buildFen(board, whiteToMove = whiteToMove)
        val confidence = when {
            hasKings && occupiedCount in 2..32 -> 0.85f
            occupiedCount in 2..32 -> 0.55f
            else -> 0.25f
        }

        return DetectionResult(
            region = BoardRegion(left.toFloat(), top.toFloat(), size.toFloat()),
            board = board,
            fen = fen,
            confidence = confidence,
            boardSignature = hash,
            isAutoDetected = isAutoDetected,
            hasValidKings = hasKings
        )
    }

    /**
     * Computes a fast visual fingerprint of [region] to detect board changes in auto-scan mode.
     */
    fun computeQuickSignature(frame: Bitmap, region: BoardRegion): Long {
        val left = region.left.toInt().coerceIn(0, frame.width - 8)
        val top = region.top.toInt().coerceIn(0, frame.height - 8)
        val size = region.size.toInt().coerceAtMost(min(frame.width - left, frame.height - top))
        val sq = size / 8f

        var hash = 1469598103934665603L
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val cx = (left + (c + 0.5f) * sq).toInt().coerceIn(0, frame.width - 1)
                val cy = (top + (r + 0.5f) * sq).toInt().coerceIn(0, frame.height - 1)
                val ty = (top + (r + 0.3f) * sq).toInt().coerceIn(0, frame.height - 1)
                val bucketC = (luminance(frame.getPixel(cx, cy)) / 16f).toInt()
                val bucketT = (luminance(frame.getPixel(cx, ty)) / 16f).toInt()
                hash = (hash xor (bucketC.toLong() + (bucketT.toLong() shl 4))) * 1099511628211L
            }
        }
        return hash
    }

    private fun sampleCornerColor(bitmap: Bitmap, x0: Float, y0: Float, sq: Float): Float {
        val offsets = listOf(0.10f, 0.90f)
        var sum = 0f
        var count = 0
        for (ox in offsets) {
            for (oy in offsets) {
                val px = (x0 + sq * ox).toInt().coerceIn(0, bitmap.width - 1)
                val py = (y0 + sq * oy).toInt().coerceIn(0, bitmap.height - 1)
                sum += luminance(bitmap.getPixel(px, py))
                count++
            }
        }
        return sum / max(1, count)
    }

    /**
     * Heuristic piece classifier using normalized foreground mask, color luminance,
     * vertical width profile, and edge density inside a single square.
     */
    private fun classifySquare(
        bitmap: Bitmap,
        x0: Float,
        y0: Float,
        sq: Float,
        expectedBg: Float
    ): ChessPiece? {
        val grid = 16
        val fg = BooleanArray(grid * grid)
        val lumaSamples = FloatArray(grid * grid)
        val fgLumas = ArrayList<Float>(grid * grid)
        var fgCount = 0
        var edgeCount = 0
        var sumSqDiff = 0f

        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                val px = (x0 + ((gx + 0.5f) / grid) * sq).toInt().coerceIn(0, bitmap.width - 1)
                val py = (y0 + ((gy + 0.5f) / grid) * sq).toInt().coerceIn(0, bitmap.height - 1)
                val l = luminance(bitmap.getPixel(px, py))
                val idx = gy * grid + gx
                lumaSamples[idx] = l

                // Focus on interior area away from square border/coordinates
                if (gx in 2..13 && gy in 1..14) {
                    val diff = abs(l - expectedBg)
                    sumSqDiff += diff * diff
                    if (diff > 24f) {
                        fg[idx] = true
                        fgCount++
                        fgLumas.add(l)
                    }
                }
            }
        }

        for (gy in 2 until grid - 2) {
            for (gx in 2 until grid - 2) {
                val idx = gy * grid + gx
                val gxDiff = abs(lumaSamples[idx + 1] - lumaSamples[idx - 1])
                val gyDiff = abs(lumaSamples[idx + grid] - lumaSamples[idx - grid])
                if (gxDiff > 22f || gyDiff > 22f) edgeCount++
            }
        }

        val stdDev = sqrt(sumSqDiff / 168f)
        val fgRatio = fgCount / 168f

        // Empty square threshold
        if (fgRatio < 0.08f && stdDev < 18f && edgeCount < 14) {
            return null
        }

        // Determine piece color from median/upper interior brightness of foreground pixels
        fgLumas.sort()
        val interiorLuma = if (fgLumas.isNotEmpty()) {
            // Use 65th percentile so dark outlines on white pieces don't flip classification to black
            fgLumas[(fgLumas.size * 0.65f).toInt().coerceIn(0, fgLumas.size - 1)]
        } else {
            expectedBg
        }
        val isWhite = interiorLuma >= 145f

        // Compute vertical shape features on foreground mask
        var minY = grid
        var maxY = 0
        val rowWidths = IntArray(grid)
        for (gy in 1..14) {
            var leftMost = grid
            var rightMost = -1
            for (gx in 2..13) {
                if (fg[gy * grid + gx]) {
                    if (gx < leftMost) leftMost = gx
                    if (gx > rightMost) rightMost = gx
                    if (gy < minY) minY = gy
                    if (gy > maxY) maxY = gy
                }
            }
            if (rightMost >= leftMost) {
                rowWidths[gy] = rightMost - leftMost + 1
            }
        }

        val height = (maxY - minY + 1).coerceAtLeast(1)
        val topBandWidth = (rowWidths[minY.coerceIn(0, 15)] + rowWidths[(minY + 1).coerceIn(0, 15)]) * 0.5f
        val midBandWidth = rowWidths[(minY + height / 2).coerceIn(0, 15)].toFloat()
        val botBandWidth = rowWidths[(maxY - 1).coerceIn(0, 15)].toFloat()

        // Simple symmetry measure across vertical center axis
        var symMatches = 0
        var symTotal = 0
        for (gy in minY..maxY) {
            for (dx in 0..5) {
                val l = fg[gy * grid + (7 - dx)]
                val r = fg[gy * grid + (8 + dx)]
                if (l || r) {
                    symTotal++
                    if (l == r) symMatches++
                }
            }
        }
        val symmetry = if (symTotal > 0) symMatches.toFloat() / symTotal else 1f

        val type = when {
            height <= 9 && fgRatio < 0.36f -> PieceType.PAWN
            topBandWidth >= 7.5f && botBandWidth >= 7.5f -> PieceType.ROOK
            symmetry < 0.58f && midBandWidth >= 5.5f -> PieceType.KNIGHT
            height >= 12 && topBandWidth >= 5.0f && fgRatio >= 0.44f -> PieceType.KING
            height >= 11 && topBandWidth >= 6.0f -> PieceType.QUEEN
            height >= 10 && topBandWidth <= 4.8f && midBandWidth >= 4.0f -> PieceType.BISHOP
            fgRatio < 0.38f -> PieceType.PAWN
            else -> PieceType.BISHOP
        }

        return ChessPiece(type, isWhite)
    }

    private fun luminance(color: Int): Float {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}
