package app.offlineothello.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.Appearance
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import kotlin.random.Random
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the start screen, Settings, Statistics, Game Analysis and About to
 * `app/build/screens/menus`, at the size of a Pixel 10 Pro's screen less its system bars.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w427dp-h852dp-xxhdpi", sdk = [35])
class MenuRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var viewModel: AppViewModel

    // Every square black except an empty a1 and a white b1, so Black's a1 wins 64-0.
    private val wipeoutAhead = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("menu-render-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 12),
        )
        viewModel = AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            lifetimeStore = LifetimeStatsStore(prefs),
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun render(name: String, node: SemanticsNodeInteraction = rule.onRoot()) {
        rule.waitForIdle()
        val image = node.captureToImage().asAndroidBitmap()
        val directory = File("build/screens/menus").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun startScreen() {
        render("main-menu")
        rule.runOnIdle { viewModel.updateSettings { it.copy(twoPlayer = true) } }
        render("main-menu-two-players")
        rule.runOnIdle { viewModel.updateSettings { it.copy(twoPlayer = false, appearance = Appearance.LIGHT) } }
        render("main-menu-light")
    }

    @Test
    fun startScreenWithAGameToContinue() {
        rule.runOnIdle {
            viewModel.startNewGame()
            viewModel.onCellTapped(Position.START.legalSquares().first())
            viewModel.exitToMenu()
        }
        rule.onNodeWithTag("new_game").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("continue_game").assertIsDisplayed()
        render("main-menu-continue")
    }

    @Test
    fun settingsAndThemeSwatches() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        render("settings")
        rule.onNodeWithTag("setting_diagnostics").performScrollTo()
        rule.onNodeWithTag("setting_animation_speed").performScrollTo()
        render("settings-appearance")
        rule.onNodeWithTag("open_about").performScrollTo()
        render("settings-help")
        rule.runOnIdle {
            viewModel.unlockFruit()
            viewModel.updateSettings { it.copy(neonUnlocked = true) }
        }
        for (theme in BoardTheme.entries) {
            render("swatch-${theme.name.lowercase()}", rule.onNodeWithTag("theme_${theme.name.lowercase()}").performScrollTo())
        }
        rule.runOnIdle { viewModel.updateSettings { it.copy(appearance = Appearance.LIGHT) } }
        rule.onNodeWithTag("theme_deep_tide").performScrollTo()
        render("settings-appearance-light")
    }

    @Test
    fun statistics() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.STATISTICS) }
        render("statistics-empty")
        rule.runOnIdle {
            viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
            viewModel.onCellTapped(0)
            viewModel.exitToMenu()
            viewModel.updateSettings { it.copy(hardcore = true) }
            viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
            viewModel.onCellTapped(0)
            viewModel.exitToMenu()
            viewModel.startNewGame()
            viewModel.resign()
            viewModel.exitToMenu()
            viewModel.openScreen(MenuScreen.STATISTICS)
        }
        render("statistics")
        rule.onNodeWithTag("stats_reset").performScrollTo()
        render("statistics-bottom")
    }

    @Test
    fun setUpPosition() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        render("editor")
        // White to move with no move: the warning above Start.
        rule.runOnIdle {
            viewModel.editorLoad(Position(wipeoutAhead.black, wipeoutAhead.white, Disc.WHITE))
        }
        render("editor-warning")
    }

    @Test
    fun about() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.ABOUT) }
        render("about")
    }
}
