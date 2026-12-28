package app.offlineothello.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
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
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.game.SuperMovePositions
import java.io.File
import java.time.Duration
import kotlin.random.Random
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the clock, the Super Move celebration and a mistake's scores to `app/build/screens`, like [ScreenRenderTest]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class TimedAndSuperMoveRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel
    private var nowMs = System.currentTimeMillis()

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("timed-render-test", Context.MODE_PRIVATE)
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
            now = { nowMs },
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun render(name: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        image.setHasAlpha(false)
        val directory = File("build/screens").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun elapse(ms: Long) {
        nowMs += ms
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun playMoves(count: Int) {
        repeat(count) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
    }

    @Test
    fun timedGame() {
        rule.runOnIdle {
            viewModel.setTimedGame(true)
            viewModel.startNewGame()
        }
        playMoves(6)
        elapse(47_000)
        render("timed-game")
        elapse(229_000)
        render("timed-low")
        elapse(30_000)
        render("timed-out")
    }

    @Test
    fun timedTwoPlayerGame() {
        rule.runOnIdle {
            viewModel.setTimedSeconds(600)
            viewModel.setTimedGame(true)
            viewModel.startTwoPlayerGame()
        }
        elapse(83_000)
        playMoves(1)
        elapse(12_000)
        render("timed-two-player")
    }

    @Test
    fun timedGameMenuAndSettings() {
        rule.runOnIdle { viewModel.startNewGame() }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_timed").performScrollTo().performClick()
        rule.onNodeWithTag("menu_timed_minutes").performScrollTo()
        render("game-menu-timed")
        rule.onNodeWithTag("menu_close").performScrollTo().performClick()
        rule.runOnIdle { viewModel.exitToMenu() }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        rule.onNodeWithTag("setting_timed_minutes").performScrollTo()
        render("settings-timed")
    }

    @Test
    fun superMove() {
        rule.runOnIdle {
            viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) }
            viewModel.startFromPosition(SuperMovePositions.nineteenFlipsAndMore, Disc.BLACK)
        }
        render("super-move-before")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("cell_d4").performClick()
        var shown = 0L
        for (atMs in listOf(90L, 270L, 560L, 1_250L)) {
            rule.mainClock.advanceTimeBy(atMs - shown)
            shown = atMs
            render("super-move-$atMs")
        }
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun superMoveAtInstantSpeed() {
        rule.runOnIdle { viewModel.startPlayTest(SuperMovePositions.nineteenFlipsAndMore) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("cell_d4").performClick()
        rule.mainClock.advanceTimeBy(300)
        render("super-move-instant")
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun mistakeScores() {
        engine.review = { _, _ -> MoveReview(Squares.of(2, 3), 4, -5) }
        rule.runOnIdle { viewModel.updateSettings { it.copy(learningMode = true) } }
        rule.runOnIdle { viewModel.startFromPosition(Position.START.play(19).play(18), Disc.BLACK) }
        rule.onNodeWithTag("cell_b3").performClick()
        render("mistake-scores")
        rule.onNodeWithTag("undo_blunder").performClick()
        render("mistake-undone")
    }
}
