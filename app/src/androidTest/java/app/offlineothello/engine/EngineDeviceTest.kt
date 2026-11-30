package app.offlineothello.engine

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import kotlin.math.sign
import kotlin.random.Random
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real native engine, so it needs a connected arm64 device. */
@RunWith(AndroidJUnit4::class)
class EngineDeviceTest {

    private val engine = EdaxEngine(InstrumentationRegistry.getInstrumentation().targetContext)

    @After
    fun tearDown() {
        engine.release()
    }

    @Test
    fun everySearchingDifficultyReturnsALegalMove() = runBlocking {
        for (difficulty in Difficulties.all.filter { it.randomPercent + it.slipPercent < 100 }) {
            val square = engine.bestMove(Position.START, difficulty.limits())
            assertNotNull("${difficulty.name} found no move", square)
            assertTrue("${difficulty.name} played illegally", Position.START.isLegal(square!!))
        }
    }

    @Test
    fun aWholeGameStaysLegal() = runBlocking {
        val limits = Difficulties.forStop(13).limits()
        val game = playOut { position -> engine.bestMove(position, limits) }
        assertTrue(game.position.isGameOver)
    }

    @Test
    fun strongLevelBeatsRandomPlay() = runBlocking {
        val limits = Difficulties.forStop(19).limits()
        val random = Random(SEED)
        repeat(GAMES_AGAINST_RANDOM) {
            val game = playOut { position ->
                if (position.sideToMove == Disc.BLACK) {
                    engine.bestMove(position, limits)
                } else {
                    position.legalSquares().random(random)
                }
            }
            val final = game.position
            assertTrue("Engine lost ${final.blackCount}-${final.whiteCount}", final.blackCount > final.whiteCount)
        }
    }

    @Test
    fun higherStopsBeatLowerOnes() = runBlocking {
        val picker = MovePicker(engine, Random(SEED))
        val scores = LADDER.associateWith { (weak, strong) ->
            var score = 0
            repeat(LADDER_GAMES) { round ->
                val strongSide = if (round % 2 == 0) Disc.BLACK else Disc.WHITE
                val game = playOut { position ->
                    val stop = if (position.sideToMove == strongSide) strong else weak
                    picker.pick(position, Difficulties.forStop(stop)).square
                }
                val margin = game.position.blackCount - game.position.whiteCount
                score += if (strongSide == Disc.BLACK) margin.sign else -margin.sign
            }
            Log.i(LOG_TAG, "Stop $strong against stop $weak: $score of $LADDER_GAMES")
            score
        }
        assertTrue("Wins minus losses: $scores", scores.values.all { it > 0 })
    }

    @Test
    fun nearBestMovesStayWithinTheLimit() = runBlocking {
        var position = Position.START
        repeat(16) { position = position.play(engine.bestMove(position, SearchLimits(5, 1, 16, 1_000L))!!) }

        val moves = engine.nearBestMoves(position, SearchLimits(8, 1, 18, 5_000L), maxLoss = 3)
        assertNotNull(moves)
        assertTrue(moves!!.isNotEmpty())
        assertEquals(moves.size, moves.map { it.square }.toSet().size)
        assertTrue(moves.all { position.isLegal(it.square) })
        assertEquals(moves.sortedByDescending { it.score }.map { it.score }, moves.map { it.score })
        assertTrue(moves.first().score - moves.last().score <= 3)
    }

    @Test
    fun reviewingScoresEveryMoveAgainstTheBest() = runBlocking {
        var position = Position.START
        repeat(16) { position = position.play(engine.bestMove(position, SearchLimits(5, 1, 16, 1_000L))!!) }

        val limits = SearchLimits(8, 1, 18, 5_000L)
        val best = engine.nearBestMoves(position, limits, maxLoss = 0)!!.first()
        for (square in position.legalSquares()) {
            val review = engine.reviewMove(position, limits, square)!!
            assertEquals(best.score, review.bestScore)
            assertTrue("$square lost ${review.discsLost}", review.discsLost >= 0)
            if (square == review.best) assertEquals(0, review.discsLost)
        }
    }

    @Test
    fun aStopAbortsRankingMoves() = runBlocking {
        val limits = SearchLimits(level = 60, threads = 2, hashBits = 20, timeMs = 60_000L)
        val search = async(kotlinx.coroutines.Dispatchers.Default) {
            engine.nearBestMoves(Position.START, limits, maxLoss = 64)
        }
        delay(300L)
        val started = System.nanoTime()
        engine.stop()
        val answer = search.await()
        val elapsedMs = (System.nanoTime() - started) / NANOS_PER_MILLI
        assertNull(answer)
        assertTrue("Stop took $elapsedMs ms", elapsedMs < STOP_LIMIT_MS)
    }

    @Test
    fun theHighestLevelsPlayDifferentOpenings() = runBlocking {
        val picker = MovePicker(engine, Random(SEED))
        // d3 is fixed because the four first moves are mirror images of one another.
        val afterFirstMove = Position.START.play(19)
        for (stop in listOf(25, 30)) {
            val openings = List(OPENING_GAMES) {
                var game = Game(afterFirstMove)
                repeat(OPENING_PLIES) {
                    game = game.play(picker.pick(game.position, Difficulties.forStop(stop)).square)
                }
                game.history.map { it.square }
            }
            Log.i(LOG_TAG, "Stop $stop openings: $openings")
            assertTrue("Stop $stop repeated itself: $openings", openings.toSet().size > 1)
        }
    }

    @Test
    fun everyLegalMoveIsScoredBestFirst() = runBlocking {
        val position = Position.START.play(Position.START.legalSquares().first())
        val limits = SearchLimits(level = 9, threads = 2, hashBits = 20, timeMs = 10_000L)
        val scores = engine.scoreMoves(position, limits)!!
        assertEquals(position.legalSquares().toSet(), scores.map { it.square }.toSet())
        assertEquals(scores.sortedByDescending { it.score }.map { it.score }, scores.map { it.score })
    }

    @Test
    fun theStatusFollowsARunningSearchAcrossThreads() = runBlocking {
        val limits = SearchLimits(level = 24, threads = 4, hashBits = 20, timeMs = 4_000L)
        val search = async(kotlinx.coroutines.Dispatchers.Default) { engine.bestMove(Position.START, limits) }
        val seen = mutableListOf<SearchStatus>()
        while (!search.isCompleted) {
            engine.searchStatus()?.takeIf { it.running }?.let { seen += it }
            delay(50L)
        }
        val move = search.await()
        assertTrue("saw ${seen.size} live reports", seen.size > 5)
        val depths = seen.map { it.depth }
        assertEquals(depths.sorted(), depths)
        val finished = engine.searchStatus()!!
        assertTrue(!finished.running)
        assertEquals(move, finished.move)
        assertEquals(4, finished.threads)
        assertTrue(finished.nodes >= seen.last().nodes)
        assertTrue(!finished.isExactSolve)
    }

    @Test
    fun theStatusSurvivesRebuildingTheSearch() = runBlocking {
        repeat(200) { round ->
            val limits = SearchLimits(level = 2, threads = 1 + round % 3, hashBits = 12 + round % 2, timeMs = 500L)
            val search = async(kotlinx.coroutines.Dispatchers.Default) { engine.bestMove(Position.START, limits) }
            while (!search.isCompleted) engine.searchStatus()
            assertNotNull(search.await())
        }
    }

    @Test
    fun timeCapIsHonoured() = runBlocking {
        val limits = SearchLimits(level = 60, threads = 2, hashBits = 20, timeMs = 1_000L)
        val started = System.nanoTime()
        val square = engine.bestMove(Position.START, limits)
        val elapsedMs = (System.nanoTime() - started) / NANOS_PER_MILLI
        assertTrue("Took $elapsedMs ms", elapsedMs < TIME_CAP_LIMIT_MS)
        assertTrue(Position.START.isLegal(square!!))
    }

    @Test
    fun stopAbortsALongSearch() = runBlocking {
        val limits = SearchLimits(level = 60, threads = 2, hashBits = 20, timeMs = 60_000L)
        val search = async(kotlinx.coroutines.Dispatchers.Default) { engine.bestMove(Position.START, limits) }
        delay(300L)
        val started = System.nanoTime()
        engine.stop()
        val answer = search.await()
        val elapsedMs = (System.nanoTime() - started) / NANOS_PER_MILLI
        assertNull(answer)
        assertTrue("Stop took $elapsedMs ms", elapsedMs < STOP_LIMIT_MS)
    }

    @Test
    fun aNodeBudgetEndsTheSearchWithItsMove() = runBlocking {
        val limits = SearchLimits(level = 60, threads = 2, hashBits = 20, timeMs = 60_000L, nodes = BUDGET_NODES)
        val result = engine.search(Position.START, limits)
        assertNotNull(result)
        assertTrue(Position.START.isLegal(result!!.move))
        assertTrue(result.complete)
        val nodes = result.status!!.nodes
        assertTrue("searched $nodes", nodes in BUDGET_NODES * 9 / 10..BUDGET_NODES * 2)
    }

    @Test
    fun moveNowEndsALongSearchWithItsBestMoveSoFar() = runBlocking {
        val limits = SearchLimits(level = 60, threads = 2, hashBits = 20, timeMs = 120_000L, nodes = 100_000_000_000L)
        val search = async(kotlinx.coroutines.Dispatchers.Default) { engine.search(Position.START, limits) }
        delay(1_000L)
        val started = System.nanoTime()
        engine.moveNow()
        val result = search.await()
        val elapsedMs = (System.nanoTime() - started) / NANOS_PER_MILLI
        assertNotNull(result)
        assertTrue(Position.START.isLegal(result!!.move))
        assertFalse(result.complete)
        assertTrue("Moving now took $elapsedMs ms", elapsedMs < STOP_LIMIT_MS)
    }

    @Test
    fun releaseAndSettingChangesKeepWorking() = runBlocking {
        val configurations = listOf(
            SearchLimits(level = 3, threads = 1, hashBits = 14, timeMs = 1_000L),
            SearchLimits(level = 12, threads = 4, hashBits = 22, timeMs = 2_000L),
            SearchLimits(level = 8, threads = 2, hashBits = 18, timeMs = 1_000L),
        )
        repeat(RELEASE_CYCLES) {
            for (limits in configurations) {
                assertTrue(Position.START.isLegal(engine.bestMove(Position.START, limits)!!))
            }
            engine.release()
        }
    }

    @Test
    fun quickSearchesSurviveRebuildingTheirWorkers() = runBlocking {
        repeat(REBUILD_ROUNDS) { round ->
            val limits = SearchLimits(level = 1, threads = 4, hashBits = 10 + round % 2, timeMs = 1_000L)
            assertTrue(Position.START.isLegal(engine.bestMove(Position.START, limits)!!))
        }
    }

    @Test
    fun aReleasingEngineNeverOverlapsTheNextOne() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val big = SearchLimits(level = 12, threads = 6, hashBits = 23, timeMs = 1_000L)
        val small = SearchLimits(level = 3, threads = 1, hashBits = 14, timeMs = 1_000L)
        repeat(OVERLAP_ROUNDS) {
            val previous = EdaxEngine(context)
            assertTrue(Position.START.isLegal(previous.bestMove(Position.START, big)!!))
            previous.release()
            assertTrue(Position.START.isLegal(engine.bestMove(Position.START, small)!!))
        }
    }

    @Test
    fun endgameIsSolvedExactly() = runBlocking {
        // Black's only legal move is d4, which flips the whole diagonal.
        val position = Position(black = 0L or (1L shl 0), white = (1L shl 9) or (1L shl 18), sideToMove = Disc.BLACK)
        assertEquals(27, engine.bestMove(position, SearchLimits(60, 1, 16, 5_000L)))
    }

    private suspend fun playOut(choose: suspend (Position) -> Int?): Game {
        var game = Game(Position.START)
        while (!game.position.isGameOver) {
            game = if (game.position.mustPass) {
                game.pass()
            } else {
                val square = choose(game.position)
                assertNotNull(square)
                game.play(square!!)
            }
        }
        return game
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val SEED = 20261108
        const val GAMES_AGAINST_RANDOM = 4
        const val RELEASE_CYCLES = 3
        const val OVERLAP_ROUNDS = 5
        const val REBUILD_ROUNDS = 500
        const val LADDER_GAMES = 10
        const val OPENING_GAMES = 3
        const val OPENING_PLIES = 6
        const val LOG_TAG = "OfflineOthelloTest"
        /**
         * Stops at least 350 rating points apart in tools/level-calibration.md, so ten games settle
         * which is stronger. Neighbouring stops are too close to tell apart in so few games.
         */
        val LADDER = listOf(1 to 5, 5 to 10, 10 to 15, 15 to 20, 20 to 25)
        const val TIME_CAP_LIMIT_MS = 2_500L
        const val STOP_LIMIT_MS = 2_000L
        const val BUDGET_NODES = 5_000_000L
    }
}
