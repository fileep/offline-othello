package app.offlineothello.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameMode
import app.offlineothello.game.GameReview
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.Squares
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The review's score chips and named moves, and its menu of what the replay shows. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class ReplayMenuTest {

    // An activity of its own, so the test can press the system back button.
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val d3 = Squares.of(3, 2)
    private val c3 = Squares.of(2, 2)

    // Every square black except an empty a1 and a white b1, so black's a1 ends the game.
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    // Black at b1 cannot move, so it passes, and white's c1 then ends the game.
    private val blackMustPass = Position(Squares.bit(1), Squares.bit(0), Disc.BLACK)

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val inReview: AppState.InReview get() = viewModel.state.value as AppState.InReview
    private val review: GameReview get() = inReview.review

    /** A switch in the review menu, the setting it changes and where that setting is saved. */
    private class ReviewSwitch(val tag: String, val label: String, val key: String, val default: Boolean, val read: (Settings) -> Boolean)

    private val switches = listOf(
        ReviewSwitch("review_menu_scores", "Move scores", "settings_review_move_scores", false) { it.reviewMoveScores },
        ReviewSwitch("review_menu_best", "Best move", "settings_review_best_move", true) { it.reviewBestMove },
        ReviewSwitch("review_menu_legal", "Legal moves", "settings_review_legal_moves", false) { it.reviewLegalMoves },
        ReviewSwitch("review_menu_chart", "Evaluation chart", "settings_review_chart", true) { it.reviewChart },
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("replay-menu-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        engine = FakeEngine()
    }

    /** Scoring requests the game made before its review opened, as some levels' slips do. */
    private var requestsBeforeReview = 0

    /** Scoring requests since the review opened, which are the review's own. */
    private val reviewScoreRequests: Int get() = engine.scoreRequests.size - requestsBeforeReview

    private fun openFinishedReview() {
        rule.runOnIdle {
            requestsBeforeReview = engine.scoreRequests.size
            viewModel.reviewFinishedGame()
        }
        rule.waitForIdle()
    }

    private fun createViewModel(): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
    )

    /** Starts the app's screens. Called by each test once anything it keeps in the archive is there. */
    private fun launch() {
        viewModel = createViewModel()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
    }

    /** [moves] moves each against the engine, then a resignation and the review, at the first move. */
    private fun reviewGameAgainstTheEngine(moves: Int = 2) {
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(moves) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().first()) }
            rule.waitForIdle()
        }
        rule.runOnIdle { viewModel.resign() }
        openFinishedReview()
        assertEquals(2 * moves, review.plyCount)
        assertEquals(0, review.cursor)
    }

    private fun seek(cursor: Int) {
        rule.runOnIdle { viewModel.reviewSeek(cursor) }
        rule.waitForIdle()
        assertEquals(cursor, review.cursor)
    }

    private fun openMenu() {
        rule.onNodeWithTag("review_menu").assertTextEquals("Menu").performClick()
        rule.onNodeWithTag("review_menu_scrim").assertExists()
    }

    private fun closeMenu() {
        rule.onNodeWithTag("review_menu_close").performScrollTo().performClick()
        rule.onNodeWithTag("review_menu_scrim").assertDoesNotExist()
    }

    private fun toggle(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun startsWith(prefix: String) = SemanticsMatcher("text starting \"$prefix\"") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(prefix) } == true
    }

    /**
     * The chip tagged [tag] shows [discs] and, beside them in the same half of the row, [name]. The
     * tag may mark the count alone or the whole chip.
     */
    private fun assertChip(tag: String, discs: Int, name: String) {
        val count = rule.onNodeWithTag(tag).assertTextContains("$discs").fetchSemanticsNode().boundsInRoot
        val middle = rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        val beside = rule.onAllNodesWithText(name).fetchSemanticsNodes().any { node ->
            val box = node.boundsInRoot
            box.top < count.bottom && box.bottom > count.top && (box.center.x < middle) == (count.center.x < middle)
        }
        assertTrue("$tag should be named $name", beside)
    }

    private fun assertChips(blackName: String, whiteName: String) {
        assertChip("review_score_black", review.position.blackCount, blackName)
        assertChip("review_score_white", review.position.whiteCount, whiteName)
    }

    private val scoreLabel = SemanticsMatcher("a move score label") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("score_") == true
    }

    private fun shownScoreTags(): Set<String> =
        rule.onAllNodes(scoreLabel).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.toSet()

    /** The position at the cursor has every legal move scored, and the board labels each with its score and nothing else. */
    private fun assertScoresShown() {
        val stored: Map<Int, List<RankedMove>> = inReview.moveScores
        val scores = stored[review.cursor]
        assertNotNull("move ${review.cursor} should be scored", scores)
        assertEquals(review.position.legalSquares().toSet(), scores!!.map { it.square }.toSet())
        assertEquals(scores.map { "score_${Squares.name(it.square)}" }.toSet(), shownScoreTags())
        for (move in scores) {
            val label = signedScore(move.score)
            rule.onNodeWithTag("score_${Squares.name(move.square)}").assert(hasText(label) or hasAnyDescendant(hasText(label)))
        }
    }

    // Color clarity

    @Test
    fun theChipsCountEachColorsDiscsAtTheCursorAndNameYouAndTheEngine() {
        launch()
        reviewGameAgainstTheEngine()
        assertChip("review_score_black", 2, "You")
        assertChip("review_score_white", 2, "Engine")

        seek(1)
        // Black's d3 turned d4: four black discs and one white.
        assertChip("review_score_black", 4, "You")
        assertChip("review_score_white", 1, "Engine")

        seek(review.plyCount)
        assertChips("You", "Engine")
    }

    @Test
    fun theHeadlineNamesTheSideWithItsColor() {
        launch()
        reviewGameAgainstTheEngine()
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 1: You (Black) played D3")
        seek(1)
        val reply = Squares.name(review.currentPly!!.square).uppercase()
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 2: Engine (White) played $reply")

        // The fake engine calls every move the best, so both sides were perfect. The chips give the
        // colors, so the summaries keep to short names and fit on one line.
        rule.onNodeWithTag("review_summary").assert(startsWith("You: 100% accuracy · "))
        rule.onNodeWithTag("review_summary").assert(!hasText("inaccurac", substring = true, ignoreCase = true))
        rule.onNode(startsWith("Engine: 100% accuracy · ")).assertExists()
    }

    @Test
    fun aPassIsNamedWithItsColorToo() {
        launch()
        rule.runOnIdle { viewModel.startFromPosition(blackMustPass, Disc.BLACK) }
        rule.waitForIdle()
        assertEquals(Phase.GAME_OVER, session.phase)
        openFinishedReview()

        rule.onNodeWithTag("review_headline").assertTextEquals("Move 1: You (Black) had to pass")
        assertChip("review_score_black", 1, "You")
        assertChip("review_score_white", 1, "Engine")
        seek(1)
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 2: Engine (White) played C1")
        seek(2)
        assertChip("review_score_black", 0, "You")
        assertChip("review_score_white", 3, "Engine")
    }

    @Test
    fun playingWhiteNamesYouOnWhite() {
        launch()
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(playAs = PlayAs.WHITE) }
            viewModel.startNewGame()
        }
        rule.waitForIdle()
        assertEquals(Disc.WHITE, session.human)
        assertEquals(1, session.game.history.size)
        rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().first()) }
        rule.waitForIdle()
        rule.runOnIdle { viewModel.resign() }
        openFinishedReview()

        assertChips(blackName = "Engine", whiteName = "You")
        val opening = Squares.name(review.currentPly!!.square).uppercase()
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 1: Engine (Black) played $opening")
        seek(1)
        val answer = Squares.name(review.currentPly!!.square).uppercase()
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 2: You (White) played $answer")
        rule.onNode(startsWith("You: ")).assertExists()
        rule.onNode(startsWith("Engine: ")).assertExists()
    }

    @Test
    fun aTwoPlayerGameIsToldInColorsAlone() {
        val third = Position.START.play(d3).play(c3).legalSquares().first()
        val game = Game.replay(Position.START, listOf(d3, c3, third))
        SavedGameStore(prefs).archive(ArchivedGame(1_000L, false, SavedGame(game, Disc.BLACK, 5, true, GameMode.TWO_PLAYER)))
        launch()
        rule.runOnIdle { viewModel.reviewArchived(0) }
        rule.waitForIdle()
        assertEquals(GameMode.TWO_PLAYER, review.mode)

        assertChips("Black", "White")
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 1: Black played D3")
        seek(1)
        rule.onNodeWithTag("review_headline").assertTextEquals("Move 2: White played C3")
        assertChips("Black", "White")
        rule.onNodeWithTag("review_summary").assert(startsWith("Black: 100% accuracy · "))
        rule.onNode(startsWith("White: 100% accuracy · ")).assertExists()
        rule.onAllNodesWithText("You").assertCountEquals(0)
        rule.onAllNodesWithText("Engine").assertCountEquals(0)
        rule.onAllNodes(startsWith("You (")).assertCountEquals(0)
    }

    // The menu

    @Test
    fun theMenuButtonReplacesCopyMovesAndOpensTheReviewMenu() {
        launch()
        reviewGameAgainstTheEngine()
        rule.onNodeWithTag("copy_moves").assertDoesNotExist()
        rule.onNodeWithTag("review_menu_scrim").assertDoesNotExist()

        openMenu()
        rule.onNodeWithText("Review menu").assertExists()
        rule.onNodeWithTag("copy_moves").performScrollTo().assertTextEquals("Copy moves").assert(hasClickAction())
        rule.onNodeWithTag("review_menu_exit").performScrollTo().assertTextEquals("Return to main menu").assert(hasClickAction())
        // Copy moves, then Return to main menu, then the switches.
        val tops = listOf("copy_moves", "review_menu_exit", "review_menu_scores")
            .map { rule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        assertEquals(tops.distinct(), tops)
        for (switch in switches) {
            val row = rule.onNodeWithTag(switch.tag).performScrollTo()
            row.assert(hasText(switch.label))
            row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            if (switch.default) row.assertIsOn() else row.assertIsOff()
            assertEquals(switch.label, switch.default, switch.read(Settings()))
        }
        rule.onNodeWithTag("review_menu_close").performScrollTo().assertTextEquals("Close")

        val othello = hasText("Othello", substring = true, ignoreCase = true) or
            hasContentDescription("Othello", substring = true, ignoreCase = true)
        rule.onAllNodes(othello).assertCountEquals(0)
    }

    @Test
    fun copyMovesCopiesTheTranscriptAndSaysSo() {
        launch()
        reviewGameAgainstTheEngine()
        openMenu()
        rule.onNodeWithTag("copy_moves").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy_moves").assertTextEquals("Copied")

        val clip = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip
        assertNotNull(clip)
        assertEquals(review.transcript, clip!!.getItemAt(0).text.toString())
        assertFalse(clip.description.label.toString().contains("Othello", ignoreCase = true))
        // Copying leaves the menu open on the review.
        rule.onNodeWithTag("review_menu_scrim").assertExists()
    }

    @Test
    fun returnToMainMenuLeavesTheReview() {
        launch()
        reviewGameAgainstTheEngine()
        val releases = engine.releaseCalls
        openMenu()
        rule.onNodeWithTag("review_menu_exit").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
        assertTrue(engine.releaseCalls > releases)
        rule.onNodeWithTag("review_menu_scrim").assertDoesNotExist()
    }

    @Test
    fun aPastGamesReviewGoesBackToPastGamesAndItsMenuToTheMainMenu() {
        val game = Game.replay(Position.START, listOf(d3, Position.START.play(d3).legalSquares().first()))
        SavedGameStore(prefs).archive(ArchivedGame(1_000L, false, SavedGame(game, Disc.BLACK, 5, true, GameMode.VS_ENGINE)))
        launch()
        rule.runOnIdle { viewModel.openScreen(MenuScreen.PAST_GAMES) }
        rule.onNodeWithTag("past_game_0").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.state.value is AppState.InReview)

        // Back, on screen or the system's, returns to the list the game was picked from.
        rule.onNodeWithTag("back_button").performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(MenuScreen.PAST_GAMES), viewModel.state.value)
        rule.onNodeWithTag("past_game_0").performClick()
        rule.waitForIdle()
        pressBack()
        assertEquals(AppState.OutOfGame(MenuScreen.PAST_GAMES), viewModel.state.value)

        // The menu's Return to main menu says where it goes, and goes there.
        rule.onNodeWithTag("past_game_0").performClick()
        rule.waitForIdle()
        openMenu()
        rule.onNodeWithTag("review_menu_exit").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)

        // A game reviewed straight from its result still goes back to the main menu.
        reviewGameAgainstTheEngine()
        rule.onNodeWithTag("back_button").performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun closeATapOutsideOrBackShutTheMenuButStayInTheReview() {
        launch()
        reviewGameAgainstTheEngine()

        openMenu()
        closeMenu()
        assertTrue(viewModel.state.value is AppState.InReview)

        openMenu()
        // A tap on the card itself keeps it open; one on the dimmed board above closes it.
        rule.onNodeWithText("Review menu").performClick()
        rule.onNodeWithTag("review_menu_scrim").assertExists()
        rule.onNodeWithTag("review_menu_scrim").performTouchInput { click(Offset(centerX, height * 0.05f)) }
        rule.onNodeWithTag("review_menu_scrim").assertDoesNotExist()
        assertTrue(viewModel.state.value is AppState.InReview)

        openMenu()
        pressBack()
        rule.onNodeWithTag("review_menu_scrim").assertDoesNotExist()
        assertTrue(viewModel.state.value is AppState.InReview)
        rule.onNodeWithTag("review_menu").assertExists()

        // With the menu shut, back leaves the review as before.
        pressBack()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun eachSwitchChangesItsSettingAndSavesIt() {
        launch()
        reviewGameAgainstTheEngine()
        openMenu()
        for (switch in switches) {
            toggle(switch.tag)
            val on = !switch.default
            assertEquals(switch.label, on, switch.read(viewModel.settings.value))
            assertEquals(switch.label, on, prefs.getBoolean(switch.key, switch.default))
            assertEquals(switch.label, on, switch.read(SettingsStore(prefs).load()))
            val row = rule.onNodeWithTag(switch.tag).performScrollTo()
            if (on) row.assertIsOn() else row.assertIsOff()
        }
        // Changing them never leaves the menu or the review.
        rule.onNodeWithTag("review_menu_scrim").assertExists()
        assertTrue(viewModel.state.value is AppState.InReview)

        val restarted = createViewModel().settings.value
        for (switch in switches) assertEquals(switch.label, !switch.default, switch.read(restarted))

        for (switch in switches) {
            toggle(switch.tag)
            assertEquals(switch.label, switch.default, prefs.getBoolean(switch.key, !switch.default))
        }
    }

    @Test
    fun theEvaluationChartGoesWithItsSwitch() {
        launch()
        reviewGameAgainstTheEngine()
        rule.onNodeWithTag("evaluation_chart").assertExists()
        openMenu()
        toggle("review_menu_chart")
        closeMenu()
        rule.onNodeWithTag("evaluation_chart").assertDoesNotExist()

        openMenu()
        toggle("review_menu_chart")
        closeMenu()
        rule.onNodeWithTag("evaluation_chart").assertExists()
    }

    @Test
    fun theReviewFollowsTheCoordinatesSettingAndHasNoSwitchOfItsOwn() {
        launch()
        reviewGameAgainstTheEngine()
        assertTrue(rule.onAllNodesWithText("H").fetchSemanticsNodes().isNotEmpty())
        openMenu()
        rule.onNodeWithTag("review_menu_coordinates").assertDoesNotExist()
        closeMenu()
        rule.runOnIdle { viewModel.updateSettings { it.copy(showCoordinates = false) } }
        rule.onAllNodesWithText("H").assertCountEquals(0)
    }

    // Move scores

    @Test
    fun withMoveScoresOffNothingIsScored() {
        launch()
        reviewGameAgainstTheEngine()
        seek(1)
        seek(2)
        assertEquals(0, reviewScoreRequests)
        assertTrue(inReview.moveScores.isEmpty())
        assertTrue(shownScoreTags().isEmpty())
    }

    @Test
    fun eachCursorIsScoredOnceAndShownOnTheBoard() {
        launch()
        rule.runOnIdle { viewModel.updateSettings { it.copy(reviewMoveScores = true) } }
        reviewGameAgainstTheEngine()
        assertEquals(1, reviewScoreRequests)
        assertScoresShown()

        seek(1)
        assertEquals(2, reviewScoreRequests)
        assertScoresShown()

        seek(0)
        assertEquals(2, reviewScoreRequests)
        assertScoresShown()

        seek(2)
        assertEquals(3, reviewScoreRequests)
        assertScoresShown()
        seek(1)
        assertEquals(3, reviewScoreRequests)
        assertEquals(setOf(0, 1, 2), inReview.moveScores.keys)
    }

    @Test
    fun aGameOverPositionIsNotScored() {
        launch()
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(reviewMoveScores = true) }
            viewModel.startFromPosition(nearlyOver, Disc.BLACK)
            viewModel.onCellTapped(0)
        }
        rule.waitForIdle()
        assertEquals(Phase.GAME_OVER, session.phase)
        openFinishedReview()
        assertEquals(1, reviewScoreRequests)
        assertScoresShown()

        seek(1)
        assertTrue(review.position.isGameOver)
        assertEquals(1, reviewScoreRequests)
        assertEquals(setOf(0), inReview.moveScores.keys)
        assertTrue(shownScoreTags().isEmpty())
    }

    @Test
    fun turningMoveScoresOnInTheMenuScoresTheCursorAtOnce() {
        launch()
        reviewGameAgainstTheEngine()
        seek(2)
        assertEquals(0, reviewScoreRequests)

        openMenu()
        toggle("review_menu_scores")
        assertEquals(1, reviewScoreRequests)
        assertEquals(setOf(2), inReview.moveScores.keys)
        closeMenu()
        assertScoresShown()

        openMenu()
        toggle("review_menu_scores")
        closeMenu()
        assertTrue(shownScoreTags().isEmpty())
        assertEquals(1, reviewScoreRequests)
    }

    @Test
    fun seekingWhileAPositionIsBeingScoredScoresWhereTheReviewLands() {
        launch()
        rule.runOnIdle { viewModel.updateSettings { it.copy(reviewMoveScores = true) } }
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(2) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().first()) }
            rule.waitForIdle()
        }
        rule.runOnIdle { viewModel.resign() }
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        openFinishedReview()
        assertEquals(1, reviewScoreRequests)
        seek(1)
        seek(2)
        assertTrue(inReview.moveScores.isEmpty())

        rule.runOnIdle { gate.complete(Unit) }
        rule.waitForIdle()
        assertScoresShown()
    }

    @Test
    fun comingBackFromExploringShowsTheScoresAgain() {
        launch()
        rule.runOnIdle { viewModel.updateSettings { it.copy(reviewMoveScores = true) } }
        reviewGameAgainstTheEngine()
        seek(1)
        assertScoresShown()

        rule.runOnIdle { viewModel.exploreFromReview() }
        rule.waitForIdle()
        assertTrue(viewModel.state.value is AppState.InGame)
        rule.runOnIdle { viewModel.exitToMenu() }
        rule.waitForIdle()
        assertEquals(1, review.cursor)
        assertScoresShown()
    }

    // Render

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rendersTheMenuAndTheMoveScores() {
        var index = 0
        val pattern = listOf(4 to 4, 2 to 0, 6 to -4, -2 to -2, -6 to -9, 3 to 3, 10 to 6, 8 to 8)
        engine.review = { position, square ->
            val (best, played) = pattern[index++ % pattern.size]
            MoveReview(position.legalSquares().first { it != square || position.legalSquares().size == 1 }, best, played)
        }
        engine.scores = { position ->
            position.legalSquares().mapIndexed { rank, square -> RankedMove(square, 6 - 5 * rank) }
        }
        launch()
        reviewGameAgainstTheEngine(moves = 5)
        seek(4)
        openMenu()
        toggle("review_menu_scores")
        save("review-menu")
        closeMenu()
        assertScoresShown()
        save("review-move-scores")
    }

    @Test
    fun backOnTheRestartOrResignQuestionClosesOnlyTheQuestion() {
        launch()
        // Restart only asks once a move has been played.
        rule.runOnIdle {
            viewModel.startNewGame()
            viewModel.onCellTapped(session.game.position.legalSquares().first())
        }
        rule.waitForIdle()
        rule.onNodeWithTag("menu_button").performClick()
        for ((button, title) in listOf("menu_restart" to "Restart this game?", "menu_resign" to "Resign this game?")) {
            rule.onNodeWithTag(button).performScrollTo().performClick()
            rule.onNodeWithText(title).assertExists()
            pressBack()
            rule.onNodeWithText(title).assertDoesNotExist()
            assertTrue(session.menuOpen)
            assertNull(session.result)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theMoveListShowsAllMovesOrOnlyThePlayersOrTheEngines() {
        launch()
        reviewGameAgainstTheEngine(moves = 2)
        fun showing(vararg plies: Int) {
            for (ply in 0 until review.plyCount) {
                if (ply in plies) rule.onNodeWithTag("move_$ply").assertExists() else rule.onNodeWithTag("move_$ply").assertDoesNotExist()
            }
        }
        fun pick(option: String, label: String) {
            rule.onNodeWithTag("move_filter").performClick()
            rule.onNodeWithTag("move_filter_$option").assertTextContains(label).performClick()
            rule.waitForIdle()
        }
        // The player has Black, so the even plies are the player's and the odd ones the engine's.
        rule.onNodeWithTag("move_filter").assertTextContains("All", substring = true)
        showing(0, 1, 2, 3)
        pick("black", "Your moves")
        rule.onNodeWithTag("move_filter").assertTextContains("Yours", substring = true)
        showing(0, 2)
        save("review-your-moves")
        pick("white", "Engine moves")
        showing(1, 3)
        pick("all", "All moves")
        showing(0, 1, 2, 3)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens/replay").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
