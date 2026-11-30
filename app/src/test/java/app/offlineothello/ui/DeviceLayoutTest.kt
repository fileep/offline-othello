package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.PuzzleLevel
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

/** Walks the main screens on other device shapes, saving each to `app/build/screens/devices`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DeviceLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    private fun checkScreens(device: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("device-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        val viewModel = AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }

        rule.runOnIdle { viewModel.openTutorial() }
        save(device, "tutorial")
        rule.onNodeWithTag("tutorial_skip").assertIsDisplayed()
        rule.onNodeWithTag("tutorial_next").performScrollTo().assertIsDisplayed()
        assertBoardIsPlayable("tutorial_a1")
        rule.runOnIdle {
            viewModel.finishTutorial()
            viewModel.openScreen(MenuScreen.MAIN)
        }

        save(device, "main-menu")
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("cell_d3").performClick()
        save(device, "board")
        rule.onNodeWithTag("status_text").assertIsDisplayed()
        rule.onNodeWithTag("undo_button").assertIsDisplayed()

        rule.onNodeWithTag("menu_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("menu_exit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("menu_close").performScrollTo().assertIsDisplayed()
        save(device, "game-menu")
        rule.onNodeWithTag("menu_close").performClick()
        rule.waitForIdle()

        rule.runOnIdle {
            viewModel.updateSettings { it.copy(showMoveScores = true, showDiagnostics = true) }
        }
        save(device, "training")
        rule.onNodeWithTag("engine_diagnostics").assertIsDisplayed()
        rule.onNodeWithTag("status_text").assertIsDisplayed()
        rule.onNodeWithTag("undo_button").assertIsDisplayed()
        assertBoardIsPlayable("cell_a1")

        // The game left in progress puts Continue right under New game on the start screen.
        rule.runOnIdle { viewModel.exitToMenu() }
        save(device, "main-menu-continue")
        rule.onNodeWithTag("new_game").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("continue_game").performScrollTo().assertIsDisplayed()

        rule.runOnIdle {
            viewModel.openPuzzles()
            // The fake engine's two winning moves suit a Medium endgame, not the daily puzzle.
            viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        }
        save(device, "puzzle")
        rule.onNodeWithTag("puzzle_prompt").assertIsDisplayed()
        assertBoardIsPlayable("puzzle_a1")
        rule.runOnIdle { viewModel.exitPuzzles() }

        // Black's only move, a1, flips b1 and fills the board.
        val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)
        rule.runOnIdle {
            viewModel.startFromPosition(nearlyOver, Disc.BLACK)
            viewModel.onCellTapped(0)
            viewModel.reviewFinishedGame()
        }
        save(device, "review")
        // Stepping through the game, its mistakes and exploring from them stay in view without a scroll,
        // on every shape and text size.
        rule.onNodeWithTag("review_back").assertIsDisplayed()
        rule.onNodeWithTag("review_play").assertIsDisplayed()
        rule.onNodeWithTag("review_forward").assertIsDisplayed()
        rule.onNodeWithTag("review_next_error").assertIsDisplayed()
        rule.onNodeWithTag("review_explore").assertIsDisplayed()
        rule.onNodeWithTag("evaluation_chart").performScrollTo().assertIsDisplayed()
    }

    /** A cell under about 24dp cannot reliably be tapped, whatever else fits on the screen. */
    private fun assertBoardIsPlayable(cell: String) {
        val bounds = rule.onNodeWithTag(cell).getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue("$cell is $width wide", width >= 24.dp)
    }

    private fun save(device: String, screen: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens/devices").apply { mkdirs() }
        File(directory, "$device-$screen.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun smallestPhone() = checkScreens("small-phone")

    @Test
    @Config(qualifiers = "w360dp-h640dp-hdpi", fontScale = 2f)
    fun largestTextSetting() = checkScreens("large-text")

    @Test
    @Config(qualifiers = "w673dp-h841dp-xxhdpi")
    fun unfoldedFoldable() = checkScreens("foldable")

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun tabletPortrait() = checkScreens("tablet")

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletLandscape() = checkScreens("tablet-landscape")
}
