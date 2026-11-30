package app.offlineothello.ui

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
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.RankedMove
import java.io.File
import kotlin.random.Random
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws analysis mode, its menu, its board turning and a puzzle play-out to `app/build/screens/analysis`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class AnalysisRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("analysis-render-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT),
        )
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(3),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun render(name: String) {
        rule.waitForIdle()
        capture(name)
    }

    private fun capture(name: String) {
        val image = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        val directory = File("build/screens/analysis").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun analyse(moves: Int) {
        rule.runOnIdle { viewModel.editorReset(); viewModel.editorStart() }
        repeat(moves) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
    }

    @Test
    fun analysisBoardAndItsMenu() {
        analyse(6)
        render("analysis")
        rule.onNodeWithTag("menu_button").performClick()
        render("analysis-menu")
        rule.onNodeWithTag("menu_close").performScrollTo().performClick()
        rule.onNodeWithTag("computer_opponent").performClick()
        render("analysis-computer")
    }

    @Test
    fun theBoardTurning() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) } }
        analyse(5)
        // Let the last disc finish turning over, then catch each turn halfway.
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        render("turn-before")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("rotate_board").performClick()
        rule.mainClock.advanceTimeBy(110)
        capture("turn-rotating")
        rule.mainClock.advanceTimeBy(500)
        capture("turn-rotated")
        rule.onNodeWithTag("mirror_board").performClick()
        rule.mainClock.advanceTimeBy(90)
        capture("turn-mirroring")
        rule.mainClock.advanceTimeBy(500)
        capture("turn-mirrored")
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun aHardcoreGameKeepsItsLegalMoveDots() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(hardcore = true) } }
        rule.runOnIdle { viewModel.startNewGame() }
        rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
        render("hardcore-dots")
    }

    @Test
    fun aPuzzlePlayedOut() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -2 * index) }
        }
        rule.runOnIdle {
            viewModel.openPuzzles()
            val puzzle = (viewModel.state.value as AppState.InPuzzles).puzzles.puzzle!!
            viewModel.onPuzzleTapped(puzzle.best.square)
            viewModel.playOutPuzzle()
        }
        render("puzzle-play-out")
        rule.onNodeWithTag("menu_button").performClick()
        render("puzzle-play-out-menu")
        rule.onNodeWithTag("menu_close").performScrollTo().performClick()
        rule.runOnIdle {
            var guard = 0
            while (session.phase != Phase.GAME_OVER && guard++ < 70) {
                viewModel.onCellTapped(session.game.position.legalSquares().first())
            }
        }
        render("puzzle-play-out-result")
    }

    @Test
    fun analysisInTheLightTheme() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(appearance = Appearance.LIGHT) } }
        analyse(7)
        render("analysis-light")
    }
}
