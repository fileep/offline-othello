package app.offlineothello.engine

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Position
import app.offlineothello.game.ReferencePhone
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Times this phone for [ReferencePhone]: positions searched per millisecond at the thread counts the
 * app uses, and how long the top stops take on hard positions, cold hash, from midgame to the
 * endgame squeeze. Takes about fifteen minutes. The table goes to logcat under OfflineOthelloCalibration
 * and to the instrumentation output. Run it on the reference phone and copy the printed speeds
 * into ReferencePhone; elsewhere it shows how long the levels take on that phone.
 *
 *     gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.offlineothello.engine.EngineCalibrationTest
 */
@RunWith(AndroidJUnit4::class)
class EngineCalibrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val engine = EdaxEngine(instrumentation.targetContext)

    @After
    fun tearDown() {
        engine.release()
    }

    private fun report(line: String) {
        Log.i(TAG, line)
        instrumentation.sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "$line\n") })
    }

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    /** Positions from random play, the same on every run, from the midgame down to the endgame squeeze. */
    private val positions: List<Position> = TARGET_EMPTIES.flatMap { target ->
        (1..PER_STAGE).map { seed ->
            val random = Random(seed * 1_000 + target)
            var position: Position
            do {
                position = Position.START
                while (empties(position) > target && !position.isGameOver) {
                    position = if (position.mustPass) position.pass() else position.play(position.legalSquares().random(random))
                }
            } while (empties(position) != target || position.legalSquares().size < 2)
            position
        }
    }

    /** One search from an empty hash, so the numbers do not depend on what ran before. */
    private suspend fun timed(position: Position, limits: SearchLimits): SearchStatus {
        engine.release()
        return checkNotNull(engine.search(position, limits)?.status) { "no report for $position" }
    }

    @Test
    fun timeThisPhone() = runBlocking {
        val cores = Runtime.getRuntime().availableProcessors()
        report("Offline Othello calibration on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, $cores cores")
        timed(Position.START, SearchLimits(level = 10, threads = 1, hashBits = 20, timeMs = 10_000L))

        // Speed: a fixed amount of work at each thread count, on a level deep enough never to finish early.
        val speeds = LongArray(MAX_THREADS)
        report("threads  nodes/ms  (ReferencePhone assumes ${(1..MAX_THREADS).map(ReferencePhone::nodesPerMs)})")
        for (threads in 1..MAX_THREADS) {
            var nodes = 0L
            var millis = 0L
            for (position in SPEED_EMPTIES.map { target -> positions.first { empties(it) == target } }) {
                val status = timed(position, SearchLimits(level = 40, threads = threads, hashBits = 23, timeMs = 120_000L, nodes = SPEED_NODES))
                nodes += status.nodes
                millis += status.timeMs
            }
            speeds[threads - 1] = nodes / millis.coerceAtLeast(1L)
            report("%7d  %8d".format(Locale.US, threads, speeds[threads - 1]))
        }
        report("Measured, for ReferencePhone: longArrayOf(${speeds.joinToString { "${it}L" }})")

        // The top stops on every position: the hardest move each made and a typical one.
        report("stop  level  budget(M)  ref(s)  worst(s)  median(s)  at budget  worst empties")
        for (stop in TOP_STOPS) {
            val difficulty = Difficulties.forStop(stop)
            val limits = difficulty.limits()
            val runs = positions.map { position -> position to timed(position, limits) }
            val times = runs.map { it.second.timeMs }.sorted()
            val worst = runs.maxBy { it.second.timeMs }
            val atBudget = runs.count { it.second.nodes >= limits.nodes * BUDGET_REACHED_SHARE }
            report(
                "%4d  %5d  %9d  %6.1f  %8.1f  %9.1f  %6d/%d  %d".format(
                    Locale.US,
                    stop,
                    limits.level,
                    limits.nodes / 1_000_000L,
                    difficulty.referenceMs / 1_000.0,
                    worst.second.timeMs / 1_000.0,
                    times[times.size / 2] / 1_000.0,
                    atBudget,
                    runs.size,
                    empties(worst.first),
                ),
            )
            assertTrue("stop $stop ran far past its budget", runs.all { it.second.nodes < limits.nodes * 2 })
        }
    }

    private companion object {
        const val TAG = "OfflineOthelloCalibration"
        const val MAX_THREADS = 6
        const val SPEED_NODES = 60_000_000L
        val SPEED_EMPTIES = listOf(40, 30, 24)
        val TARGET_EMPTIES = listOf(44, 40, 36, 32, 30, 28, 26, 24, 22)
        const val PER_STAGE = 2
        val TOP_STOPS = listOf(19, 22, 25, 28, 30)

        /** Edax starts no new iteration past nine tenths of its budget. */
        const val BUDGET_REACHED_SHARE = 0.9
    }
}
