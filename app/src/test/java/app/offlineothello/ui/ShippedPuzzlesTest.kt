package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.data.PlayAs
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.PuzzleShelf
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.Instinct
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleBank
import app.offlineothello.engine.PuzzleGrade
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.PuzzleMaker
import app.offlineothello.engine.PuzzleTheme
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.Position
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Puzzles shipped with the app: shown at once, in order, with the daily puzzle the same for everyone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShippedPuzzlesTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private val day = LocalDate.of(2026, 11, 12).toEpochDay()

    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles

    /** Positions a few moves into a game, one for each shipped puzzle here. */
    private val positions: List<Position> = generateSequence(Position.START) { it.play(it.legalSquares().last()) }.take(6).toList()

    /** The last legal square wins by 6 and the rest lose, measured as a glance away with a corner trap. */
    private fun puzzleAt(position: Position, note: String? = null): Puzzle {
        val legal = position.legalSquares()
        val moves = legal.reversed().mapIndexed { index, square -> RankedMove(square, if (index == 0) 6 else -2 - index) }
        return Puzzle(position, moves, theme = PuzzleTheme.QUIET, grade = PuzzleGrade(1, traps = setOf(Instinct.MOST_FLIPS)), note = note)
    }

    private val daily = puzzleAt(positions[0], note = "The shipped daily puzzle.")
    private val mediums = listOf(puzzleAt(positions[1]), puzzleAt(positions[2]))

    private val bankText: String
        get() = (
            listOf(PuzzleBank.encode(PuzzleBank.dailyKey(day), daily)) +
                mediums.map { PuzzleBank.encode(PuzzleLevel.MEDIUM.name, it) }
            ).joinToString("\n")

    private fun createViewModel(bank: String = bankText): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(3),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        today = { day },
        now = { 1_000L },
        puzzleShelf = PuzzleShelf({ PuzzleBank.read(bank.byteInputStream()) }, prefs),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("shipped-puzzles-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, playAs = PlayAs.BLACK))
        engine = FakeEngine()
        // Anything built here: the lowest legal square wins by 10 and every other move loses.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -2 * index) }
        }
        viewModel = createViewModel()
    }

    private fun engineCalls(): Int = engine.requests.size + engine.scoreRequests.size + engine.reviewRequests.size

    @Test
    fun puzzlesOpenOnTheShippedDailyAtOnce() {
        viewModel.openPuzzles()
        assertFalse(puzzles.loading)
        assertEquals(daily, puzzles.puzzle)
        assertEquals(day, puzzles.day)
        assertEquals(0, engineCalls())
        // Its grade sets the rating, and its note goes with the theme once it is over.
        assertEquals(daily.grade!!.rating, puzzles.puzzle!!.rating)
    }

    @Test
    fun aLevelShowsItsShippedPuzzlesInOrderAndBuildsOnlyOnceAllHaveBeenSeen() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertFalse(puzzles.loading)
        assertEquals(mediums[0], puzzles.puzzle)
        viewModel.nextPuzzle()
        assertEquals(mediums[1], puzzles.puzzle)
        assertEquals(0, engineCalls())

        // Every shipped one has been seen, so a new one is built here.
        viewModel.nextPuzzle()
        val built = puzzles.puzzle!!
        assertTrue(engine.scoreRequests.isNotEmpty())
        assertTrue(built !in mediums)

        // Opening the level afresh still shows a puzzle at once, the one seen longest ago, and the
        // count of those seen outlives the app.
        val calls = engineCalls()
        viewModel.exitPuzzles()
        viewModel = createViewModel()
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertFalse(puzzles.loading)
        assertEquals(mediums[0], puzzles.puzzle)
        assertEquals(calls, engineCalls())
    }

    @Test
    fun theShippedDailyReplacesAnUntriedOneBuiltHereButNotOneAlreadyTried() {
        val store = StatsStore(prefs)
        val builtHere = puzzleAt(positions[4]).copy(grade = null, note = null)
        store.saveDaily(DailyPuzzle(day, builtHere, PuzzleAttempt.MISSED, -12), today = day)
        viewModel.openPuzzles()
        assertEquals(builtHere, puzzles.puzzle)
        assertEquals(PuzzleAttempt.MISSED, puzzles.attempt)

        // Untried, the day's own puzzle takes its place.
        store.saveDaily(DailyPuzzle(day, builtHere), today = day)
        viewModel.exitPuzzles()
        viewModel.openPuzzles()
        assertEquals(daily, puzzles.puzzle)

        // A day tried with the shipped puzzle keeps how it went, with the shipped grade and note.
        viewModel.onPuzzleTapped(daily.best.square)
        viewModel.exitPuzzles()
        viewModel = createViewModel()
        viewModel.openPuzzles()
        assertEquals(daily, puzzles.puzzle)
        assertEquals(PuzzleAttempt.SOLVED, puzzles.attempt)
        assertEquals("The shipped daily puzzle.", puzzles.puzzle!!.note)
    }

    @Test
    fun aDayPastTheShippedOnesIsBuiltFromItsDateAloneTheSameEveryTime() {
        viewModel.openPuzzles()
        viewModel.playDaily(day - 3)
        val built = puzzles.puzzle
        assertNotNull(built)
        assertNotEquals(daily, built)
        // Only exact solves, each on one thread with a node budget, and no searches for moves to play.
        assertTrue(engine.requests.isEmpty() && engine.reviewRequests.isEmpty())
        assertTrue(engine.scoreRequests.all { it.level == 60 && it.threads == 1 && it.nodes > 0 })

        // From nothing again, on another run with other dice, the date gives the same puzzle.
        prefs.edit().remove("daily_puzzles").commit()
        engine = FakeEngine().apply { scores = engine.scores }
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(99),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            today = { day },
            now = { 1_000L },
        )
        viewModel.openPuzzles()
        viewModel.playDaily(day - 3)
        assertEquals(built, puzzles.puzzle)
    }

    /** Every move scored so the first legal square wins clearly, as a quick and a deeper look agree, so any level can be built. */
    private fun everyLevelCanBeBuilt() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -6 - index) }
        }
        engine.nearBest = { position -> listOf(RankedMove(position.legalSquares().first(), 10)) }
        engine.review = { position, _ -> MoveReview(position.legalSquares().first(), 12, -8) }
    }

    @Test
    fun everyLevelBuildsItsOwnPuzzlesOnceItsShippedOnesRunOut() {
        everyLevelCanBeBuilt()
        val levels = PuzzleLevel.entries - PuzzleLevel.DAILY
        val more = generateSequence(Position.START) { it.play(it.legalSquares().first()) }.drop(1).take(levels.size).toList()
        val shipped = levels.zip(more).associate { (level, position) -> level to puzzleAt(position) }
        val bank = (listOf(PuzzleBank.encode(PuzzleBank.dailyKey(day), daily)) + shipped.map { (level, puzzle) -> PuzzleBank.encode(level.name, puzzle) })
            .joinToString("\n")
        viewModel = createViewModel(bank)
        viewModel.openPuzzles()
        for (level in levels) {
            viewModel.setPuzzleLevel(level)
            assertEquals("$level", shipped.getValue(level), puzzles.puzzle)
            val calls = engineCalls()
            viewModel.nextPuzzle()
            val built = puzzles.puzzle
            assertNotNull("$level", built)
            built!!
            assertFalse("$level", puzzles.failed)
            assertTrue("$level asks the engine", engineCalls() > calls)
            assertTrue("$level", built !in shipped.values)
            assertTrue("$level", PuzzleMaker.isFair(level, built.position, built.moves))
            if (level.kind == PuzzleKind.UNUSUAL) assertTrue("${built.theme} at $level", built.theme?.unusual == true)
            // Once they have all been seen, opening the level afresh still shows one at once.
            viewModel.exitPuzzles()
            viewModel = createViewModel(bank)
            viewModel.openPuzzles()
            viewModel.setPuzzleLevel(level)
            assertFalse("$level", puzzles.loading)
        }
    }

    @Test
    fun aPuzzleBuiltOnceTheShippedOnesRunOutShowsProgressAndCanBeLeft() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        viewModel.nextPuzzle()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.nextPuzzle()
        assertTrue(puzzles.loading)
        assertNotNull(puzzles.progress)
        val stops = engine.stopCalls
        viewModel.exitPuzzles()
        assertTrue(viewModel.state.value is AppState.OutOfGame)
        assertTrue(engine.stopCalls > stops)
        engine.gate = null
        gate.complete(Unit)
        // Back at the level, a shipped puzzle shows at once rather than the build left behind.
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertFalse(puzzles.loading)
        assertTrue(puzzles.puzzle in mediums)
    }

    @Test
    fun aBuildThatFindsNothingShowsAShippedPuzzleAgainOrCanBeTriedAgain() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        viewModel.nextPuzzle()
        val scores = engine.scores
        engine.scores = { position -> position.legalSquares().map { RankedMove(it, -2) } }
        viewModel.nextPuzzle()
        // With shipped puzzles at the level, the one seen longest ago comes round again rather than nothing.
        assertFalse(puzzles.failed)
        assertEquals(mediums[0], puzzles.puzzle)

        // Without any, the screen offers Try again, which asks for another, built afresh.
        viewModel.exitPuzzles()
        viewModel = createViewModel(PuzzleBank.encode(PuzzleBank.dailyKey(day), daily))
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertTrue(puzzles.failed)
        assertNull(puzzles.puzzle)
        engine.scores = scores
        viewModel.nextPuzzle()
        assertFalse(puzzles.failed)
        assertNotNull(puzzles.puzzle)

        // A day past the shipped ones that could not be built is built again the same way.
        engine.scores = { null }
        viewModel.playDaily(day - 4)
        assertTrue(puzzles.failed)
        engine.scores = scores
        viewModel.nextPuzzle()
        assertEquals(day - 4, puzzles.day)
        assertNotNull(puzzles.puzzle)
    }

    @Test
    fun theRealBankShipsWithTheAppAndOpensQuickly() {
        val started = System.nanoTime()
        val bank = PuzzleBank.fromAssets(ApplicationProvider.getApplicationContext())
        val firstDay = LocalDate.of(2026, 1, 1).toEpochDay()
        assertNotNull(bank)
        assertNotNull(bank!!.daily(firstDay))
        assertNotNull(bank.daily(LocalDate.of(2032, 12, 31).toEpochDay()))
        for (level in PuzzleLevel.entries - PuzzleLevel.DAILY) assertNotNull("$level", bank.puzzle(level, 0))
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("$tookMs ms", tookMs < MAX_OPEN_MS)
    }

    private companion object {
        /** Generous for a computer, so the test only catches a bank grown far too slow to open. */
        const val MAX_OPEN_MS = 1_500L
    }
}
