package app.offlineothello.engine

import app.offlineothello.FakeEngine
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The daily puzzle for a day past the shipped ones is built on the phone, and has to come out the
 * same on every phone: whatever its speed, its dice, what its engine searched before and the order
 * the engine lists equal moves in.
 */
class DailyPuzzleTest {

    private val days = listOf(LocalDate.of(2029, 1, 1), LocalDate.of(2030, 7, 14), LocalDate.of(2033, 2, 28)).map { it.toEpochDay() }

    @Test
    fun theSameDateGivesTheSamePuzzleWhateverTheEngineListsFirst() {
        // The lowest legal square wins and the rest all lose by two, listed in a different order each time.
        fun engine(shuffle: Random) = FakeEngine().apply {
            scores = { position ->
                val legal = position.legalSquares()
                legal.map { RankedMove(it, if (it == legal.first()) 10 else -2) }.shuffled(shuffle)
            }
        }
        for (day in days) {
            val first = runBlocking { PuzzleMaker(engine(Random(1)), Random(1)).makeDaily(day) }
            val second = runBlocking { PuzzleMaker(engine(Random(2)), Random(2), clock = { System.nanoTime() * 3 }).makeDaily(day) }
            assertNotNull(first)
            assertEquals(first, second)
        }
        val others = days.map { day -> runBlocking { PuzzleMaker(engine(Random(1)), Random(1)).makeDaily(day) }!!.position }
        assertEquals(days.size, others.toSet().size)
    }

    /**
     * Answers as the phone's engine does when its time cap stops a solve part way: only the moves
     * scored before it, here the first. [cutAt] counts the solves.
     */
    private class CutShort(private val inner: MoveEngine, private val cutAt: Int) : MoveEngine by inner {
        private var solves = 0

        override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? {
            val moves = inner.scoreMoves(position, limits) ?: return null
            return if (++solves == cutAt) moves.take(1) else moves
        }
    }

    @Test
    fun aSolveCutShortByTheTimeCapFailsTheBuildInsteadOfChangingThePuzzle() {
        fun engine() = FakeEngine().apply {
            scores = { position ->
                val legal = position.legalSquares()
                legal.map { RankedMove(it, if (it == legal.first()) 10 else -2) }
            }
        }
        // Daily solves have no time limit short of the safety net, and the node budget is never reached.
        val solves = mutableListOf<SearchLimits>()
        val base = engine()
        val recording = object : MoveEngine by base {
            override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? {
                solves += limits
                return base.scoreMoves(position, limits)
            }
        }
        val day = days.last()
        val puzzle = checkNotNull(runBlocking { PuzzleMaker(recording, Random(1)).makeDaily(day) })
        assertTrue(solves.all { it.nodes >= MIN_DAILY_NODES && it.timeMs >= MIN_DAILY_MS && it.threads == 1 && it.level == 60 })
        // Wherever the cap trips, the build fails, and the next try builds the same puzzle as ever.
        for (cutAt in listOf(1, 2, solves.size / 2, solves.size)) {
            assertNull("cut at solve $cutAt", runBlocking { PuzzleMaker(CutShort(engine(), cutAt), Random(1)).makeDaily(day) })
            assertEquals(puzzle, runBlocking { PuzzleMaker(engine(), Random(2)).makeDaily(day) })
        }
    }

    @Test
    fun theRealEngineGivesTheSamePuzzleWhateverItSearchedBefore() {
        val fresh = WasmEngine.startOrNull()
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", fresh != null)
        val used = checkNotNull(WasmEngine.startOrNull())
        try {
            runBlocking {
                // Fill the other engine's tables with unrelated searches of every kind first.
                var position = Position.START
                repeat(24) { ply ->
                    val limits = SearchLimits(level = 2 + ply % 9, threads = 1, hashBits = 18 + ply % 4, timeMs = 60_000L)
                    position = position.play(checkNotNull(used.bestMove(position, limits)))
                    used.scoreMoves(position, limits)
                }
                for (day in days) {
                    val puzzle = checkNotNull(PuzzleMaker(fresh!!, Random(1)).makeDaily(day))
                    assertEquals(puzzle, PuzzleMaker(used, Random(2)).makeDaily(day))
                    // A fair daily puzzle, with exact scores a separate solver agrees with.
                    assertEquals(1, puzzle.winning.size)
                    assertTrue(PuzzleMaker.isFair(PuzzleLevel.DAILY, puzzle.position, puzzle.moves))
                    assertTrue(puzzle.empties in PuzzleLevel.DAILY.empties)
                    val exact = ExactSolver.moveScores(puzzle.position)
                    for (move in puzzle.moves) assertEquals(Squares.name(move.square), exact.getValue(move.square), move.score)
                    println("DAILY ${LocalDate.ofEpochDay(day)}: ${puzzle.position} ${puzzle.moves} ${puzzle.theme}")
                }
            }
        } finally {
            fresh?.close()
            used.close()
        }
    }

    @Test
    fun aDayPastTheBankIsThePuzzleEveryPhoneMustBuild() {
        val engine = WasmEngine.startOrNull()
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        try {
            val puzzle = runBlocking { checkNotNull(PuzzleMaker(engine!!, Random(1)).makeDaily(PastTheBank.DAY)) }
            assertEquals(PastTheBank.PUZZLE, PuzzleBank.encode(PuzzleBank.dailyKey(PastTheBank.DAY), puzzle))
        } finally {
            engine?.close()
        }
    }

    private companion object {
        /** Far more than any daily solve needs: a few million positions at 16 empty squares. */
        const val MIN_DAILY_NODES = 1_000_000_000L

        /** A slow phone, a sixth of the reference phone's speed, solves 16 empty squares in a second or two. */
        const val MIN_DAILY_MS = 60_000L
    }
}
