package app.offlineothello.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.RankedMove
import java.io.File
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the puzzle screens to `app/build/screens/puzzles`: on a Pixel-sized phone, a roomy one, the
 * smallest one, and a small one at double font size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PuzzleRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel
    private val today = LocalDate.of(2026, 11, 12).toEpochDay()

    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("puzzle-render-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, playAs = PlayAs.BLACK))
        // One move wins and the rest lose by more and more, as a real puzzle would.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 12 else -2 - 6 * index) }
        }
        engine.nearBest = { position -> listOf(RankedMove(position.legalSquares().first(), 12)) }
        engine.review = { position, _ -> MoveReview(position.legalSquares().first(), 10, -8) }
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(4),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            today = { today },
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun render(prefix: String, name: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens/puzzles").apply { mkdirs() }
        File(directory, "$prefix-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Picks [option] from its segmented row, or from its menu when the labels did not fit. */
    private fun choose(menu: String, option: String) {
        if (rule.onAllNodesWithTag(menu).fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag(menu).performScrollTo().performClick()
            rule.onNodeWithTag(option).performClick()
        } else {
            rule.onNodeWithTag(option).performScrollTo().performClick()
        }
        rule.waitForIdle()
    }

    private fun tap(square: () -> Int) {
        rule.runOnIdle { viewModel.onPuzzleTapped(square()) }
    }

    private fun walkThrough(prefix: String, menus: Boolean = false) {
        rule.runOnIdle { viewModel.openPuzzles() }
        render(prefix, "daily")
        rule.onNodeWithTag("puzzle_mode_daily").assertIsSelected()
        rule.onNodeWithTag("puzzle_day").assertTextEquals("Nov 12, 2026")
        rule.onNodeWithTag("puzzle_prompt").assertIsDisplayed()
        val cell = rule.onNodeWithTag("puzzle_a1").getUnclippedBoundsInRoot()
        assertTrue("cells are ${cell.right - cell.left} wide", cell.right - cell.left >= 28.dp)
        // Both sides' discs, as in a game. The answer waits for a first guess, and the daily cannot be swapped.
        rule.onNodeWithTag("puzzle_score_black").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_score_white").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_reveal").assertDoesNotExist()
        // Practice's controls keep their room under the daily's, but are neither shown nor heard.
        rule.onNodeWithTag("puzzle_reload").assertDoesNotExist()
        rule.onNodeWithTag("puzzle_kind_menu").assertDoesNotExist()
        rule.onNodeWithTag("puzzle_kind_endgame").assertDoesNotExist()

        val daily = rule.runOnIdle { puzzles.puzzle!! }
        tap { daily.moves.last().square }
        render(prefix, "daily-missed")
        rule.onNodeWithTag("puzzle_prompt").assertTextContains("Try another move", substring = true)
        rule.onNodeWithTag("puzzle_reveal").performScrollTo().performClick()
        render(prefix, "daily-answer")
        // With the answer on show, a wrong move is still explained, and the next try is a tap away.
        tap { daily.moves[1].square }
        rule.onNodeWithTag("puzzle_prompt").assertTextContains("Try another move", substring = true)
        render(prefix, "daily-answer-then-missed")
        tap { daily.best.square }
        render(prefix, "daily-solved")
        // The daily keeps to the result, without the lesson underneath, and no note on the numbers is left anywhere.
        rule.onNodeWithTag("puzzle_theme").assertDoesNotExist()
        rule.onNodeWithText("Numbers are", substring = true).assertDoesNotExist()
        rule.onAllNodesWithText("Past days").assertCountEquals(1)

        rule.onNodeWithTag("puzzle_past_days").performScrollTo().performClick()
        render(prefix, "past-days")
        rule.onNodeWithTag("daily_day_0").assertTextContains("Nov 12, 2026")
        rule.onNodeWithTag("daily_day_0").assertTextContains("Today")
        rule.onNodeWithTag("daily_day_1").assertTextContains("Nov 11, 2026")
        rule.runOnIdle { assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), puzzles.pastDays!!.last().day) }
        // Back at the top closes the list, as the system back does, and stays in Puzzles.
        rule.onNodeWithTag("back_button").performClick()
        rule.waitForIdle()
        assertNull(puzzles.pastDays)
        // The week above the board reaches the last few days without the list.
        rule.onNodeWithTag("daily_week_3").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(today - 3, puzzles.day) }
        render(prefix, "past-day")
        rule.onNodeWithTag("puzzle_day").assertTextEquals("Nov 9, 2026")

        // Practice starts on a Medium endgame, and the daily's controls go, keeping their room.
        rule.onNodeWithTag("puzzle_mode_practice").performScrollTo().performClick()
        rule.waitForIdle()
        if (menus) rule.onNodeWithTag("puzzle_kind_menu").assertIsDisplayed() else rule.onNodeWithTag("puzzle_kind_menu").assertDoesNotExist()
        rule.runOnIdle { assertEquals(PuzzleLevel.MEDIUM, puzzles.level) }
        render(prefix, "endgame")
        rule.onNodeWithTag("puzzle_reload").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_past_days").assertDoesNotExist()
        rule.onNodeWithTag("daily_week_0").assertDoesNotExist()
        tap { puzzles.puzzle!!.moves.last().square }
        render(prefix, "endgame-missed")
        rule.onNodeWithTag("puzzle_play_out").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Play it out").assertExists()
        rule.onNodeWithTag("puzzle_reveal").performScrollTo().performClick()
        render(prefix, "endgame-answer")
        rule.onNodeWithTag("puzzle_next").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Numbers are", substring = true).assertDoesNotExist()
        val answered = rule.runOnIdle { puzzles }

        choose("puzzle_kind_menu", "puzzle_kind_unusual")
        tap { puzzles.puzzle!!.best.square }
        rule.onNodeWithTag("puzzle_theme").performScrollTo().assertIsDisplayed()
        render(prefix, "unusual-solved")

        // Easy carries over from one kind to the next.
        choose("puzzle_level_menu", "puzzle_level_unusual_easy")
        choose("puzzle_kind_menu", "puzzle_kind_midgame")
        rule.runOnIdle { assertEquals(PuzzleLevel.MIDGAME_EASY, puzzles.level) }
        render(prefix, "midgame")
        tap { puzzles.puzzle!!.best.square }
        render(prefix, "midgame-solved")

        // Back on the Medium endgame, the same puzzle is on show as it was left, until the reload button swaps it.
        choose("puzzle_kind_menu", "puzzle_kind_endgame")
        choose("puzzle_level_menu", "puzzle_level_medium")
        rule.runOnIdle { assertEquals(answered, puzzles) }
        rule.onNodeWithTag("puzzle_reload").performScrollTo().performClick()
        rule.runOnIdle { assertNotEquals(answered.puzzle, puzzles.puzzle) }
        render(prefix, "endgame-new")

        tap { puzzles.puzzle!!.best.square }
        rule.onNodeWithTag("puzzle_play_out").performScrollTo().performClick()
        render(prefix, "play-out")
    }

    @Test
    @Config(qualifiers = "w412dp-h800dp-xxhdpi")
    fun aPuzzleThatCannotBeFoundSaysSoAndOffersAnotherTry() {
        engine.scores = { position -> position.legalSquares().map { RankedMove(it, -4) } }
        rule.runOnIdle { viewModel.openPuzzles() }
        rule.onNodeWithTag("puzzle_failed").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_next").assertIsDisplayed()
        render("phone", "failed")
    }

    @Test
    @Config(qualifiers = "w427dp-h852dp-xxhdpi")
    fun pixel() = walkThrough("pixel")

    @Test
    @Config(qualifiers = "w412dp-h800dp-xxhdpi")
    fun roomyPhone() = walkThrough("phone")

    @Test
    @Config(qualifiers = "w360dp-h640dp-hdpi", fontScale = 2f)
    fun smallPhoneAtDoubleFontSize() = walkThrough("large-text", menus = true)

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun smallestPhone() = walkThrough("small-phone")

    @Test
    @Config(qualifiers = "w412dp-h800dp-xxhdpi")
    fun theThemeStaysHiddenUntilThePuzzleIsOver() {
        rule.runOnIdle {
            viewModel.openPuzzles()
            viewModel.setPuzzleKind(PuzzleKind.UNUSUAL)
        }
        rule.onNodeWithTag("puzzle_prompt").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_theme").assertDoesNotExist()
        rule.runOnIdle { viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square) }
        rule.onNodeWithTag("puzzle_theme").assertDoesNotExist()
        rule.runOnIdle { viewModel.revealPuzzle() }
        rule.onNodeWithTag("puzzle_theme").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM) }
        rule.onNodeWithTag("puzzle_level_medium").assertIsDisplayed()
        rule.onNodeWithTag("puzzle_kind_menu").assertDoesNotExist()
    }
}
