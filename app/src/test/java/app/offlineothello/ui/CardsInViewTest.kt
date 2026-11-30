package app.offlineothello.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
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
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The cards under the board and the review's controls show their buttons without a scroll the
 * player would have to find, on small phones and at the largest text size, and the board stays
 * where it was when a card comes. Shown means whole and on the screen as it is, as a player sees
 * it, never scrolled to first. With the largest text only a card's first line need show with its
 * buttons, the rest scrolling inside the card. Each screen is saved to `app/build/screens/cards`,
 * and every case is checked before the test fails, so one run lists all that is hidden.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CardsInViewTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel
    private val problems = mutableListOf<String>()

    /** Whether all of a card's text and the review's move details should show too, as on any but the largest text. */
    private var allText = true
    private val nowMs = System.currentTimeMillis()

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    // A close finish: Black's only move is a1, which flips b1 and ends the game.
    private val lastMove = 0x3C7E1E0FC3E17802L.let { white -> Position((white or Squares.bit(0)).inv(), white, Disc.BLACK) }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun smallestPhone() = checkCards("small-phone")

    @Test
    @Config(qualifiers = "w360dp-h640dp-hdpi")
    fun smallPhone() = checkCards("phone-360")

    @Test
    @Config(qualifiers = "w412dp-h800dp-xxhdpi")
    fun phone() = checkCards("phone-412")

    @Test
    @Config(qualifiers = "w360dp-h640dp-hdpi", fontScale = 2f)
    fun largestTextSetting() {
        allText = false
        checkCards("large-text")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletLandscape() = checkCards("tablet-landscape")

    private fun checkCards(device: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("cards-in-view-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, sound = false),
        )
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            // The clock stands still, so a timed game waits for the test.
            now = { nowMs },
            thinkAhead = false,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()

        mistakeCard(device, "mistake")
        // Everything that takes room around the board at once.
        engine.status = searchStatus()
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(showDiagnostics = true, showEvalBar = true) }
            viewModel.setTimedGame(true)
        }
        mistakeCard(device, "mistake-everything-on")
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(showDiagnostics = false, showEvalBar = false) }
            viewModel.setTimedGame(false)
        }

        val playA1 = { rule.onNodeWithTag("cell_a1").performClick(); Unit }
        // The first win against the engine also says a board theme is unlocked.
        rule.runOnIdle { viewModel.startFromPosition(lastMove, Disc.BLACK) }
        resultCard(device, "result", playA1, "play_again_button", "review_game_button", "result_menu_button")
        rule.runOnIdle { viewModel.dismissThemeNotice() }

        rule.runOnIdle { viewModel.startPlayTest(lastMove) }
        resultCard(device, "analysis-result", playA1, "save_analysis_game", "play_again_button", "result_menu_button")

        // An analysis board whose computer, with engine details on, plays the last move: the most it keeps under the board.
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(showDiagnostics = true) }
            viewModel.startPlayTest(lastMove)
        }
        resultCard(
            device, "analysis-result-details", { rule.runOnIdle { viewModel.setComputerPlays(true) } },
            "save_analysis_game", "play_again_button", "result_menu_button",
        )
        rule.runOnIdle { viewModel.updateSettings { it.copy(showDiagnostics = false) } }

        review(device)

        assertTrue(problems.joinToString("\n", prefix = "$device:\n"), problems.isEmpty())
    }

    /** Learning mode's card for a mistake, then with Show better on the board. */
    private fun mistakeCard(device: String, name: String) {
        val better = Squares.of(2, 3)
        engine.review = { _, _ -> MoveReview(better, 4, -5) }
        // With the evaluation bar on, the move is checked against the scores instead.
        engine.scores = { position -> position.legalSquares().map { RankedMove(it, if (it == better) 4 else -5) } }
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(learningMode = true) }
            // After D3 and C3, where B3 loses discs and C4 is better.
            viewModel.startFromPosition(Position.START.play(19).play(18), Disc.BLACK)
        }
        rule.waitForIdle()
        val board = board()
        rule.onNodeWithTag("cell_b3").performClick()
        save(device, name)
        expectInView("$name card", "blunder_quality", "show_better_move", "take_back_blunder", "keep_blunder")
        if (allText) expectInView("$name card", "blunder_text")
        expectBoard("$name card", board)

        rule.runOnIdle { viewModel.showBetterMove() }
        save(device, "$name-better")
        expectInView("$name card with Show better", "hide_better_move", "take_back_blunder", "keep_blunder")
        // Where the card has to scroll, it scrolls to the better move.
        if (allText) expectInView("$name card with Show better", "better_move_text")
        expectBoard("$name card with Show better", board)
        // The better move is on the board, so nothing may cover it.
        val card = rule.onNodeWithTag("blunder_card").getUnclippedBoundsInRoot()
        if (card.top < board.bottom - 0.5.dp) problems += "$name card with Show better covers the board: card top ${card.top}, board bottom ${board.bottom}"

        rule.runOnIdle { viewModel.keepBlunderedMove() }
        rule.runOnIdle { viewModel.updateSettings { it.copy(learningMode = false) } }
    }

    /** The card at the end of a game, which [finish] ends. */
    private fun resultCard(device: String, name: String, finish: () -> Unit, vararg buttons: String) {
        rule.waitForIdle()
        val board = board()
        finish()
        save(device, name)
        expectInView("$name card", "result_title", *buttons)
        expectBoard("$name card", board)
    }

    /** A whole game, reviewed at its first mistake. */
    private fun review(device: String) {
        var index = 0
        val pattern = listOf(4 to 4, 2 to 0, 6 to -4, -2 to -2, -6 to -9, 3 to 3, 10 to 6, 8 to 8)
        engine.review = { position, square ->
            val (best, played) = pattern[index++ % pattern.size]
            MoveReview(position.legalSquares().first { it != square || position.legalSquares().size == 1 }, best, played)
        }
        rule.runOnIdle { viewModel.startNewGame() }
        var guard = 0
        while (session.phase != Phase.GAME_OVER && guard++ < 70) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
        rule.runOnIdle { viewModel.reviewFinishedGame() }
        rule.runOnIdle { viewModel.reviewSeek((viewModel.state.value as AppState.InReview).review.nextError() ?: 0) }
        save(device, "review")
        expectInView(
            "review",
            "review_headline", "review_previous_error", "review_next_error", "review_explore",
            "review_first", "review_back", "review_play", "review_forward", "review_last", "review_speed",
        )
        if (allText) expectInView("review", "review_verdict", "review_summary", "review_summary_other")
        rule.runOnIdle { viewModel.exitReview() }
    }

    private fun board(): DpRect = rule.onNodeWithTag("board_square", useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun expectBoard(what: String, board: DpRect) {
        val now = board()
        if (now != board) problems += "$what moves the board from $board to $now"
    }

    private fun expectInView(what: String, vararg tags: String) {
        for (tag in tags) expectInView(what, rule.onNodeWithTag(tag), tag)
    }

    /** Shown whole on the screen as it is, so neither cut off nor needing a scroll to reach. */
    private fun expectInView(what: String, node: SemanticsNodeInteraction, name: String) {
        val whole = try {
            node.assertIsDisplayed()
            node.getUnclippedBoundsInRoot()
        } catch (e: AssertionError) {
            problems += "$what: $name is not displayed"
            return
        }
        val shown = node.getBoundsInRoot()
        val hidden = (whole.bottom - whole.top) - (shown.bottom - shown.top) + (whole.right - whole.left) - (shown.right - shown.left)
        // Up to a pixel can go to rounding.
        if (hidden > 1.dp) problems += "$what: only part of $name shows, $shown of $whole"
    }

    private fun save(device: String, screen: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens/cards").apply { mkdirs() }
        File(directory, "$device-$screen.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun searchStatus() = SearchStatus(
        running = false,
        depth = 16,
        confidence = 87,
        score = 6,
        move = Squares.of(2, 3),
        nodes = 2_431_000L,
        timeMs = 1_240L,
        empties = 44,
        threads = 2,
        hashBits = 22,
        targetDepth = 18,
        targetConfidence = 87,
        line = listOf(Squares.of(2, 3), Squares.of(4, 2), Squares.of(5, 5), Squares.of(2, 5), Squares.of(6, 3)),
    )
}
