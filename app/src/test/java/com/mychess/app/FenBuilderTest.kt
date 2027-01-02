package com.mychess.app

import com.mychess.app.model.ChessMove
import com.mychess.app.vision.FenBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FenBuilderTest {

    @Test
    fun roundTripStartingPosition() {
        val board = FenBuilder.parseBoard(FenBuilder.STARTING_FEN)
        assertNotNull(board)
        assertTrue(FenBuilder.hasValidKings(board!!))
        val rebuilt = FenBuilder.buildFen(board, whiteToMove = true)
        assertEquals(FenBuilder.STARTING_FEN, rebuilt)
    }

    @Test
    fun parseUciMoves() {
        val e2e4 = ChessMove.parseUci("e2e4")
        assertNotNull(e2e4)
        assertEquals("e2e4", e2e4!!.uci)
        assertEquals("e2 → e4", e2e4.display)
        assertEquals(4, e2e4.fromFile)
        assertEquals(1, e2e4.fromRank)
        assertEquals(4, e2e4.toFile)
        assertEquals(3, e2e4.toRank)

        val promo = ChessMove.parseUci("a7a8q")
        assertNotNull(promo)
        assertEquals('q', promo!!.promotion)
        assertEquals("a7 → a8=Q", promo.display)

        assertNull(ChessMove.parseUci("(none)"))
        assertNull(ChessMove.parseUci("invalid"))
    }
}
