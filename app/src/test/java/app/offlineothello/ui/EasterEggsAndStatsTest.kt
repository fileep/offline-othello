package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.LifetimeStats
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatLine
import app.offlineothello.data.StatsStore
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.game.SuperMovePositions
import kotlin.random.Random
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class EasterEggsAndStatsTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel

    // Every square black except an empty a1 and a white b1, so Black's a1 wins 64-0.
    private val wipeoutAhead = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    // Black's a1 flips b1 and fills the board, but h8 stays white, so it wins 63-1 without a wipeout.
    private val narrowWin = Position(
        (Squares.bit(0) or Squares.bit(1) or Squares.bit(63)).inv(),
        Squares.bit(1) or Squares.bit(63),
        Disc.BLACK,
    )

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("eggs-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        viewModel = createViewModel()
    }

    private fun createViewModel() = AppViewModel(
        engine = FakeEngine(),
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        lifetimeStore = LifetimeStatsStore(prefs),
    )

    @Test
    fun aWipeoutWinIsATotalEclipse() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertTrue(session.celebratesWipeout)
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
        rule.onNodeWithTag("result_title").assertTextEquals("Total eclipse!")
    }

    @Test
    fun anOrdinaryWinOrAWipeoutLossIsNot() {
        viewModel.startFromPosition(narrowWin, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(Outcome.WIN, session.result!!.outcome)
        assertFalse(session.celebratesWipeout)

        viewModel.startFromPosition(wipeoutAhead, Disc.WHITE)
        assertTrue(session.game.position.isGameOver)
        assertFalse(session.celebratesWipeout)
    }

    @Test
    fun theWaveTurnsEachRingOfDiscsInTurn() {
        val origin = Squares.of(0, 0)
        val early = DiscWave(origin, DiscWave.TURN_MS / 2)
        assertEquals(0.5f, early.turnAt(origin)!!, 0.001f)
        assertNull(early.turnAt(Squares.of(7, 7)))
        val late = DiscWave(origin, DiscWave.TOTAL_MS - 1f)
        assertNull(late.turnAt(origin))
        assertTrue(late.turnAt(Squares.of(7, 7)) != null)
    }

    @Test
    fun sevenQuickTapsOnTheTitleUnlockFruitForGood() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
        repeat(6) { rule.onNodeWithTag("main_title").performClick() }
        assertFalse(viewModel.settings.value.fruitUnlocked)
        rule.onNodeWithTag("main_title").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.settings.value.fruitUnlocked)
        assertTrue(SettingsStore(prefs).load().fruitUnlocked)
        rule.onNodeWithTag("theme_unlocked").assertExists()
        rule.onNodeWithTag("theme_use").performClick()
        rule.waitForIdle()
        assertEquals(BoardTheme.FRUIT, viewModel.settings.value.boardTheme)
        rule.onNodeWithTag("theme_unlocked").assertDoesNotExist()
    }

    @Test
    fun neonIsHiddenUntilTheFirstWin() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("theme_neon").assertDoesNotExist()
        rule.runOnIdle {
            viewModel.startFromPosition(narrowWin, Disc.BLACK)
            viewModel.onCellTapped(0)
            viewModel.exitToMenu()
            viewModel.openScreen(MenuScreen.SETTINGS)
        }
        rule.onNodeWithTag("theme_neon").performScrollTo().performClick()
        assertEquals(BoardTheme.NEON, viewModel.settings.value.boardTheme)
        assertTrue(SettingsStore(prefs).load().neonUnlocked)
    }

    @Test
    fun fruitIsHiddenUntilUnlocked() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("theme_fruit").assertDoesNotExist()
        rule.runOnIdle { viewModel.unlockFruit() }
        rule.onNodeWithTag("theme_fruit").performScrollTo().performClick()
        assertEquals(BoardTheme.FRUIT, viewModel.settings.value.boardTheme)
    }

    @Test
    fun anyWinUnlocksNeonAndBeatingLevelFifteenOrAboveUnlocksFruitAndSaysSo() {
        viewModel.changeDifficultyForTest(14)
        viewModel.startFromPosition(narrowWin, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertTrue(viewModel.settings.value.neonUnlocked)
        assertFalse(viewModel.settings.value.fruitUnlocked)
        assertEquals(listOf(BoardTheme.NEON), viewModel.unlockedThemes.value)

        viewModel.changeDifficultyForTest(15)
        viewModel.startFromPosition(narrowWin, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertTrue(viewModel.settings.value.fruitUnlocked)
        assertEquals(listOf(BoardTheme.NEON, BoardTheme.FRUIT), viewModel.unlockedThemes.value)
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
        rule.onNodeWithTag("result_theme_unlocked").assertExists()
    }

    private fun AppViewModel.changeDifficultyForTest(stop: Int) = updateSettings { it.copy(difficultyStop = stop) }

    @Test
    fun lifetimeTotalsCountFlipsCornersStreaksAndWipeouts() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        viewModel.startFromPosition(narrowWin, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        val stats = viewModel.lifetime.value
        assertEquals(2, stats.games)
        assertEquals(2, stats.wins)
        assertEquals(2, stats.currentStreak)
        assertEquals(2, stats.cornersTaken)
        assertEquals(1, stats.wipeouts)
        assertEquals(64, stats.biggestWin)
        // a1 flipped b1 in each game.
        assertEquals(2L, stats.discsFlipped)
        assertEquals(1, stats.mostFlippedInOneMove)
        assertEquals(stats, LifetimeStatsStore(prefs).load())

        viewModel.startFromPosition(Position.START, Disc.BLACK)
        viewModel.resign()
        assertEquals(0, viewModel.lifetime.value.currentStreak)
        assertEquals(2, viewModel.lifetime.value.bestStreak)
        assertEquals(1, viewModel.lifetime.value.losses)

        viewModel.resetStatistics()
        assertEquals(LifetimeStats(), viewModel.lifetime.value)
    }

    @Test
    fun theLifetimeTotalsAddUpFlipsFromTheFinalGame() {
        val game = Game(Position.START).play(19).play(18).play(17)
        val stats = LifetimeStats().plus(game, Disc.BLACK, Outcome.DRAW)
        assertEquals(2, stats.movesPlayed)
        assertEquals(game.history.filter { it.mover == Disc.BLACK }.sumOf { it.flips.countOneBits() }.toLong(), stats.discsFlipped)
        assertEquals(1, stats.draws)
        assertEquals(0, stats.winPercent)
    }

    @Test
    fun aSlowLevelOffersMoveNowWhileTheEngineThinks() {
        val engine = FakeEngine().apply { gate = kotlinx.coroutines.CompletableDeferred() }
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            lifetimeStore = LifetimeStatsStore(prefs),
            thinkAhead = false,
        )
        viewModel.updateSettings { it.copy(difficultyStop = 30) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.startFromPosition(Position.START, Disc.WHITE) }
        rule.waitForIdle()
        assertEquals(Phase.AI_THINKING, session.phase)
        rule.onNodeWithTag("long_think_note").assertExists()
        rule.onNodeWithTag("move_now").performClick()
        rule.waitForIdle()
        assertEquals(1, engine.moveNowCalls)
        assertEquals(1, session.game.history.size)
    }

    @Test
    fun aQuickLevelDoesNotOfferMoveNow() {
        val engine = FakeEngine().apply { gate = kotlinx.coroutines.CompletableDeferred() }
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        viewModel.updateSettings { it.copy(difficultyStop = 3) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.startFromPosition(Position.START, Disc.WHITE) }
        rule.waitForIdle()
        rule.onNodeWithTag("thinking").assertExists()
        rule.onNodeWithTag("move_now").assertDoesNotExist()
        rule.runOnIdle { engine.gate?.complete(Unit) }
    }

    @Test
    fun aMoveThatFlipsInAllEightDirectionsIsASuperMove() {
        viewModel.startFromPosition(SuperMovePositions.nineteenFlipsAndMore, Disc.BLACK)
        viewModel.onCellTapped(SuperMovePositions.D4)
        val superMove = session.superMove!!
        assertEquals(SuperMovePositions.D4, superMove.square)
        // The engine has answered by now, and that does not end the celebration.
        assertTrue(session.game.history.size > 1)
        assertEquals(superMove, session.superMove)
        viewModel.onSuperMoveShown(superMove.id)
        assertNull(session.superMove)

        viewModel.startFromPosition(Position.START, Disc.BLACK)
        viewModel.onCellTapped(Position.START.legalSquares().first())
        assertNull(session.superMove)
    }

    @Test
    fun theEnginesSuperMovesAreNotCelebrated() {
        val engine = FakeEngine().apply { answer = { position -> SuperMovePositions.D4.takeIf(position::isLegal) ?: position.legalSquares().firstOrNull() } }
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        viewModel.changeDifficultyForTest(Difficulties.MAX_STOP)
        viewModel.startFromPosition(SuperMovePositions.forWhite, Disc.BLACK)
        assertEquals(SuperMovePositions.D4, session.game.history.first().square)
        assertNull(session.superMove)
    }

    @Test
    fun theCelebrationPlaysOverTheBoardAndThenClears() {
        viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL, sound = false) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.startFromPosition(SuperMovePositions.nineteenFlipsAndMore, Disc.BLACK) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("cell_d4").performClick()
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithTag("super_move_splash").assertExists()
        rule.onNodeWithTag("super_move_bolts").assertExists()
        // The board still takes taps underneath.
        rule.onNodeWithTag("cell_d4").assertExists()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(session.superMove)
        rule.onNodeWithTag("super_move_splash").assertDoesNotExist()
    }

    @Test
    fun withInstantSpeedTheSuperMoveIsJustABriefSplash() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.startPlayTest(SuperMovePositions.nineteenFlipsAndMore) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("cell_d4").performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithTag("super_move_splash").assertExists()
        rule.onNodeWithTag("super_move_bolts").assertDoesNotExist()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(session.superMove)
    }

    @Test
    fun theEasterEggsHappenOnAnalysisBoardsTooWithoutCounting() {
        // A level whose win would unlock the Fruit theme in a counted game.
        viewModel.changeDifficultyForTest(Difficulties.MAX_STOP)
        // Moving both sides.
        viewModel.startPlayTest(SuperMovePositions.nineteenFlipsAndMore)
        viewModel.onCellTapped(SuperMovePositions.D4)
        assertNotNull(session.superMove)
        viewModel.startPlayTest(wipeoutAhead)
        viewModel.onCellTapped(0)
        assertTrue(session.celebratesWipeout)
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.waitForIdle()
        rule.onNodeWithTag("result_title").assertTextEquals("Total eclipse! Black wins")

        // Against the computer, as when a puzzle is played out.
        rule.runOnIdle {
            viewModel.startPlayTest(wipeoutAhead, computerSide = Disc.WHITE)
            viewModel.onCellTapped(0)
        }
        assertTrue(session.celebratesWipeout)
        rule.runOnIdle {
            viewModel.startPlayTest(SuperMovePositions.nineteenFlipsAndMore, computerSide = Disc.WHITE)
            viewModel.onCellTapped(SuperMovePositions.D4)
        }
        assertNotNull(session.superMove)

        // None of it counts or unlocks anything.
        assertEquals(LifetimeStats(), viewModel.lifetime.value)
        assertTrue(viewModel.stats.value.values.all { it == StatLine() })
        assertFalse(viewModel.settings.value.fruitUnlocked || viewModel.settings.value.neonUnlocked)
    }

    @Test
    fun theStatisticsScreenShowsTheTotals() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_statistics").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("lifetime_games").assertTextEquals("1")
        rule.onNodeWithTag("lifetime_wipeouts").assertTextEquals("1")
        rule.onNodeWithTag("lifetime_biggest_win").assertTextEquals("by 64 discs")
    }
}
