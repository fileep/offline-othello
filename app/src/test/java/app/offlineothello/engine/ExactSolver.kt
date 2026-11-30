package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.Squares

/**
 * A plain alpha-beta search to the end of the game, written separately from the engine so its
 * answers can be checked. Scores are the final disc margin for the side to move, with empty
 * squares going to the winner, the way Edax counts.
 */
object ExactSolver {
    private const val WORST = -65

    fun score(position: Position): Int = negamax(position.player, position.opponent, WORST, -WORST, false)

    /** The exact score of every legal move in [position], from the mover's side. */
    fun moveScores(position: Position): Map<Int, Int> = position.legalSquares().associateWith { square ->
        val after = position.play(square)
        -negamax(after.player, after.opponent, WORST, -WORST, false)
    }

    private fun negamax(player: Long, opponent: Long, alphaIn: Int, beta: Int, passed: Boolean): Int {
        val moves = Bitboards.legalMoves(player, opponent)
        if (moves == 0L) {
            return if (passed) final(player, opponent) else -negamax(opponent, player, -beta, -alphaIn, true)
        }
        var alpha = alphaIn
        var best = WORST
        for (square in Squares.list(moves)) {
            val flipped = Bitboards.flips(square, player, opponent)
            val mine = player or flipped or Squares.bit(square)
            val theirs = opponent and flipped.inv()
            val score = -negamax(theirs, mine, -beta, -alpha, false)
            if (score > best) best = score
            if (score > alpha) alpha = score
            if (alpha >= beta) break
        }
        return best
    }

    private fun final(player: Long, opponent: Long): Int {
        val mine = player.countOneBits()
        val theirs = opponent.countOneBits()
        val empties = Squares.COUNT - mine - theirs
        return when {
            mine > theirs -> mine - theirs + empties
            mine < theirs -> mine - theirs - empties
            else -> 0
        }
    }
}
