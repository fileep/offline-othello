package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.Squares

/**
 * Searching a position as one of its rotations or reflections. Edax tries equally promising moves in
 * square order and keeps the first of several that score the same, so a position always breaks its
 * ties the same way. Seen through a random symmetry the tie goes to a random one of the equal moves,
 * and the search is just as strong, since every image of a position is the same position.
 */
internal object BoardSymmetry {

    fun turn(position: Position, symmetry: Int): Position =
        if (symmetry == 0) position else position.copy(
            black = Bitboards.transform(position.black, symmetry),
            white = Bitboards.transform(position.white, symmetry),
        )

    /** The square of the position that [square] of its image under [symmetry] came from. A pass stays a pass. */
    fun squareBack(square: Int, symmetry: Int): Int =
        if (square !in 0 until Squares.COUNT) square else FROM_IMAGE[symmetry * Squares.COUNT + square]

    /** A search of the image under [symmetry], told in the position's own squares. */
    fun statusBack(status: SearchStatus, symmetry: Int): SearchStatus =
        if (symmetry == 0) status else status.copy(
            move = status.move?.let { squareBack(it, symmetry) },
            line = status.line.map { squareBack(it, symmetry) },
        )

    /** For each symmetry, the square that each square of the image came from. */
    private val FROM_IMAGE = IntArray(Bitboards.SYMMETRIES * Squares.COUNT).also { table ->
        for (symmetry in 0 until Bitboards.SYMMETRIES) {
            for (square in 0 until Squares.COUNT) {
                val image = Bitboards.transform(Squares.bit(square), symmetry).countTrailingZeroBits()
                table[symmetry * Squares.COUNT + image] = square
            }
        }
    }
}
