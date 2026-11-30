package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.Appearance
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.PuzzleLevel
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the main screens in the light theme to `app/build/screens/light`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class LightModeRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("light-render-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, appearance = Appearance.LIGHT),
        )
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

    private fun render(name: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        val directory = File("build/screens/light").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun playMoves(count: Int) {
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(count) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
    }

    @Test
    fun menusAndSettings() {
        rule.runOnIdle { viewModel.startNewGame() }
        rule.runOnIdle { viewModel.exitToMenu() }
        render("main-menu")
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        render("settings")
        rule.onNodeWithTag("appearance_light").performScrollTo()
        render("settings-appearance")
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        render("editor")
        rule.runOnIdle { viewModel.openScreen(MenuScreen.ABOUT) }
        render("about")
        assertEquals(Appearance.LIGHT, viewModel.settings.value.appearance)
    }

    @Test
    fun gameWithEveryTool() {
        rule.runOnIdle {
            viewModel.updateSettings {
                it.copy(showMoveScores = true, showEvalBar = true, showDiagnostics = true)
            }
        }
        playMoves(6)
        render("game")
        rule.onNodeWithTag("menu_button").performClick()
        render("game-menu")
    }

    @Test
    fun reviewAndPuzzle() {
        engine.review = { position, square -> MoveReview(position.legalSquares().first(), 4, if (square % 3 == 0) -6 else 4) }
        playMoves(10)
        rule.runOnIdle {
            viewModel.resign()
            viewModel.reviewFinishedGame()
        }
        rule.runOnIdle { viewModel.reviewSeek(5) }
        render("review")
        rule.runOnIdle {
            viewModel.exitReview()
            viewModel.openPuzzles()
            // The fake engine's two winning moves suit a Medium endgame, not the daily puzzle.
            viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        }
        render("puzzle")
    }
}
