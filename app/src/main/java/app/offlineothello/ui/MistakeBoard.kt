package app.offlineothello.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.offlineothello.data.Settings
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette

/**
 * What the board shows while learning mode's mistake card is up: the board [before] the mistake with
 * its moves' [scores], best first, and the square [played] ringed. It is a look back rather than an
 * undo, so the game itself stays as it is until the player undoes the move or keeps it.
 */
data class MistakeView(val before: Position, val played: Int, val scores: List<RankedMove>)

/** The mistake the card is up for. Its discs finish flipping first, so the player sees the move they made. */
val GameSession.shownMistake: Blunder? get() = blunder?.takeIf { animation == null }

/** The look back while the mistake card is up, or null when the board shows the game as it is. */
val GameSession.mistakeView: MistakeView?
    get() {
        val mistake = shownMistake ?: return null
        val ply = game.lastPly?.takeIf { !it.isPass && it.square == mistake.played } ?: return null
        return MistakeView(ply.before, mistake.played, mistake.scores)
    }

/** Whether this turn's scores show because the player has just undone a mistake, whatever the move scores setting. */
fun GameSession.showsScoresAfterMistake(settings: Settings): Boolean = mistakeUndone && settings.learningMode

/** This session as the board shows it: a move earlier during a look back, so the disc counts and turn match the discs. */
fun GameSession.asOnBoard(): GameSession =
    if (mistakeView == null) this else copy(game = game.copy(history = game.history.dropLast(1)))

/**
 * Covers the game's board with [view], framed in the app's accent so it reads as a look back. Not
 * the hint's gold, which is too close to the yellow border that marks an analysis board.
 */
@Composable
fun MistakeBoard(view: MistakeView, palette: BoardPalette, showLegalMoves: Boolean) {
    val scored = view.scores.fold(0L) { bits, move -> bits or Squares.bit(move.square) }
    val description = "The board before your move, with its moves scored. ${Squares.name(view.played).uppercase()} is where you played."
    BoardCanvas(
        position = view.before,
        palette = palette,
        // Until a move's score is in, its dot says it could be played.
        legalMoves = if (showLegalMoves) view.before.legalMoves() and scored.inv() else 0L,
        played = view.played,
        outline = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { contentDescription = description }.testTag("mistake_board"),
    )
    MoveScoreLabels(view.scores, palette)
}
