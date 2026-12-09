package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.AnimationSpeed
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class GameFlowUiTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    // Every square black except an empty a1 and a white b1.
    private val oneMoveLeftBlack = (Squares.bit(0) or Squares.bit(1)).inv()
    private val oneMoveLeftWhite = Squares.bit(1)

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("ui-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        engine = FakeEngine()
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun startGame() {
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun menuLeadsIntoAGameWithFourDiscs() {
        rule.onNodeWithTag("main_title").assertIsDisplayed()
        startGame()
        rule.onNodeWithTag("score_black").assertTextEquals("2")
        rule.onNodeWithTag("score_white").assertTextEquals("2")
        rule.onNodeWithTag("status_text").assertIsDisplayed()
    }

    @Test
    fun onlyLegalSquaresAcceptTaps() {
        startGame()
        rule.onNodeWithTag("cell_d3").assertIsEnabled()
        rule.onNodeWithTag("cell_a1").assertIsNotEnabled()
        rule.onNodeWithTag("cell_d4").assertIsNotEnabled()
    }

    @Test
    fun playingAMoveGetsAnEngineReply() {
        startGame()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        assertEquals(2, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun undoGoesBackAndThenDisablesItself() {
        startGame()
        rule.onNodeWithTag("undo_button").assertIsNotEnabled()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("undo_button").assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("score_black").assertTextEquals("2")
        rule.onNodeWithTag("score_white").assertTextEquals("2")
        rule.onNodeWithTag("undo_button").assertIsNotEnabled()
    }

    @Test
    fun menuRestartsTheGame() {
        startGame()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_restart").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(2, session.game.history.size)
        rule.onNodeWithTag("confirm_yes").performClick()
        rule.waitForIdle()
        assertEquals(0, session.game.history.size)
        rule.onNodeWithTag("score_black").assertTextEquals("2")
    }

    @Test
    fun menuChangesDifficultyForThisGame() {
        startGame()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_difficulty_slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(22f) }
        rule.waitForIdle()
        assertEquals(22, session.difficultyStop)
        rule.onNodeWithTag("menu_difficulty_name", useUnmergedTree = true).assertTextEquals("Difficulty: 22 · Expert")
        rule.onNodeWithTag("menu_difficulty_slider_up").performClick()
        rule.waitForIdle()
        assertEquals(23, session.difficultyStop)
        rule.onNodeWithTag("menu_close").performClick()
        rule.onNodeWithTag("game_difficulty").assertTextEquals("23 · Expert")
    }

    @Test
    fun stepButtonsMoveOneLevelAtATime() {
        rule.onNodeWithTag("difficulty_slider_up").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(14, viewModel.settings.value.difficultyStop)
        rule.onNodeWithTag("difficulty_name").assertTextEquals("14 · Intermediate")
        rule.onNodeWithTag("difficulty_slider_down").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(13, viewModel.settings.value.difficultyStop)
    }

    @Test
    fun stepButtonsStopAtTheEndsOfTheScale() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(difficultyStop = 30) } }
        rule.waitForIdle()
        rule.onNodeWithTag("difficulty_slider_up").assertIsNotEnabled()
        rule.runOnIdle { viewModel.updateSettings { it.copy(difficultyStop = 1) } }
        rule.waitForIdle()
        rule.onNodeWithTag("difficulty_slider_down").assertIsNotEnabled()
    }

    @Test
    fun learningModeSwitchIsRemembered() {
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.onNodeWithTag("setting_learning_mode").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(viewModel.settings.value.learningMode)
        assertTrue(SettingsStore(prefs).load().learningMode)
    }

    @Test
    fun blunderCardExplainsTheMoveAndShowsABetterOne() {
        engine.review = { _, _ -> MoveReview(Squares.of(2, 3), 4, -5) }
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(learningMode = true) }
            // After D3 and C3, where B3 and C4 are not mirror images of each other.
            viewModel.startFromPosition(Position.START.play(19).play(18), Disc.BLACK)
        }
        rule.onNodeWithTag("cell_b3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("blunder_text").assertTextEquals("B3 costs you about 9 discs.")
        rule.onNodeWithTag("show_better_move").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("better_move_text").assertTextEquals("C4 was the better move.")
        rule.onNodeWithTag("keep_blunder").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("blunder_card").assertDoesNotExist()
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun showBetterLooksBackAtTheBoardBeforeTheMoveWithoutUndoingIt() {
        engine.review = { _, _ -> MoveReview(Squares.of(2, 3), 4, -5) }
        val before = Position.START.play(19).play(18)
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(learningMode = true) }
            viewModel.startFromPosition(before, Disc.BLACK)
        }
        rule.onNodeWithTag("cell_b3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("better_move_board").assertDoesNotExist()
        val played = session.game

        rule.onNodeWithTag("show_better_move").performClick()
        rule.waitForIdle()
        val view = session.betterMoveView!!
        assertEquals(before, view.before)
        assertEquals(before.flips(Squares.of(2, 3)), view.flips)
        rule.onNodeWithTag("better_move_board").assertContentDescriptionEquals(
            "The board before your move. C4 would have flipped 1 disc, and B3 is where you played.",
        )
        rule.onNodeWithTag("better_move_note").assertExists()
        // The scores look back with the board.
        rule.onNodeWithTag("score_black").assertTextEquals("3")
        // Only a look back: the game itself has not moved.
        assertEquals(played, session.game)
        assertEquals(Phase.REVIEWING, session.phase)

        // Show my move goes back to the board as it is, and the card stays for the choice.
        rule.onNodeWithTag("hide_better_move").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("better_move_board").assertDoesNotExist()
        rule.onNodeWithTag("blunder_card").assertExists()
        rule.onNodeWithTag("score_black").assertTextEquals("5")
        assertEquals(played, session.game)

        rule.onNodeWithTag("show_better_move").performClick()
        rule.onNodeWithTag("take_back_blunder").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("better_move_board").assertDoesNotExist()
        assertEquals(before, session.game.position)
        assertEquals(Squares.of(2, 3), session.hint)
    }

    @Test
    fun statisticsStartEmpty() {
        rule.onNodeWithTag("open_statistics").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("stats_empty").assertIsDisplayed()
    }

    @Test
    fun statisticsListOnlyTheLevelsPlayed() {
        rule.runOnIdle {
            // The by-level table keeps hardcore games only.
            viewModel.updateSettings { it.copy(hardcore = true) }
            viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.BLACK)
        }
        rule.onNodeWithTag("cell_a1").performClick()
        rule.waitForIdle()
        rule.runOnIdle { viewModel.exitToMenu() }
        rule.onNodeWithTag("open_statistics").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("stats_13").assertIsDisplayed()
        rule.onNodeWithTag("stats_12").assertDoesNotExist()
    }

    @Test
    fun menuReturnsToTheMainMenuWithAContinueOption() {
        startGame()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_exit").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("main_title").assertIsDisplayed()
        rule.onNodeWithTag("continue_game").performScrollTo().assertIsDisplayed()
        assertEquals(1, engine.releaseCalls)

        rule.onNodeWithTag("continue_game").performClick()
        rule.waitForIdle()
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun leavingBeforeTheFirstMoveOffersNothingToContinue() {
        startGame()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_exit").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("main_title").assertIsDisplayed()
        rule.onNodeWithTag("continue_game").assertDoesNotExist()
        // Nothing is lost, so New game starts straight away.
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("confirm_card").assertDoesNotExist()
        assertTrue(viewModel.state.value is AppState.InGame)
    }

    @Test
    fun newGameOverASavedGameAsksFirst() {
        startGame()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_exit").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.onNodeWithTag("confirm_card").assertIsDisplayed()
        rule.onNodeWithTag("confirm_no").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.state.value is AppState.OutOfGame)
    }

    @Test
    fun winningShowsResultAndScore() {
        rule.runOnIdle {
            viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.BLACK)
        }
        rule.onNodeWithTag("cell_a1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("result_card").assertIsDisplayed()
        // 64-0 leaves White without a disc, which earns the wipeout title.
        rule.onNodeWithTag("result_title").assertTextEquals("Total eclipse!")
        rule.onNodeWithTag("result_score").assertTextEquals("Black 64 – White 0")
    }

    @Test
    fun losingShowsResult() {
        rule.runOnIdle {
            viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.WHITE)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("result_title").assertTextEquals("You lose")
    }

    @Test
    fun playAgainStartsOverFromTheResultCard() {
        val start = Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK)
        rule.runOnIdle { viewModel.startFromPosition(start, Disc.BLACK) }
        rule.onNodeWithTag("cell_a1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("play_again_button").performClick()
        rule.waitForIdle()
        assertEquals(start, session.game.position)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun passIsAnnounced() {
        rule.runOnIdle {
            viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.WHITE), Disc.BLACK)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("pass_notice").assertTextEquals("White has no legal moves and passes.")
    }

    @Test
    fun flipAnimationHoldsTheEngineBackUntilItEnds() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) } }
        startGame()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("cell_d3").performClick()
        rule.mainClock.advanceTimeByFrame()
        assertEquals(Phase.ANIMATING, session.phase)
        assertEquals(0, engine.requests.size)

        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1, engine.requests.size)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun instantModeSkipsTheAnimation() {
        startGame()
        rule.onNodeWithTag("cell_d3").performClick()
        rule.waitForIdle()
        assertEquals(null, session.animation)
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun settingsScreenChangesTheBoardTheme() {
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("theme_walnut").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(BoardTheme.WALNUT, viewModel.settings.value.boardTheme)
        assertEquals(BoardTheme.WALNUT, SettingsStore(prefs).load().boardTheme)
    }

    @Test
    fun editorStartsAGameFromAPaintedPosition() {
        rule.onNodeWithTag("open_editor").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("brush_empty").performScrollTo().performClick()
        rule.onNodeWithTag("editor_d4").performClick()
        rule.onNodeWithTag("editor_start").performClick()
        rule.waitForIdle()
        assertEquals(Position.START.whiteCount - 1, session.game.start.whiteCount)
    }
}
