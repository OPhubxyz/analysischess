package com.example.chessreader

import android.graphics.Bitmap
import android.graphics.Rect

class BoardDetector {
    fun cropBoard(frame: Bitmap, boardRect: Rect): Bitmap {
        val left = boardRect.left.coerceIn(0, frame.width - 1)
        val top = boardRect.top.coerceIn(0, frame.height - 1)
        val width = boardRect.width().coerceAtMost(frame.width - left)
        val height = boardRect.height().coerceAtMost(frame.height - top)
        return Bitmap.createBitmap(frame, left, top, width, height)
    }

    fun splitSquares(board: Bitmap): List<Bitmap> {
        val size = board.width / 8
        val squares = ArrayList<Bitmap>(64)
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                squares.add(Bitmap.createBitmap(board, col * size, row * size, size, size))
            }
        }
        return squares
    }

    fun toPlaceholderFen(): String {
        return "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
