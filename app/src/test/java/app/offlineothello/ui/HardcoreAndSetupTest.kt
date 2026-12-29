package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.withSymmetricMovesEqual
import app.offlineothello.game.Bitboards
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameCodec
import app.offlineothello.game.GameMode
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.Squares
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class HardcoreAndSetupTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val d3 = Squares.of(3, 2)

    // Every square black except an empty a1 and a white b1, so Black's a1 ends the game.
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("hardcore-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        engine = FakeEngine()
        viewModel = createViewModel()
    }

    private fun createViewModel() = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
    )

    private fun allAssistsOn(hardcore: Boolean) = viewModel.updateSettings {
        it.copy(
            hardcore = hardcore,
            learningMode = true,
            showMoveScores = true,
            showEvalBar = true,
            showDiagnostics = true,
        )
    }

    @Test
    fun aHardcoreGameHasNoHintsScoresLearningModeOrUndo() {
        allAssistsOn(hardcore = true)
        viewModel.startNewGame()
        assertTrue(session.hardcore)
        assertTrue(engine.scoreRequests.isEmpty())

        viewModel.requestHint()
        assertNull(session.hint)
        assertFalse(session.hintLoading)

        viewModel.onCellTapped(d3)
        assertTrue(engine.reviewRequests.isEmpty())
        assertNull(session.engineReport)
        assertEquals(2, session.game.history.size)
        assertFalse(session.canUndo)
        viewModel.undo()
        assertEquals(2, session.game.history.size)
        assertTrue(engine.scoreRequests.isEmpty())
    }

    @Test
    fun hardcoreTurnedOffAppliesToThisGameOnly() {
        allAssistsOn(hardcore = true)
        viewModel.startNewGame()
        viewModel.setHardcoreForGame(false)
        assertFalse(session.hardcore)
        assertTrue(viewModel.settings.value.hardcore)
        assertEquals(1, engine.scoreRequests.size)
        viewModel.onCellTapped(d3)
        assertTrue(session.canUndo)

        viewModel.exitToMenu()
        viewModel.startNewGame()
        assertTrue(session.hardcore)
    }

    @Test
    fun turningHardcoreOnMidGameClearsWhatItHides() {
        allAssistsOn(hardcore = false)
        viewModel.startNewGame()
        viewModel.requestHint()
        assertTrue(session.hint != null && session.moveScores != null)
        viewModel.setHardcoreForGame(true)
        assertNull(session.hint)
        assertNull(session.moveScores)
        assertFalse(session.canUndo)
    }

    @Test
    fun hardcoreIsKeptWhenAGameIsContinuedAndIgnoredForTwoPlayers() {
        viewModel.updateSettings { it.copy(hardcore = true) }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        viewModel = createViewModel()
        viewModel.continueSavedGame()
        assertTrue(session.hardcore)
        viewModel.exitToMenu()

        viewModel.startTwoPlayerGame()
        assertFalse(session.hardcore)
        assertTrue(session.canUndo || session.game.history.isEmpty())
    }

    @Test
    fun theEditorAlwaysStartsAPlayTestThatLeavesTheSavedGameAlone() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        viewModel.editorStart()
        assertTrue(session.isPlayTest)
        assertEquals(GameMode.ANALYSIS, session.mode)
        assertFalse(session.computerPlays)
        viewModel.onCellTapped(d3)
        // Nobody answers: the player moves both sides.
        assertEquals(1, session.game.history.size)
        viewModel.exitToMenu()
        assertEquals(saved, viewModel.saved.value)
    }

    @Test
    fun theComputerMovesAtOnceForTheSideToMoveAndThenAnswersEveryMove() {
        viewModel.editorStart()
        viewModel.onCellTapped(d3)
        // White to move: switched on now, the computer plays White straight away and the player takes Black.
        viewModel.setComputerPlays(true)
        assertTrue(session.computerPlays)
        assertEquals(Disc.BLACK, session.human)
        assertEquals(2, session.game.history.size)
        assertEquals(Disc.WHITE, session.game.history.last().mover)
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        assertEquals(4, session.game.history.size)
        assertEquals(Disc.BLACK, session.game.position.sideToMove)

        viewModel.setComputerPlays(false)
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        assertEquals(5, session.game.history.size)
    }

    @Test
    fun aPlayTestNeverCountsEvenWhenTheComputerPlays() {
        viewModel.startPlayTest(nearlyOver, computerSide = Disc.WHITE)
        assertTrue(session.computerPlays)
        viewModel.onCellTapped(0)
        assertTrue(session.game.position.isGameOver)
        viewModel.exitToMenu()
        assertTrue(viewModel.stats.value.values.all { it.wins + it.losses + it.draws == 0 })
        assertTrue(viewModel.archive.value.isEmpty())
        assertEquals(null, viewModel.saved.value)
    }

    @Test
    fun theDifficultyCanChangeWhileTheComputerPlays() {
        viewModel.startPlayTest(Position.START, computerSide = Disc.WHITE)
        viewModel.changeDifficulty(24)
        assertEquals(24, session.difficultyStop)
        viewModel.onCellTapped(d3)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun exploringFromAReviewIsAPlayTestToo() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        viewModel.reviewFinishedGame()
        viewModel.reviewSeek(1)
        viewModel.exploreFromReview()
        assertTrue(session.isPlayTest)
        assertTrue(session.returnTo != null)
        viewModel.setComputerPlays(true)
        assertTrue(session.computerPlays)
    }

    @Test
    fun aPlayTestShowsWhatItsSwitchesAskFor() {
        viewModel.editorStart()
        assertEquals(1, engine.scoreRequests.size)
        assertTrue(session.moveScores != null)
        viewModel.setPlayTestTools { it.copy(scores = false, evalBar = false) }
        assertFalse(session.tools.scores)
        assertEquals(null, session.moveScores)
        viewModel.setPlayTestTools { it.copy(scores = true) }
        assertEquals(2, engine.scoreRequests.size)
    }

    @Test
    fun theEditorWarnsWhenTheOtherSideMovesFirst() {
        assertEquals(null, editorWarning(EditorState()))
        // White to move in the nearly finished position has no move, so Black goes first.
        val passing = EditorState(black = nearlyOver.black, white = nearlyOver.white, sideToMove = Disc.WHITE)
        assertEquals(Disc.BLACK, passing.firstMover)
        assertEquals("White has no legal move here, so Black moves first.", editorWarning(passing))
    }

    @Test
    fun mirrorImageMovesShareTheirScore() {
        val start = Position.START
        val scored = listOf(RankedMove(19, 0), RankedMove(26, -1), RankedMove(37, -1), RankedMove(44, -1))
        assertEquals(listOf(0, 0, 0, 0), scored.withSymmetricMovesEqual(start).map { it.score })

        engine.scores = { scored.reversed() }
        viewModel.editorStart()
        assertEquals(listOf(0, 0, 0, 0), session.moveScores!!.map { it.score })
    }

    @Test
    fun symmetryKeysMatchAcrossAllEightSymmetries() {
        // a1, b1 and c2 against e3: lopsided enough that no rotation or reflection maps it onto itself.
        val position = Position(Squares.bit(0) or Squares.bit(1) or Squares.bit(10), Squares.bit(20), Disc.BLACK)
        val key = position.symmetryKey()
        for (symmetry in 0 until Bitboards.SYMMETRIES) {
            val image = Position(
                Bitboards.transform(position.black, symmetry),
                Bitboards.transform(position.white, symmetry),
                position.sideToMove,
            )
            assertEquals(key, image.symmetryKey())
        }
        val images = (0 until Bitboards.SYMMETRIES).map { Bitboards.transform(position.black, it) }.toSet()
        assertEquals(8, images.size)
        assertTrue(Position.START.play(19).symmetryKey() != Position.START.play(19).play(18).symmetryKey())
    }

    @Test
    fun oldSettingsMoveToTheNewOnes() {
        prefs.edit().clear().putBoolean("settings_flip_animation", false).putBoolean("settings_battery_saver", true)
            .putInt("settings_max_think_seconds", 7).putBoolean("settings_position_stats", true).commit()
        val store = SettingsStore(prefs)
        val loaded = store.load()
        assertEquals(AnimationSpeed.INSTANT, loaded.animationSpeed)
        store.save(loaded)
        assertFalse(prefs.contains("settings_flip_animation"))
        assertFalse(prefs.contains("settings_battery_saver"))
        assertFalse(prefs.contains("settings_max_think_seconds"))
        assertFalse(prefs.contains("settings_position_stats"))
        assertEquals(AnimationSpeed.INSTANT, store.load().animationSpeed)
    }

    @Test
    fun savedGamesKeepTheirFlagsAndOlderSavesStillLoad() {
        val game = Game(Position.START).play(d3)
        val saved = SavedGame(game, Disc.WHITE, 21, false, GameMode.ANALYSIS, hardcore = true, fromSetup = true, analysisUsed = true)
        assertEquals(saved, GameCodec.decode(GameCodec.encode(saved)))
        val older = GameCodec.encode(saved).split(";").take(9).toMutableList().also { it[0] = "2" }.joinToString(";")
        val loaded = GameCodec.decode(older)!!
        assertEquals(GameMode.ANALYSIS, loaded.mode)
        assertFalse(loaded.hardcore || loaded.fromSetup || loaded.analysisUsed)
    }

    @Test
    fun theSettingsScreenIsInSectionsWithWorkingSliders() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("setting_think_on_your_turn").assertDoesNotExist()

        rule.onNodeWithTag("setting_animation_speed").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        rule.waitForIdle()
        assertEquals(AnimationSpeed.INSTANT, viewModel.settings.value.animationSpeed)
        rule.onNodeWithTag("setting_animation_speed_value").assertTextEquals("Instant")

        rule.onNodeWithTag("setting_hardcore").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(viewModel.settings.value.hardcore)
        rule.onNodeWithTag("setting_learning_mode").assertIsNotEnabled()

        rule.onNodeWithTag("theme_walnut").performScrollTo().performClick()
        rule.onNodeWithTag("open_about").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("about_author").assertTextContains("Filip Jander using Claude", substring = true)
    }

    @Test
    fun theEditorStartsAPlayTestWithItsControlsUnderTheBoard() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_editor").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("editor_warning").assertDoesNotExist()
        rule.onNodeWithTag("editor_start").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("game_difficulty").assertTextEquals("Analysis")
        rule.onNodeWithTag("analysis_controls").assertIsDisplayed()
        rule.onNodeWithTag("computer_opponent").performClick()
        rule.waitForIdle()
        assertTrue(session.computerPlays)
        rule.onNodeWithTag("analysis_level", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("hint_button").assertIsDisplayed()
        rule.onNodeWithTag("redo_button").assertIsDisplayed()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_move_scores").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("menu_resign").assertDoesNotExist()
    }

    @Test
    fun everyAboutLinkOpensInTheBrowser() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.ABOUT) }
        rule.waitForIdle()
        val links = listOf("about_author", "about_privacy", "about_engine", "about_book", "about_photos", "about_license", "about_warranty").flatMap { tag ->
            val text = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first()
            text.getLinkAnnotations(0, text.length).map { it.item as LinkAnnotation.Url }
        }
        assertEquals(setOf(WEBSITE, PRIVACY_URL, EDAX_URL, EDAX_OPTIMIZED_URL, EGAROUCID_URL, BOOFCV_URL, APACHE_URL, GPL_URL), links.map { it.url }.toSet())

        val website = links.first()
        rule.runOnIdle { website.linkInteractionListener!!.onClick(website) }
        val opened = Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(WEBSITE, opened.dataString)
        assertTrue(opened.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test
    fun aHardcoreGameShowsItAndLocksTheMenuSwitches() {
        allAssistsOn(hardcore = true)
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("game_difficulty").assertTextContains("Hardcore", substring = true)
        rule.onNodeWithTag("hint_button").assertIsNotEnabled()
        rule.onNodeWithTag("undo_button").assertIsNotEnabled()
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_move_scores").performScrollTo().assertIsNotEnabled()
        // Undo is in the action bar and engine details are in Settings, so the menu has neither.
        rule.onNodeWithTag("menu_undo").assertDoesNotExist()
        rule.onNodeWithTag("menu_diagnostics").assertDoesNotExist()
        rule.onNodeWithTag("menu_hardcore").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(session.hardcore)
    }
}
