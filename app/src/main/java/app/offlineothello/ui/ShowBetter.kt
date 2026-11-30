package app.offlineothello.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette

/**
 * Learning mode's Show better, as a look back rather than an undo: the board [before] the mistake,
 * with the [better] move marked, the discs it would have flipped picked out, and the square
 * [played] instead ringed. The game itself stays as it is until the player takes the move back or keeps it.
 */
data class BetterMoveView(val before: Position, val better: Int, val played: Int) {
    val flips: Long get() = before.flips(better)
}

/** The look back while Show better is on, or null when the board shows the game as it is. */
val GameSession.betterMoveView: BetterMoveView?
    get() {
        val blunder = blunder?.takeIf { it.showBetter } ?: return null
        val ply = game.lastPly?.takeIf { !it.isPass && it.square == blunder.played } ?: return null
        if (!ply.before.isLegal(blunder.better)) return null
        return BetterMoveView(ply.before, blunder.better, blunder.played)
    }

/** This session as the board shows it: a move earlier while Show better looks back, so the scores and turn match the discs. */
fun GameSession.asOnBoard(): GameSession =
    if (betterMoveView == null) this else copy(game = game.copy(history = game.history.dropLast(1)))

/**
 * Covers the game's board with [view], framed in the app's accent so it reads as a look back. Not
 * the hint's gold, which is too close to the yellow border that marks an analysis board.
 */
@Composable
fun BetterMoveBoard(view: BetterMoveView, palette: BoardPalette) {
    val better = Squares.name(view.better).uppercase()
    val flipped = view.flips.countOneBits()
    val description = "The board before your move. $better would have flipped $flipped " +
        (if (flipped == 1) "disc" else "discs") + ", and ${Squares.name(view.played).uppercase()} is where you played."
    BoardCanvas(
        position = view.before,
        palette = palette,
        hint = view.better,
        played = view.played,
        highlights = view.flips,
        outline = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { contentDescription = description }.testTag("better_move_board"),
    )
}
