package app.offlineothello.engine

import app.offlineothello.game.Position

/** Precomputed opening moves, so the strongest levels need not search the first moves of a game. */
interface OpeningBook {
    /**
     * The book's moves for [position], best first, each scored as the final disc margin for the
     * side to move. Null when the position is not in the book.
     */
    fun moves(position: Position): List<RankedMove>?
}
