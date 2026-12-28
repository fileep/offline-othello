package app.offlineothello.ui

import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.PuzzleProgress
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.withSymmetricMovesEqual
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameClock
import app.offlineothello.game.GameMode
import app.offlineothello.game.GameResult
import app.offlineothello.game.Outcome
import app.offlineothello.game.GameReview
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlin.math.abs

enum class MenuScreen { MAIN, EDITOR, SETTINGS, STATISTICS, PAST_GAMES, ABOUT }

enum class Phase { HUMAN_TURN, ANIMATING, REVIEWING, AI_THINKING, PASSING, GAME_OVER }

sealed interface AppState {
    data class OutOfGame(val screen: MenuScreen = MenuScreen.MAIN) : AppState
    data class InGame(val session: GameSession) : AppState
    /** [moveScores] holds the scores of every legal move at each cursor scored so far, when the review asks for them. */
    data class InReview(val review: GameReview, val moveScores: Map<Int, List<RankedMove>> = emptyMap()) : AppState
    data class InPuzzles(val puzzles: PuzzleSession) : AppState
    data class InTutorial(val tutorial: TutorialState) : AppState
}

data class GameSession(
    val game: Game,
    val human: Disc,
    val difficultyStop: Int,
    val phase: Phase = Phase.HUMAN_TURN,
    val animation: FlipAnimation? = null,
    val hint: Int? = null,
    val hintLoading: Boolean = false,
    val menuOpen: Boolean = false,
    val result: GameResult? = null,
    val resultRecorded: Boolean = false,
    val engineWarning: Boolean = false,
    val reviewing: Boolean = false,
    val blunder: Blunder? = null,
    val moveScores: List<RankedMove>? = null,
    val scoringMoves: Boolean = false,
    val scoresExact: Boolean = false,
    /** The player has just undone a mistake, so this turn shows its moves' scores even with move scores off. */
    val mistakeUndone: Boolean = false,
    val engineReport: EngineReport? = null,
    val mode: GameMode = GameMode.VS_ENGINE,
    val redo: List<Int> = emptyList(),
    /** Predicted final margin from Black's side, from the latest time the moves were scored. */
    val evaluation: Int? = null,
    val bestLine: List<Int> = emptyList(),
    val resigned: Boolean = false,
    /** The review to go back to when this board was opened from one. */
    val returnTo: GameReview? = null,
    /** The puzzle to go back to when this game plays one out. Its result never counts. */
    val returnToPuzzle: PuzzleSession? = null,
    /** No hints, scores, engine details, learning mode or undo in this game until it is turned off. */
    val hardcore: Boolean = false,
    /** Hardcore since the first move and never switched off. Only such games go in the by-level record. */
    val hardcoreWholeGame: Boolean = hardcore,
    /**
     * A play test, started from Game Analysis or from a review. It never counts in the statistics
     * or past games, the player moves both sides unless the computer is switched on, and [tools]
     * decides what the board shows.
     */
    val fromSetup: Boolean = false,
    val tools: PlayTestTools = PlayTestTools(),
    /** Analysis mode was on at some point, so the result does not count in the statistics. */
    val analysisUsed: Boolean = false,
    /** The engine is searching on the player's turn, ahead of its own. */
    val pondering: Boolean = false,
    /** When the engine's current turn began, in System.currentTimeMillis time, or null when it is not thinking. */
    val engineThinkingSince: Long? = null,
    /** Kept as the saved game. Analysis boards and side trips from a review are not. */
    val savesProgress: Boolean = true,
    /** Whether this finished play test was kept in Past games. */
    val analysisSaved: Boolean = false,
    /** The latest rotation or mirror of a play test's board, while the board swings into place. */
    val boardTurn: BoardTurn? = null,
    /** A timed game's clocks, or null when the game is not timed. */
    val clock: GameClock? = null,
    /** The side whose time ran out. The game then ends like a resignation, so [resigned] is set too. */
    val timedOut: Disc? = null,
    /** A move just played that flips discs in all eight directions, until its celebration has run. */
    val superMove: SuperMove? = null,
) {
    val isFreePlay: Boolean get() = mode != GameMode.VS_ENGINE
    /** Whether the player has put down a disc. Both sides count when the player moves both. */
    val playerHasMoved: Boolean get() = game.hasMoveBy(human, bothSides = isFreePlay)
    val canUndo: Boolean get() = !resigned && !hardcore && playerHasMoved

    /** Hints, move scores, the evaluation bar and engine diagnostics. */
    val assistsAllowed: Boolean get() = !hardcore

    val isPlayTest: Boolean get() = fromSetup

    /** A finished play test, other than a puzzle's play-out, can be kept in Past games. */
    val canSaveAnalysis: Boolean get() = isPlayTest && returnToPuzzle == null && result != null

    /** In a play test, the computer plays whichever side the player does not while this is on. */
    val computerPlays: Boolean get() = fromSetup && mode == GameMode.VS_ENGINE

    val canToggleComputer: Boolean get() = fromSetup && result == null

    /** A play test's board can be rotated or mirrored at any time but while discs are turning over. */
    val canTurnBoard: Boolean get() = fromSetup && phase != Phase.ANIMATING

    /** A finished game that left the loser without a disc: won by the player, or by either side when one person plays both. */
    val celebratesWipeout: Boolean
        get() {
            val finished = result ?: return false
            return !resigned && finished.isWipeout && (isFreePlay || finished.outcome == Outcome.WIN)
        }

    /** The side that just passed, while that is the latest thing to have happened. */
    val passNotice: Disc? get() = game.lastPly?.takeIf { it.isPass }?.mover
}

/**
 * What a play test's board shows, switched from its game menu. Both are on from the start and
 * belong to the play test alone, so the settings for normal games stay as they are.
 */
data class PlayTestTools(
    val scores: Boolean = true,
    val evalBar: Boolean = true,
) {
    val wantsScores: Boolean get() = scores || evalBar
}

/** A rotation or mirror of the board, played as a brief animation. [id] tells one press from the next. */
data class BoardTurn(val id: Long, val symmetry: BoardSymmetry)

/**
 * A mistake learning mode has stopped the game for. [scores] are the moves the player had, best
 * first: at first only [better]'s and [played]'s, from the check that found it, then all of them.
 */
data class Blunder(
    val played: Int,
    val better: Int,
    val discsLost: Int,
    val scores: List<RankedMove> = emptyList(),
    /** Whether the search for the other moves' scores is over, even if it found none. */
    val scored: Boolean = false,
    /** Whether the scores were solved to the end of the game rather than estimated. */
    val exact: Boolean = false,
) {
    /**
     * This mistake with the [others] scored too, in the position [before] it. The check looked at
     * every move and found none better, so its two scores stand and the rest are held to the best.
     */
    fun withScores(before: Position, others: List<RankedMove>?, exact: Boolean): Blunder {
        if (others == null || scores.isEmpty()) return copy(scored = true)
        val best = scores.first().score
        val checked = scores.associate { before.play(it.square).symmetryKey() to it.score }
        val all = (scores + others.filter { before.isLegal(it.square) }.withSymmetricMovesEqual(before))
            .distinctBy { it.square }
            .map { move -> move.copy(score = checked[before.play(move.square).symmetryKey()] ?: minOf(move.score, best)) }
            .sortedWith(compareByDescending<RankedMove> { it.score }.thenByDescending { it.square == better })
        return copy(scores = all, scored = true, exact = this.exact && exact)
    }
}

data class PuzzleSession(
    val level: PuzzleLevel = PuzzleLevel.MEDIUM,
    val puzzle: Puzzle? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** The move tried this time round, or null while waiting for one. */
    val guess: Int? = null,
    /** The answer is on show. */
    val revealed: Boolean = false,
    /** How the rated attempt went. Once it is settled, nothing done here moves the rating again. */
    val attempt: PuzzleAttempt = PuzzleAttempt.UNTRIED,
    /** What this puzzle has done to the rating so far, once it has been rated. */
    val ratingChange: Int? = null,
    /** The day of the daily puzzle on show, which may be a past one. Null for practice puzzles. */
    val day: Long? = null,
    /** How far building the puzzle has got, while [loading]. */
    val progress: PuzzleProgress? = null,
    /** Every day's puzzle back to the first, newest first, while that list is open. */
    val pastDays: List<DailyDay>? = null,
) {
    val solved: Boolean get() = guess != null && puzzle?.wins(guess) == true
    val finished: Boolean get() = solved || revealed
    val attempted: Boolean get() = attempt != PuzzleAttempt.UNTRIED

    /** The answer can be asked for once the puzzle has had a guess, and until it is won or shown. */
    val canReveal: Boolean get() = puzzle != null && attempted && !finished

    /** A move has been played or the answer shown, so the puzzle can be played on from its start. */
    val canPlayOut: Boolean get() = puzzle != null && (guess != null || revealed)
}

/** A day in the list of daily puzzles. [attempt] is null for a day whose puzzle was never opened. */
data class DailyDay(val day: Long, val attempt: PuzzleAttempt?)

/** How many days' puzzles show above the daily puzzle, today's included. */
internal const val DAILY_WEEK = 7

/** [kind]'s levels for practice, easiest first. The daily puzzle is not one of them. */
internal fun practiceLevels(kind: PuzzleKind): List<PuzzleLevel> =
    PuzzleLevel.entries.filter { it.kind == kind && it != PuzzleLevel.DAILY }

data class FlipAnimation(
    val id: Long,
    val placed: Int,
    val flips: Long,
    val mover: Disc,
    val flipMs: Int,
    val staggerMs: Int,
) {
    val totalMs: Int = flipMs + staggerMs * Squares.list(flips).maxOf { stepsFromPlaced(it) }

    fun isFlipping(square: Int): Boolean = flips and Squares.bit(square) != 0L

    /** 0 before this disc starts turning, 1 once it has finished. */
    fun progress(square: Int, elapsedMs: Float): Float =
        ((elapsedMs - stepsFromPlaced(square) * staggerMs) / flipMs).coerceIn(0f, 1f)

    private fun stepsFromPlaced(square: Int): Int = maxOf(
        abs(Squares.file(square) - Squares.file(placed)),
        abs(Squares.rank(square) - Squares.rank(placed)),
    ) - 1
}

enum class Brush(val label: String) {
    BLACK("Black"),
    WHITE("White"),
    EMPTY("Erase"),
}

data class EditorState(
    val black: Long = Position.START.black,
    val white: Long = Position.START.white,
    val sideToMove: Disc = Disc.BLACK,
    val brush: Brush = Brush.BLACK,
    val error: String? = null,
) {
    val position: Position get() = Position(black, white, sideToMove)

    /** Who actually moves first: the chosen side, or the other one if the chosen side has to pass. */
    val firstMover: Disc get() = if (position.mustPass) sideToMove.opposite else sideToMove
}
