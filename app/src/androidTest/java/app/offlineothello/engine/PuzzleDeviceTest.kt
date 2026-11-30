package app.offlineothello.engine

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.game.Squares
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The shipped puzzles, and puzzles built on the phone with the real native engine. */
@RunWith(AndroidJUnit4::class)
class PuzzleDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine = EdaxEngine(context)

    @After
    fun tearDown() {
        engine.release()
    }

    @Test
    fun theShippedPuzzlesOpenQuickly() {
        val started = System.nanoTime()
        val bank = checkNotNull(PuzzleBank.fromAssets(context))
        val today = checkNotNull(bank.daily(LocalDate.now().toEpochDay()))
        val ms = (System.nanoTime() - started) / NANOS_PER_MS
        Log.i(TAG, "bank opened and today's daily read in $ms ms: ${today.theme}, ${today.winning.map { Squares.name(it.square) }}")
        assertEquals(DailyPuzzle.FIRST_DAY, bank.dailyDays.first())
        assertTrue(bank.dailyDays.last() >= LocalDate.of(2032, 12, 31).toEpochDay())
        for (level in PuzzleLevel.entries.filter { it != PuzzleLevel.DAILY }) assertNotNull("$level", bank.puzzle(level, 0))
        assertTrue("$ms ms", ms <= MAX_OPEN_MS)
    }

    @Test
    fun everyLevelBuildsItsOwnPuzzleOnThisPhone() = runBlocking {
        val maker = PuzzleMaker(engine, Random(SEED))
        for (level in PuzzleLevel.entries.filter { it != PuzzleLevel.DAILY }) {
            val started = System.nanoTime()
            val puzzle = maker.make(level)
            val ms = (System.nanoTime() - started) / NANOS_PER_MS
            Log.i(
                TAG,
                "$level built in $ms ms: ${puzzle?.empties} empties, winning ${puzzle?.winning?.map { Squares.name(it.square) }}, " +
                    "theme ${puzzle?.theme}, grade ${puzzle?.grade}, as hard as asked ${puzzle?.let(level::accepts)}",
            )
            assertNotNull("$level", puzzle)
            assertTrue("$level", PuzzleMaker.fitsLevel(level, puzzle!!.position, puzzle.moves))
        }
    }

    @Test
    fun aDayPastTheShippedOnesIsTheSamePuzzleAsOnTheComputer() = runBlocking {
        val started = System.nanoTime()
        val puzzle = checkNotNull(PuzzleMaker(engine, Random(SEED)).makeDaily(PastTheBank.DAY))
        Log.i(TAG, "daily for ${LocalDate.ofEpochDay(PastTheBank.DAY)} built in ${(System.nanoTime() - started) / NANOS_PER_MS} ms")
        assertEquals(PastTheBank.PUZZLE, PuzzleBank.encode(PuzzleBank.dailyKey(PastTheBank.DAY), puzzle))
    }

    private companion object {
        const val TAG = "PuzzleDeviceTest"
        const val NANOS_PER_MS = 1_000_000L
        const val SEED = 7

        /** Opening Puzzles shows a puzzle at once, so the bank opens well within this. */
        const val MAX_OPEN_MS = 1_000L
    }
}
