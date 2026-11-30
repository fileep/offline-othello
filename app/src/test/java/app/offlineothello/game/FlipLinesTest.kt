package app.offlineothello.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlipLinesTest {

    @Test
    fun theOpeningMovesFlipInOneDirection() {
        for (square in Position.START.legalSquares()) {
            assertEquals(1, Position.START.flipDirections(square))
            assertFalse(Position.START.isSuperMove(square))
        }
    }

    @Test
    fun theMostDiscsOneMoveCanFlipTakesAllEightDirections() {
        val position = SuperMovePositions.nineteenFlips
        assertEquals(8, position.flipDirections(D4))
        assertEquals(19, position.flips(D4).countOneBits())
        assertTrue(position.isSuperMove(D4))
    }

    @Test
    fun sevenDirectionsAreNotEnough() {
        // Take away the black disc that closes the line to the left, and that line no longer flips.
        val position = SuperMovePositions.nineteenFlips
        val open = position.copy(black = position.black and Squares.bit(Squares.of(0, 3)).inv())
        assertEquals(7, open.flipDirections(D4))
        assertFalse(open.isSuperMove(D4))
    }

    @Test
    fun anOccupiedOrOffBoardSquareFlipsNothing() {
        assertEquals(0, Position.START.flipDirections(Squares.of(3, 3)))
        assertEquals(0, Position.START.flipDirections(Squares.PASS))
        assertEquals(0, Position.START.flipDirections(Squares.of(0, 0)))
    }

    private companion object {
        val D4 = Squares.of(3, 3)
    }
}

/** Positions where a move flips discs in all eight directions, for the Super Move tests. */
object SuperMovePositions {
    private fun squares(vararg cells: Pair<Int, Int>): Long = cells.fold(0L) { bits, (file, rank) -> bits or Squares.bit(Squares.of(file, rank)) }

    /** The lines that d4 closes in every direction, as long as they can be: 19 discs. */
    private val lines = squares(
        2 to 3, 1 to 3, 4 to 3, 5 to 3, 6 to 3, 3 to 2, 3 to 1, 3 to 4, 3 to 5, 3 to 6,
        2 to 2, 1 to 1, 4 to 2, 5 to 1, 2 to 4, 1 to 5, 4 to 4, 5 to 5, 6 to 6,
    )

    /** The discs at the far end of each line. */
    private val ends = squares(0 to 3, 7 to 3, 3 to 0, 3 to 7, 0 to 0, 6 to 0, 0 to 6, 7 to 7)

    /** Black to play d4 and flip 19 white discs in eight directions. */
    val nineteenFlips = Position(black = ends, white = lines, sideToMove = Disc.BLACK)

    /** The same, with a white disc on h1 left over, so the game goes on afterwards. */
    val nineteenFlipsAndMore = Position(black = ends, white = lines or squares(7 to 0), sideToMove = Disc.BLACK)

    /** White to play d4 the same way. */
    val forWhite = Position(black = lines, white = ends, sideToMove = Disc.WHITE)

    const val D4 = 27
}
