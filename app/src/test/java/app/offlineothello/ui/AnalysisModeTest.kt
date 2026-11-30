package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Analysis mode: its controls, its game menu, rotating and mirroring the board, and leaving a puzzle play-out. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class AnalysisModeTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val d3 = Squares.of(3, 2)
    private val c4 = Squares.of(2, 3)

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("analysis-mode-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(
                playAs = PlayAs.BLACK,
                tutorialSeen = true,
                animationSpeed = AnimationSpeed.INSTANT,
                difficultyStop = Difficulties.MIN_STOP + 5,
            ),
        )
        engine = FakeEngine()
        viewModel = createViewModel()
    }

    // Random(3) builds a puzzle at once against the fake engine, as in PuzzleFeaturesTest.
    private fun createViewModel() = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(3),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
    )

    // ---------------------------------------------------------------- rotating and mirroring

    @Test
    fun aQuarterTurnIsClockwiseAsShownAndFourComeBackRound() {
        val rotate = BoardSymmetry.ROTATE
        // With a1 at the top left: a1 to h1 at the top right, h1 to h8 at the bottom right.
        assertEquals(Squares.of(7, 0), rotate.square(Squares.of(0, 0)))
        assertEquals(Squares.of(7, 7), rotate.square(Squares.of(7, 0)))
        assertEquals(Squares.of(2, 4), rotate.square(Squares.of(4, 5)))
        assertEquals(Squares.PASS, rotate.square(Squares.PASS))
        val game = Game.replay(Position.START, listOf(d3, Squares.of(2, 2), c4))
        var turned = game
        repeat(4) { turned = rotate.game(turned) }
        assertEquals(game, turned)
    }

    @Test
    fun aMirrorSwapsLeftAndRightAndTwiceUndoesIt() {
        val mirror = BoardSymmetry.MIRROR
        assertEquals(Squares.of(7, 0), mirror.square(Squares.of(0, 0)))
        assertEquals(Squares.of(4, 2), mirror.square(d3))
        val game = Game.replay(Position.START, listOf(d3, Squares.of(2, 2)))
        assertEquals(game, mirror.game(mirror.game(game)))
    }

    @Test
    fun aTurnedGameIsTheSameGamePlayedOnTheTurnedBoard() {
        // Five moves from the start, the last few with more than one disc turning.
        val moves = listOf(d3, Squares.of(2, 2), c4, Squares.of(4, 2), Squares.of(5, 2))
        val game = Game.replay(Position.START, moves)
        for (symmetry in BoardSymmetry.entries) {
            val turned = symmetry.game(game)
            assertEquals(symmetry.name, Game.replay(turned.start, moves.map(symmetry::square)), turned)
        }
    }

    @Test
    fun turningKeepsTheMovesSoUndoRedoAndRestartCarryOnTurned() {
        viewModel.editorStart()
        viewModel.onCellTapped(d3)
        val before = session.game
        val searches = engine.scoreRequests.size
        viewModel.turnBoard(BoardSymmetry.ROTATE)
        assertEquals(BoardSymmetry.ROTATE.game(before), session.game)
        // The scores turned with the board instead of being searched again.
        assertEquals(searches, engine.scoreRequests.size)
        val scores = session.moveScores!!
        assertTrue(scores.isNotEmpty() && scores.all { session.game.position.isLegal(it.square) })

        viewModel.undo()
        assertEquals(BoardSymmetry.ROTATE.position(Position.START), session.game.position)
        viewModel.turnBoard(BoardSymmetry.MIRROR)
        viewModel.redo()
        val both = { position: Position -> BoardSymmetry.MIRROR.position(BoardSymmetry.ROTATE.position(position)) }
        assertEquals(both(Position.START.play(d3)), session.game.position)
        viewModel.restart()
        assertEquals(both(Position.START), session.game.position)
    }

    @Test
    fun turningWhileTheComputerThinksStartsItsSearchAgainOnTheTurnedBoard() {
        viewModel.startPlayTest(Position.START, computerSide = Disc.WHITE)
        viewModel.changeDifficulty(Difficulties.MAX_STOP)
        engine.gate = CompletableDeferred()
        viewModel.onCellTapped(d3)
        assertEquals(Phase.AI_THINKING, session.phase)
        viewModel.turnBoard(BoardSymmetry.MIRROR)
        engine.gate!!.complete(Unit)
        engine.gate = null
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, session.game.history.size)
        assertEquals(BoardSymmetry.MIRROR.position(Position.START.play(d3)), session.game.history[1].before)
        assertEquals(Disc.WHITE, session.game.history[1].mover)
    }

    @Test
    fun onlyAPlayTestsBoardTurns() {
        viewModel.startNewGame()
        viewModel.turnBoard(BoardSymmetry.ROTATE)
        assertEquals(Position.START, session.game.position)
        assertNull(session.boardTurn)
    }

    @Test
    fun turningTheBoardPlaysABriefAnimationThenSettles() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) }
            viewModel.editorStart()
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("rotate_board").performClick()
        rule.mainClock.advanceTimeByFrame()
        assertEquals(BoardSymmetry.ROTATE, session.boardTurn?.symmetry)
        rule.mainClock.advanceTimeBy(400)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(session.boardTurn)
        assertEquals(BoardSymmetry.ROTATE.position(Position.START), session.game.position)
    }

    // ---------------------------------------------------------------- the computer opponent

    @Test
    fun theLevelBelongsToThePlayTestAndCanBePickedWhileTheComputerIsOff() {
        val chosen = viewModel.settings.value.difficultyStop
        viewModel.editorStart()
        val searches = engine.requests.size
        viewModel.changeDifficulty(Difficulties.MIN_STOP + 1)
        assertEquals(Difficulties.MIN_STOP + 1, session.difficultyStop)
        assertFalse(session.computerPlays)
        assertEquals(searches, engine.requests.size)

        // Switched on, the computer takes Black, which is to move, and moves at once.
        viewModel.setComputerPlays(true)
        assertEquals(Disc.WHITE, session.human)
        assertEquals(listOf(Disc.BLACK), session.game.history.map { it.mover })
        assertEquals(Difficulties.MIN_STOP + 1, session.difficultyStop)

        viewModel.exitToMenu()
        assertEquals(chosen, viewModel.settings.value.difficultyStop)
        viewModel.editorStart()
        assertEquals(chosen, session.difficultyStop)
    }

    @Test
    fun theAnalysisScreenHasTheComputerSwitchItsLevelAndTheTurnButtons() {
        val chosen = viewModel.settings.value.difficultyStop
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.editorStart() }
        rule.onNodeWithTag("game_difficulty").assertTextEquals("Analysis")
        rule.onNodeWithTag("computer_opponent").assertIsOff()
        for (gone in listOf("play_test_tools", "tool_computer", "tool_scores", "best_line", "position_stats")) {
            rule.onNodeWithTag(gone).assertDoesNotExist()
        }
        rule.onNodeWithContentDescription("Rotate board 90 degrees clockwise").assertIsEnabled()
        rule.onNodeWithContentDescription("Mirror board left to right").assertIsEnabled()
        // Move scores and the evaluation bar are on from the start.
        rule.onNodeWithTag("evaluation_bar", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("score_d3").assertExists()

        // Greyed out but still there to slide while the computer is off, and the settings never change.
        val level = Difficulties.MIN_STOP + 2
        rule.onNodeWithTag("analysis_level_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(level.toFloat()) }
        rule.waitForIdle()
        assertEquals(level, session.difficultyStop)
        assertFalse(session.computerPlays)
        assertEquals(chosen, viewModel.settings.value.difficultyStop)
        rule.onNodeWithTag("analysis_level", useUnmergedTree = true).assertTextEquals(Difficulties.forStop(level).label)

        rule.onNodeWithTag("computer_opponent").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("computer_opponent").assertIsOn()
        assertEquals(1, session.game.history.size)
        rule.onNodeWithTag("analysis_level", useUnmergedTree = true).assertTextEquals(Difficulties.forStop(level).label)
    }

    // ---------------------------------------------------------------- the game menu

    @Test
    fun theGameMenuHasNoUndoOrEngineDiagnostics() {
        viewModel.updateSettings { it.copy(showDiagnostics = true) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.startNewGame() }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_undo").assertDoesNotExist()
        rule.onNodeWithTag("menu_diagnostics").assertDoesNotExist()
        rule.onNodeWithTag("menu_position_stats").assertDoesNotExist()
        rule.onNodeWithTag("menu_move_scores").performScrollTo().assertIsOff()
        rule.onNodeWithTag("menu_hardcore").performScrollTo().assertIsOff()
    }

    @Test
    fun theAnalysisMenuIsTheGameMenuLessWhatTheScreenAlreadyHas() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.editorStart() }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_restart").assertExists()
        rule.onNodeWithTag("menu_exit").assertTextEquals("Return to main menu")
        for (gone in listOf(
            "menu_undo", "menu_diagnostics", "menu_position_stats", "menu_difficulty_slider", "menu_hardcore",
            "menu_learning_mode", "menu_resign", "menu_play_test_note", "menu_main_menu",
        )) {
            rule.onNodeWithTag(gone).assertDoesNotExist()
        }
        rule.onNodeWithTag("menu_eval_bar").performScrollTo().assertIsOn()
        rule.onNodeWithTag("menu_move_scores").performScrollTo().assertIsOn()

        // Switched off here, they stay off for this play test alone: the settings for games are untouched.
        rule.onNodeWithTag("menu_move_scores").performClick()
        rule.waitForIdle()
        assertFalse(session.tools.scores)
        assertFalse(viewModel.settings.value.showMoveScores)
        rule.onNodeWithTag("menu_close").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("score_d3").assertDoesNotExist()
        rule.onNodeWithTag("evaluation_bar", useUnmergedTree = true).assertExists()

        // Turning on the move scores in Settings does not turn them back on here.
        rule.runOnIdle { viewModel.updateSettings { it.copy(showMoveScores = true, showEvalBar = false) } }
        rule.onNodeWithTag("score_d3").assertDoesNotExist()
        rule.onNodeWithTag("evaluation_bar", useUnmergedTree = true).assertExists()
    }

    @Test
    fun theDiagnosticsSettingAlsoShowsTheEngineInAnalysis() {
        viewModel.updateSettings { it.copy(showDiagnostics = true) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.editorStart() }
        // Nobody else moves while the player moves both sides, so there is nothing to show.
        rule.onNodeWithTag("engine_diagnostics").assertDoesNotExist()
        rule.onNodeWithTag("computer_opponent").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("engine_diagnostics").assertExists()
    }

    // ---------------------------------------------------------------- leaving

    @Test
    fun aBoardFromAReviewOffersTheReviewAndTheMainMenu() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle {
            viewModel.startNewGame()
            viewModel.onCellTapped(d3)
            viewModel.resign()
            viewModel.reviewFinishedGame()
            viewModel.reviewSeek(1)
            viewModel.exploreFromReview()
        }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_exit").assertTextEquals("Back to review")
        rule.onNodeWithTag("menu_main_menu").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    private fun playOutAPuzzle() {
        // The lowest legal square wins by 10 and every other move loses, which suits every endgame level.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -2 * index) }
        }
        viewModel.openPuzzles()
        val puzzle = (viewModel.state.value as AppState.InPuzzles).puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.best.square)
        viewModel.playOutPuzzle()
        assertTrue(session.returnToPuzzle != null)
    }

    @Test
    fun aPuzzlePlayOutsMenuGoesBackToThePuzzleOrToTheMainMenu() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { playOutAPuzzle() }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_exit").assertTextEquals("Back to puzzle")
        rule.onNodeWithTag("menu_main_menu").performScrollTo().assertTextEquals("Main menu")
        rule.onNodeWithTag("menu_exit").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.state.value is AppState.InPuzzles)

        rule.runOnIdle { viewModel.playOutPuzzle() }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_main_menu").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun aFinishedPuzzlePlayOutOffersThePuzzleAndTheMainMenu() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle {
            playOutAPuzzle()
            var guard = 0
            while (session.phase != Phase.GAME_OVER && guard++ < 70) {
                viewModel.onCellTapped(session.game.position.legalSquares().first())
            }
        }
        rule.onNodeWithTag("result_card").assertExists()
        rule.onNodeWithTag("result_menu_button").assertTextEquals("Back to puzzle")
        rule.onNodeWithTag("result_main_menu").assertTextEquals("Main menu")
        rule.onNodeWithTag("result_main_menu").performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
        assertTrue(viewModel.stats.value.values.all { it.wins + it.losses + it.draws == 0 })
        assertEquals(null, viewModel.saved.value)
    }
}
