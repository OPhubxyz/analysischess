package com.mychess.app.model

import android.graphics.RectF

/**
 * Chess piece represented by type and color.
 * Matches standard FEN characters: K Q R B N P (white), k q r b n p (black).
 */
data class ChessPiece(
    val type: PieceType,
    val isWhite: Boolean
) {
    val fenChar: Char
        get() = if (isWhite) type.whiteChar else type.blackChar

    val unicodeSymbol: String
        get() = if (isWhite) type.whiteSymbol else type.blackSymbol

    companion object {
        fun fromFenChar(c: Char): ChessPiece? {
            val isWhite = c.isUpperCase()
            val type = PieceType.fromChar(c.lowercaseChar()) ?: return null
            return ChessPiece(type, isWhite)
        }
    }
}

enum class PieceType(
    val whiteChar: Char,
    val blackChar: Char,
    val whiteSymbol: String,
    val blackSymbol: String
) {
    KING('K', 'k', "♔", "♚"),
    QUEEN('Q', 'q', "♕", "♛"),
    ROOK('R', 'r', "♖", "♜"),
    BISHOP('B', 'b', "♗", "♝"),
    KNIGHT('N', 'n', "♘", "♞"),
    PAWN('P', 'p', "♙", "♟");

    companion object {
        fun fromChar(lower: Char): PieceType? = when (lower) {
            'k' -> KING
            'q' -> QUEEN
            'r' -> ROOK
            'b' -> BISHOP
            'n' -> KNIGHT
            'p' -> PAWN
            else -> null
        }
    }
}

/**
 * Parsed UCI move in 0-based board coordinates (file 0..7 = a..h, rank 0..7 = 1..8).
 */
data class ChessMove(
    val fromFile: Int,
    val fromRank: Int,
    val toFile: Int,
    val toRank: Int,
    val promotion: Char? = null
) {
    val uci: String
        get() = buildString {
            append(('a' + fromFile))
            append(fromRank + 1)
            append(('a' + toFile))
            append(toRank + 1)
            if (promotion != null) append(promotion)
        }

    val display: String
        get() {
            val from = "${'a' + fromFile}${fromRank + 1}"
            val to = "${'a' + toFile}${toRank + 1}"
            val promo = promotion?.let { "=${it.uppercaseChar()}" } ?: ""
            return "$from → $to$promo"
        }

    companion object {
        fun parseUci(raw: String?): ChessMove? {
            if (raw.isNullOrBlank() || raw.length < 4 || raw == "(none)" || raw == "0000") {
                return null
            }
            val s = raw.trim().lowercase()
            val ff = s[0] - 'a'
            val fr = s[1] - '1'
            val tf = s[2] - 'a'
            val tr = s[3] - '1'
            if (ff !in 0..7 || fr !in 0..7 || tf !in 0..7 || tr !in 0..7) return null
            val promo = if (s.length >= 5) s[4] else null
            return ChessMove(ff, fr, tf, tr, promo)
        }
    }
}

/**
 * One principal variation line reported by Stockfish 19.
 */
data class PvLine(
    val multiPvIndex: Int,
    val depth: Int,
    val scoreCp: Int?,
    val mateIn: Int?,
    val nodes: Long,
    val nps: Long,
    val moves: List<String>
) {
    val bestMove: ChessMove?
        get() = ChessMove.parseUci(moves.firstOrNull())

    val scoreText: String
        get() = when {
            mateIn != null -> if (mateIn > 0) "M$mateIn" else "-M${-mateIn}"
            scoreCp != null -> {
                val pawns = scoreCp / 100.0
                if (pawns >= 0) String.format("+%.2f", pawns) else String.format("%.2f", pawns)
            }
            else -> "0.00"
        }
}

/**
 * Full analysis snapshot emitted by StockfishEngine.
 */
data class AnalysisResult(
    val fen: String,
    val engineName: String,
    val bestMove: ChessMove?,
    val ponderMove: ChessMove?,
    val scoreText: String,
    val scoreCp: Int?,
    val mateIn: Int?,
    val depth: Int,
    val nodes: Long,
    val nps: Long,
    val pvText: String,
    val lines: List<PvLine>,
    val isFinal: Boolean
)

/**
 * Detected board bounding box in screen pixels.
 */
data class BoardRegion(
    val left: Float,
    val top: Float,
    val size: Float
) {
    fun toRectF(): RectF = RectF(left, top, left + size, top + size)

    /**
     * Converts a chess square (file 0..7 = a..h, rank 0..7 = 1..8)
     * to its center pixel coordinate on screen.
     */
    fun squareCenter(file: Int, rank: Int, isFlipped: Boolean): Pair<Float, Float> {
        val squareSize = size / 8f
        val col = if (isFlipped) 7 - file else file
        val row = if (isFlipped) rank else 7 - rank
        val cx = left + (col + 0.5f) * squareSize
        val cy = top + (row + 0.5f) * squareSize
        return cx to cy
    }

    val squareSize: Float
        get() = size / 8f
}
