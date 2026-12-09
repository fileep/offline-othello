package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatLine
import app.offlineothello.data.StatsStore
import app.offlineothello.game.Disc
import app.offlineothello.game.GameClock
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import java.time.Duration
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class TimedGameTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private var nowMs = 5_000_000L

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val clock: GameClock get() = session.clock!!

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("timed-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 20),
        )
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
        now = { nowMs },
        lifetimeStore = LifetimeStatsStore(prefs),
    )

    /** Lets [ms] pass, on the app's clock and on the main thread's. */
    private fun elapse(ms: Long) {
        nowMs += ms
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun startTimed(minutes: Int = 5) {
        viewModel.setTimedSeconds(minutes * 60)
        viewModel.setTimedGame(true)
        viewModel.startNewGame()
        idle()
    }

    @Test
    fun theSettingAndTheLastMinutesAreRemembered() {
        assertEquals(5 * 60, Settings().timedSeconds)
        assertFalse(Settings().timedGame)
        viewModel.setTimedSeconds(10 * 60)
        viewModel.setTimedGame(true)
        assertTrue(SettingsStore(prefs).load().timedGame)
        assertEquals(10 * 60, SettingsStore(prefs).load().timedSeconds)

        // Off, the minutes stay, so turning it on again after a restart picks 10 up again.
        viewModel.setTimedGame(false)
        viewModel = createViewModel()
        assertEquals(10 * 60, viewModel.settings.value.timedSeconds)
        viewModel.setTimedGame(true)
        viewModel.startNewGame()
        assertEquals(600_000L, clock.limitMs)

        // Timed stays on for the games after.
        viewModel.exitToMenu()
        viewModel.startTwoPlayerGame()
        assertNotNull(session.clock)
    }

    @Test
    fun theClockRunsOnlyOnThePlayersTurn() {
        startTimed()
        assertEquals(Disc.BLACK, clock.running)
        elapse(3_000)
        assertEquals(297_000L, clock.shownMs(Disc.BLACK))

        // While the engine thinks the clock waits.
        engine.gate = CompletableDeferred()
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        idle()
        assertEquals(Phase.AI_THINKING, session.phase)
        assertNull(clock.running)
        elapse(20_000)
        assertEquals(297_000L, clock.shownMs(Disc.BLACK))

        engine.gate!!.complete(Unit)
        idle()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertEquals(Disc.BLACK, clock.running)
        elapse(2_000)
        assertEquals(295_000L, clock.shownMs(Disc.BLACK))
    }

    @Test
    fun theClockWaitsForTheFlipAnimationAHintTheMenuAndTheBackground() {
        startTimed()
        viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) }
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        assertEquals(Phase.ANIMATING, session.phase)
        assertNull(clock.running)
        viewModel.onAnimationFinished(session.animation!!.id)
        idle()
        viewModel.onAnimationFinished(session.animation!!.id)
        idle()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertEquals(Disc.BLACK, clock.running)

        engine.gate = CompletableDeferred()
        viewModel.requestHint()
        assertTrue(session.hintLoading)
        assertNull(clock.running)
        engine.gate!!.complete(Unit)
        idle()
        assertEquals(Disc.BLACK, clock.running)

        viewModel.setMenuOpen(true)
        assertNull(clock.running)
        elapse(30_000)
        viewModel.setMenuOpen(false)
        assertEquals(Disc.BLACK, clock.running)
        assertEquals(300_000L, clock.shownMs(Disc.BLACK))

        elapse(4_000)
        viewModel.onAppBackground()
        assertNull(clock.running)
        // What was left is saved as the app goes, in case it is never brought back.
        assertEquals(296_000L, SavedGameStore(prefs).load()!!.clock!!.blackMs)
        elapse(60_000)
        viewModel.onAppForeground()
        idle()
        assertEquals(Disc.BLACK, clock.running)
        assertEquals(296_000L, clock.shownMs(Disc.BLACK))
    }

    @Test
    fun aHardcoreGameLostOnTimeCountsInTheByLevelTable() {
        viewModel.updateSettings { it.copy(hardcore = true) }
        startTimed(minutes = 1)
        elapse(60_000)
        assertEquals(Outcome.LOSS, session.result!!.outcome)
        assertEquals(StatLine(losses = 1), viewModel.stats.value[20])
    }

    @Test
    fun runningOutOfTimeLosesAndCountsLikeAResignation() {
        startTimed(minutes = 1)
        elapse(59_000)
        assertNull(session.result)
        assertEquals(1_000L, clock.shownMs(Disc.BLACK))
        elapse(1_000)

        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(Outcome.LOSS, session.result!!.outcome)
        assertEquals(Disc.BLACK, session.timedOut)
        assertEquals(0L, clock.shownMs(Disc.BLACK))
        assertFalse(session.canUndo)
        // Not a hardcore game, so it stays out of the by-level table, as a resignation would.
        assertEquals(StatLine(), viewModel.stats.value[20] ?: StatLine())
        assertEquals(1, viewModel.lifetime.value.losses)
        assertNull(viewModel.saved.value)
        val archived = viewModel.archive.value.single()
        assertEquals(Outcome.LOSS, archived.result.outcome)
        assertEquals(Disc.BLACK, archived.saved.timedOut)

        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("result_title").assertTextEquals("Out of time")
        rule.onNodeWithTag("clock_black").assertTextEquals("0:00")

        // Play again starts over with the full time.
        rule.onNodeWithTag("play_again_button").performClick()
        rule.waitForIdle()
        assertNull(session.timedOut)
        assertNull(session.result)
        assertEquals(60_000L, clock.shownMs(Disc.BLACK))
    }

    @Test
    fun inATwoPlayerGameEachSideHasItsOwnClockAndTheOtherWinsOnTime() {
        viewModel.setTimedSeconds(1 * 60)
        viewModel.setTimedGame(true)
        viewModel.startTwoPlayerGame()
        idle()
        elapse(10_000)
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        idle()
        assertEquals(Disc.WHITE, clock.running)
        assertEquals(50_000L, clock.shownMs(Disc.BLACK))
        elapse(60_000)

        assertEquals(Disc.WHITE, session.timedOut)
        assertEquals(Outcome.WIN, session.result!!.outcome)
        assertEquals(50_000L, clock.shownMs(Disc.BLACK))
        // Two-player games stay out of the statistics, but the past game shows who won.
        assertTrue(viewModel.stats.value.values.all { it == StatLine() })
        assertEquals(Outcome.WIN, viewModel.archive.value.single().result.outcome)

        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("result_title").assertTextEquals("Black wins on time")
        rule.onNodeWithTag("clock_white").assertTextEquals("0:00")
        rule.onNodeWithTag("clock_black").assertContentDescriptionEquals("Black's time: 50 seconds left")
    }

    @Test
    fun aSavedTimedGameContinuesWithTheTimeItHadLeft() {
        startTimed()
        elapse(20_000)
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        idle()
        viewModel.exitToMenu()
        assertEquals(280_000L, viewModel.saved.value!!.clock!!.blackMs)

        viewModel = createViewModel()
        viewModel.continueSavedGame()
        idle()
        assertEquals(280_000L, clock.shownMs(Disc.BLACK))
        assertEquals(Disc.BLACK, clock.running)
    }

    @Test
    fun turningItOnMidGameGivesFullTimeFromThenAndOffTakesTheClockAway() {
        viewModel.startNewGame()
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        idle()
        assertNull(session.clock)

        viewModel.setMenuOpen(true)
        viewModel.setTimedGame(true)
        assertEquals(300_000L, clock.shownMs(Disc.BLACK))
        assertTrue(viewModel.settings.value.timedGame)
        viewModel.setMenuOpen(false)
        assertEquals(Disc.BLACK, clock.running)

        // New minutes start this game's clock again.
        elapse(5_000)
        viewModel.setTimedSeconds(2 * 60)
        assertEquals(120_000L, clock.shownMs(Disc.BLACK))

        viewModel.setTimedGame(false)
        assertNull(session.clock)
        assertFalse(viewModel.settings.value.timedGame)
        assertEquals(2 * 60, viewModel.settings.value.timedSeconds)
    }

    @Test
    fun analysisBoardsAndPlayTestsHaveNoClock() {
        viewModel.setTimedGame(true)
        viewModel.editorReset()
        viewModel.editorStart()
        assertNull(session.clock)
        viewModel.startPlayTest(Position.START, computerSide = Disc.WHITE)
        assertNull(session.clock)

        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_timed").assertDoesNotExist()
        rule.onNodeWithTag("clock_black").assertDoesNotExist()
    }

    @Test
    fun theClockShowsUnderThePlayersScoreAndTheMenuSetsTheMinutes() {
        startTimed()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("clock_black").assertTextEquals("5:00")
        rule.onNodeWithTag("clock_black").assertContentDescriptionEquals("Your time: 5 minutes left")
        rule.onNodeWithTag("clock_white").assertDoesNotExist()

        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_timed_minutes").performScrollTo().performTextReplacement("12")
        rule.waitForIdle()
        assertEquals(12 * 60, viewModel.settings.value.timedSeconds)
        assertEquals(720_000L, clock.limitMs)
        rule.onNodeWithTag("menu_timed").performScrollTo().performClick()
        rule.waitForIdle()
        assertNull(session.clock)
        rule.onNodeWithTag("menu_timed_minutes").assertDoesNotExist()
        rule.onNodeWithTag("menu_close").performScrollTo().performClick()
        rule.onNodeWithTag("clock_black").assertDoesNotExist()
    }

    @Test
    fun underThirtySecondsTheClockSaysItIsRunningLow() {
        startTimed(minutes = 1)
        elapse(35_000)
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("clock_black").assertContentDescriptionEquals("Your time: 25 seconds left, running low")
    }

    @Test
    fun theSettingsScreenTurnsTimedGamesOnWithTheirMinutes() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.onNodeWithTag("setting_timed_minutes").assertDoesNotExist()
        rule.onNodeWithTag("setting_timed").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(viewModel.settings.value.timedGame)
        rule.onNodeWithTag("setting_timed_minutes").performScrollTo().performTextReplacement("15")
        rule.waitForIdle()
        assertEquals(15 * 60, SettingsStore(prefs).load().timedSeconds)
        // Out of range is not taken.
        rule.onNodeWithTag("setting_timed_minutes").performTextReplacement("0")
        rule.waitForIdle()
        assertEquals(15 * 60, viewModel.settings.value.timedSeconds)
        // Part of a minute is, as in 1.5 minutes each.
        rule.onNodeWithTag("setting_timed_minutes").performTextReplacement("1.5")
        rule.waitForIdle()
        assertEquals(90, SettingsStore(prefs).load().timedSeconds)
        rule.onNodeWithTag("setting_timed_minutes").assertTextContains("1.5")
        rule.onNodeWithTag("setting_timed_minutes").performTextReplacement("0.4")
        rule.waitForIdle()
        assertEquals(90, viewModel.settings.value.timedSeconds)
        viewModel.startNewGame()
        assertEquals(90_000L, clock.limitMs)
    }

    @Test
    fun theMinutesFieldKeepsOnePointAndTwoDecimals() {
        assertEquals("1.5", minutesInput("1.5"))
        assertEquals("2.25", minutesInput("2,25"))
        assertEquals("1.", minutesInput("1."))
        assertEquals("12.34", minutesInput("12.345"))
        assertEquals("1.23", minutesInput("1.2.3"))
        assertEquals("180", minutesInput("1804"))
        assertEquals("5", minutesInput("5 min"))
    }
}
