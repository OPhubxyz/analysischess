package com.mychess.app.vision

import com.mychess.app.model.ChessPiece
import com.mychess.app.model.PieceType

/**
 * Converts between an 8x8 board matrix (row 0 = rank 8, col 0 = file a) and FEN strings.
 */
object FenBuilder {

    const val STARTING_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    /**
     * Builds a valid FEN string from [board] indexed as `board[row][col]`
     * where row 0 is rank 8 (top) and col 0 is file 'a' (left).
     */
    fun buildFen(
        board: Array<Array<ChessPiece?>>,
        whiteToMove: Boolean = true,
        inferCastling: Boolean = true
    ): String {
        val placement = buildString {
            for (row in 0 until 8) {
                var empty = 0
                for (col in 0 until 8) {
                    val piece = board[row][col]
                    if (piece == null) {
                        empty++
                    } else {
                        if (empty > 0) {
                            append(empty)
                            empty = 0
                        }
                        append(piece.fenChar)
                    }
                }
                if (empty > 0) append(empty)
                if (row < 7) append('/')
            }
        }

        val turn = if (whiteToMove) "w" else "b"
        val castling = if (inferCastling) inferCastlingRights(board) else "-"
        return "$placement $turn $castling - 0 1"
    }

    private fun inferCastlingRights(board: Array<Array<ChessPiece?>>): String {
        val sb = StringBuilder()
        val whiteKing = board[7][4]
        if (whiteKing?.type == PieceType.KING && whiteKing.isWhite) {
            val h1 = board[7][7]
            if (h1?.type == PieceType.ROOK && h1.isWhite) sb.append('K')
            val a1 = board[7][0]
            if (a1?.type == PieceType.ROOK && a1.isWhite) sb.append('Q')
        }
        val blackKing = board[0][4]
        if (blackKing?.type == PieceType.KING && !blackKing.isWhite) {
            val h8 = board[0][7]
            if (h8?.type == PieceType.ROOK && !h8.isWhite) sb.append('k')
            val a8 = board[0][0]
            if (a8?.type == PieceType.ROOK && !a8.isWhite) sb.append('q')
        }
        return if (sb.isEmpty()) "-" else sb.toString()
    }

    /**
     * Parses the board placement portion of a FEN string into an 8x8 matrix
     * (row 0 = rank 8, col 0 = file a).
     */
    fun parseBoard(fen: String): Array<Array<ChessPiece?>>? {
        val placement = fen.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        val rows = placement.split('/')
        if (rows.size != 8) return null

        val board = Array(8) { arrayOfNulls<ChessPiece>(8) }
        for (r in 0 until 8) {
            var c = 0
            for (ch in rows[r]) {
                if (ch in '1'..'8') {
                    c += (ch - '0')
                } else {
                    val piece = ChessPiece.fromFenChar(ch) ?: return null
                    if (c >= 8) return null
                    board[r][c] = piece
                    c++
                }
            }
            if (c != 8) return null
        }
        return board
    }

    /**
     * Checks if a board has exactly one white king and one black king (minimum requirement for Stockfish).
     */
    fun hasValidKings(board: Array<Array<ChessPiece?>>): Boolean {
        var wk = 0
        var bk = 0
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val p = board[r][c] ?: continue
                if (p.type == PieceType.KING) {
                    if (p.isWhite) wk++ else bk++
                }
            }
        }
        return wk == 1 && bk == 1
    }

    /**
     * Quick sanity check for user-entered FEN strings.
     */
    fun isValidFen(fen: String): Boolean {
        val board = parseBoard(fen) ?: return false
        return hasValidKings(board)
    }
}
