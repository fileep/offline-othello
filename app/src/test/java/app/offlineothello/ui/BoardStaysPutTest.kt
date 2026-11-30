package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.GameReview
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The board keeps its place and size whatever is switched on around it, in analysis mode, in a
 * game, in a review and in the puzzles, so nothing that appears or goes makes it jump. The assists
 * here are the ones the game menu, the analysis switches and the review menu change, and in the
 * puzzles everything from a puzzle being built to its answer, the daily puzzle and practice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w427dp-h852dp-xxhdpi", sdk = [35])
class BoardStaysPutTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review
    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("board-stays-put-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        // Engine details are on from the start: they are set in Settings, never on these screens.
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13, showDiagnostics = true),
        )
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            thinkAhead = false,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
    }

    private fun board(): DpRect = rule.onNodeWithTag("board_square", useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun settings(change: (Settings) -> Settings): () -> Unit = { rule.runOnIdle { viewModel.updateSettings(change) } }

    /** Makes each change in turn, checking after each that the board is where it was before them all. */
    private fun assertBoardStays(changes: List<Pair<String, () -> Unit>>) {
        rule.waitForIdle()
        val start = board()
        for ((what, change) in changes) {
            change()
            rule.waitForIdle()
            assertEquals(what, start, board())
        }
    }

    private fun playLast() = rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }

    @Test
    fun analysisModesSwitchesNeverMoveTheBoard() = analysisSwitches()

    /** Where the board has the least room, the details under it scroll rather than squeeze it. */
    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun analysisModesSwitchesNeverMoveTheBoardOnTheSmallestPhone() = analysisSwitches()

    private fun analysisSwitches() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        rule.runOnIdle { viewModel.editorReset(); viewModel.editorStart() }
        repeat(4) { playLast() }
        assertBoardStays(
            listOf(
                "move scores off" to { rule.runOnIdle { viewModel.setPlayTestTools { it.copy(scores = false) } } },
                "evaluation bar off" to { rule.runOnIdle { viewModel.setPlayTestTools { it.copy(evalBar = false) } } },
                "computer opponent on" to { rule.onNodeWithTag("computer_opponent").performClick() },
                "a move" to { playLast() },
                "computer opponent off" to { rule.onNodeWithTag("computer_opponent").performClick() },
                "evaluation bar on" to { rule.runOnIdle { viewModel.setPlayTestTools { it.copy(evalBar = true) } } },
                "move scores on" to { rule.runOnIdle { viewModel.setPlayTestTools { it.copy(scores = true) } } },
            ),
        )
    }

    @Test
    fun aGamesAssistsNeverMoveTheBoard() {
        rule.runOnIdle { viewModel.startNewGame() }
        assertBoardStays(
            listOf(
                "evaluation bar on" to settings { it.copy(showEvalBar = true) },
                "move scores on" to settings { it.copy(showMoveScores = true) },
                "a move" to { playLast() },
                "learning mode on" to settings { it.copy(learningMode = true) },
                "a hint" to { rule.runOnIdle { viewModel.requestHint() } },
                "all off" to settings { it.copy(showEvalBar = false, showMoveScores = false, learningMode = false) },
            ),
        )
    }

    @Test
    fun theReviewsSwitchesAndMovesNeverMoveTheBoard() {
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(3) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().first()) }
            rule.waitForIdle()
        }
        rule.runOnIdle { viewModel.resign() }
        rule.runOnIdle { viewModel.reviewFinishedGame() }
        assertBoardStays(
            listOf(
                "chart off" to settings { it.copy(reviewChart = false) },
                "move scores on" to settings { it.copy(reviewMoveScores = true) },
                "legal moves on" to settings { it.copy(reviewLegalMoves = true) },
                "best move off" to settings { it.copy(reviewBestMove = false) },
                "the next move" to { rule.runOnIdle { viewModel.reviewSeek(1) } },
                "the end" to { rule.runOnIdle { viewModel.reviewSeek(review.plyCount) } },
                "the start" to { rule.runOnIdle { viewModel.reviewSeek(0) } },
                "chart on" to settings { it.copy(reviewChart = true) },
                "move scores off" to settings { it.copy(reviewMoveScores = false) },
            ),
        )
    }

    @Test
    fun nothingInThePuzzlesMovesTheBoard() = puzzleChanges()

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun nothingInThePuzzlesMovesTheBoardOnTheSmallestPhone() = puzzleChanges()

    @Test
    @Config(qualifiers = "w360dp-h640dp-hdpi", fontScale = 2f)
    fun nothingInThePuzzlesMovesTheBoardAtDoubleFontSize() = puzzleChanges()

    /** Holds the next puzzle's search open, so the board can be checked while it is being built. */
    private fun holdSearches(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { engine.gate = it }

    private fun release(gate: CompletableDeferred<Unit>): () -> Unit = {
        engine.gate = null
        gate.complete(Unit)
    }

    private fun tap(square: () -> Int): () -> Unit = { rule.runOnIdle { viewModel.onPuzzleTapped(square()) } }

    private fun puzzleChanges() {
        // One move wins and the rest lose by more and more, as a real puzzle would, and a deeper look agrees.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 12 else -2 - 6 * index) }
        }
        engine.nearBest = { position -> listOf(RankedMove(position.legalSquares().first(), 12)) }
        engine.review = { position, _ -> MoveReview(position.legalSquares().first(), 10, -8) }
        val building = holdSearches()
        rule.runOnIdle { viewModel.openPuzzles() }
        val wrong = { puzzles.puzzle!!.moves.last().square }
        val alsoWrong = { puzzles.puzzle!!.moves[1].square }
        val best = { puzzles.puzzle!!.best.square }
        val onIdle = { action: () -> Unit -> { rule.runOnIdle(action) } }
        lateinit var nextBuild: CompletableDeferred<Unit>
        assertBoardStays(
            listOf(
                "today's puzzle built" to release(building),
                "a wrong move" to tap(wrong),
                "another wrong move" to tap(alsoWrong),
                "the answer" to onIdle { viewModel.revealPuzzle() },
                "a wrong move with the answer seen" to tap(wrong),
                "try again" to onIdle { viewModel.retryPuzzle() },
                "the winning move" to tap(best),
                "a day from the week" to { rule.onNodeWithTag("daily_week_2").performClick() },
                "the list of past days, opened and closed" to onIdle { viewModel.openPastDailies(); viewModel.closePastDailies() },
                "practice" to { rule.onNodeWithTag("puzzle_mode_practice").performClick() },
                "a practice puzzle missed" to tap(wrong),
                "its answer" to onIdle { viewModel.revealPuzzle() },
                "easy" to onIdle { viewModel.setPuzzleLevel(PuzzleLevel.EASY) },
                "midgame" to onIdle { viewModel.setPuzzleKind(PuzzleKind.MIDGAME) },
                "a new puzzle on its way" to onIdle {
                    nextBuild = holdSearches()
                    viewModel.nextPuzzle()
                },
                "the new puzzle" to { release(nextBuild)() },
                "the new puzzle solved" to tap(best),
                "unusual" to onIdle { viewModel.setPuzzleKind(PuzzleKind.UNUSUAL) },
                "its theme, once solved" to tap(best),
                "daily again" to { rule.onNodeWithTag("puzzle_mode_daily").performClick() },
            ),
        )
    }
}
