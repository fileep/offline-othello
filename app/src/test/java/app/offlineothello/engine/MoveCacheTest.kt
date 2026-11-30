package app.offlineothello.engine

import app.offlineothello.FakeEngine
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import app.offlineothello.ui.EngineReport
import app.offlineothello.ui.diagnosticRows
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveCacheTest {

    private val d3 = Squares.of(3, 2)
    private val c4 = Squares.of(2, 3)
    private val f5 = Squares.of(5, 4)
    private val e6 = Squares.of(4, 5)

    // Forty empty squares, with black able to play anywhere along the sixth rank.
    private val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)

    private val top = Difficulties.forStop(30)
    private val searchOnly = MovePlan(random = false, nextLevel = false, variety = false, book = false)
    private val limits = SearchLimits(level = 32, threads = 6, hashBits = 23, timeMs = 20_000L)

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    /** A legal position reached by random play, with [side] to move and at least two choices. */
    private fun randomPosition(seed: Int, targetEmpties: Int, side: Disc): Position {
        val random = Random(seed)
        while (true) {
            var position = Position.START
            while (empties(position) > targetEmpties && !position.isGameOver) {
                position = if (position.mustPass) position.pass() else position.play(position.legalSquares().random(random))
            }
            if (position.sideToMove == side && position.legalSquares().size >= 2) return position
        }
    }

    /** Perfect play from [position] to the end of the game, passes included, as an exact solve reports it. */
    private fun perfectLine(position: Position): List<Int> {
        val line = mutableListOf<Int>()
        var walk = position
        while (!walk.isGameOver) {
            if (walk.mustPass) {
                line += Squares.PASS
                walk = walk.pass()
                continue
            }
            val best = ExactSolver.moveScores(walk).maxBy { it.value }.key
            line += best
            walk = walk.play(best)
        }
        return line
    }

    private fun solve(position: Position, line: List<Int>, empties: Int = empties(position)) = SearchStatus(
        running = false,
        depth = empties,
        confidence = SearchStatus.FULL_CONFIDENCE,
        score = ExactSolver.score(position),
        move = line.first(),
        nodes = 1_000L,
        timeMs = 10L,
        empties = empties,
        threads = 6,
        hashBits = 23,
        targetDepth = empties,
        targetConfidence = SearchStatus.FULL_CONFIDENCE,
        line = line,
    )

    @Test
    fun theSameSearchIsAnsweredWithoutAskingTheEngineAgain() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        val first = picker.pick(midgame, top, plan = searchOnly)
        val again = picker.pick(midgame, top, plan = searchOnly)
        assertEquals(1, engine.requests.size)
        assertEquals(MoveSource.SEARCH, first.source)
        assertEquals(MoveSource.REPEATED, again.source)
        assertEquals(first.square, again.square)

        picker.pick(midgame, Difficulties.forStop(29), plan = searchOnly)
        assertEquals("a different budget is a different search", 2, engine.requests.size)
    }

    @Test
    fun aSearchToldToMoveNowPlaysItsBestSoFarButIsNotRemembered() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        engine.gate = CompletableDeferred()
        var hurried = false
        val pick = async(start = CoroutineStart.UNDISPATCHED) { picker.pick(midgame, top, plan = searchOnly) { hurried } }
        hurried = true
        engine.moveNow()
        assertEquals(MoveSource.HURRIED, pick.await().source)
        assertTrue(pick.await().engineAvailable)
        assertTrue(midgame.isLegal(pick.await().square))

        engine.gate = null
        assertEquals(MoveSource.SEARCH, picker.pick(midgame, top, plan = searchOnly).source)
        assertEquals("the cut-short search was searched again", 2, engine.requests.size)
    }

    @Test
    fun movingNowBeforeTheEngineHasAMoveFallsBackWithoutAnotherSearch() = runBlocking {
        val engine = FakeEngine()
        engine.answer = { null }
        val picker = MovePicker(engine, Random(1))
        val pick = picker.pick(midgame, top, plan = searchOnly) { engine.requests.isNotEmpty() }
        assertEquals("no retry once told to move", 1, engine.requests.size)
        assertEquals(MoveSource.HURRIED, pick.source)
        assertTrue(pick.engineAvailable)
        assertEquals(picker.fallbackMove(midgame), pick.square)

        val unhurried = picker.pick(midgame, top, plan = searchOnly)
        assertEquals(MoveSource.FALLBACK, unhurried.source)
        assertFalse(unhurried.engineAvailable)
    }

    @Test
    fun aPonderedSearchIsReportedAsOne() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        val ponderLimits = picker.searchLimits(midgame, top, searchOnly)!!
        picker.ponder(midgame, ponderLimits)
        picker.ponder(midgame, ponderLimits)
        assertEquals(1, engine.requests.size)
        val pick = picker.pick(midgame, top, plan = searchOnly)
        assertEquals(MoveSource.PONDERED, pick.source)
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun anExactSolveAnswersEveryLaterPositionOnItsLineForTheSameSide() {
        val position = randomPosition(seed = 9, targetEmpties = 10, side = Disc.BLACK)
        val line = perfectLine(position)
        val cache = MoveCache()
        cache.store(position, limits, line.first(), solve(position, line), pondered = false)

        var walk = position
        var checked = 0
        for ((index, move) in line.withIndex()) {
            if (move == Squares.PASS) {
                walk = walk.pass()
                continue
            }
            val hit = cache.find(walk, limits.copy(timeMs = 1_000L, threads = 1))
            if (walk.sideToMove == Disc.BLACK) {
                assertNotNull("position $index on the line", hit)
                if (index > 0) {
                    assertEquals(MoveSource.SOLVED_EARLIER, hit!!.source)
                    assertEquals(move, hit.move)
                    assertEquals(empties(walk), hit.status!!.empties)
                    assertTrue(hit.status!!.isExactSolve)
                    assertEquals(line.drop(index), hit.status!!.line)
                    val exact = ExactSolver.moveScores(walk)
                    assertEquals(exact.values.max(), exact.getValue(hit.move))
                    checked++
                }
            } else {
                assertNull("the other side's positions are not stored", hit)
            }
            walk = walk.play(move)
        }
        assertTrue("checked $checked later positions", checked >= 3)
    }

    @Test
    fun aSolveIsOnlyReusedAtTheSameLevelOrHigher() {
        val position = randomPosition(seed = 9, targetEmpties = 10, side = Disc.BLACK)
        val line = perfectLine(position)
        val cache = MoveCache()
        cache.store(position, limits.copy(level = 20), line.first(), solve(position, line), pondered = false)
        val later = position.play(line[0]).let { if (line[1] == Squares.PASS) it.pass() else it.play(line[1]) }
        assertNull(cache.find(later, limits.copy(level = 19)))
        assertNotNull(cache.find(later, limits.copy(level = 20)))
        assertNotNull(cache.find(later, limits.copy(level = 32)))
    }

    @Test
    fun aReportThatIsNotAnExactSolveOfThisPositionIsNotSpreadAlongItsLine() {
        val position = randomPosition(seed = 9, targetEmpties = 10, side = Disc.BLACK)
        val line = perfectLine(position)
        val later = position.play(line[0]).let { if (line[1] == Squares.PASS) it.pass() else it.play(line[1]) }
        val reports = listOf(
            solve(position, line, empties = empties(position) + 1),
            solve(position, line).copy(confidence = 98),
            solve(position, line).copy(running = true),
            solve(position, line).copy(line = line.drop(1)),
        )
        for (report in reports) {
            val cache = MoveCache()
            cache.store(position, limits, line.first(), report, pondered = false)
            assertNull(cache.find(later, limits))
            assertNotNull(cache.find(position, limits))
        }
    }

    @Test
    fun aLineThatTurnsIllegalIsKeptOnlyUpToThere() {
        val position = randomPosition(seed = 9, targetEmpties = 10, side = Disc.BLACK)
        val line = perfectLine(position).filter { it != Squares.PASS }.take(4)
        val after = position.play(line[0])
        val occupied = Squares.list(after.player or after.opponent).first()
        val broken = listOf(line[0], occupied) + line.drop(2)
        val cache = MoveCache()
        cache.store(position, limits, line[0], solve(position, broken), pondered = false)
        assertNotNull(cache.find(position, limits.copy(timeMs = 1L)))
        assertEquals(MoveSource.SOLVED_EARLIER, cache.find(position, limits.copy(timeMs = 1L))?.source)
    }

    @Test
    fun anIllegalAnswerIsNeverRemembered() {
        val cache = MoveCache()
        cache.store(Position.START, limits, 0, null, pondered = false)
        assertNull(cache.find(Position.START, limits))
    }

    @Test
    fun theCacheForgetsTheLeastRecentlyUsedSearchesFirst() {
        val cache = MoveCache(capacity = 2)
        val positions = Position.START.legalSquares().take(3).map { Position.START.play(it) }
        cache.store(positions[0], limits, positions[0].legalSquares().first(), null, pondered = false)
        cache.store(positions[1], limits, positions[1].legalSquares().first(), null, pondered = false)
        assertNotNull(cache.find(positions[0], limits))
        cache.store(positions[2], limits, positions[2].legalSquares().first(), null, pondered = false)
        assertNotNull(cache.find(positions[0], limits))
        assertNull(cache.find(positions[1], limits))
        assertNotNull(cache.find(positions[2], limits))
    }

    @Test
    fun searchLimitsAreOnlyGivenForAMoveThatWillBeSearched() {
        val picker = MovePicker(FakeEngine(), Random(1), BookOf(mapOf(Position.START to listOf(RankedMove(d3, 0)))))
        assertEquals(top.limits(), picker.searchLimits(midgame, top, searchOnly))
        assertEquals(top.limits(useNextLevel = true), picker.searchLimits(midgame, top, searchOnly.copy(nextLevel = true)))
        assertNull(picker.searchLimits(midgame, top, searchOnly.copy(random = true)))
        // Insane only varies its moves with at least fifty empty squares.
        assertEquals(top.limits(), picker.searchLimits(midgame, top, searchOnly.copy(variety = true)))
        assertNull(picker.searchLimits(Position.START, top, searchOnly.copy(variety = true)))
        assertNull(picker.searchLimits(Position.START, top, searchOnly.copy(book = true)))
        assertEquals(top.limits(), picker.searchLimits(midgame, top, searchOnly.copy(book = true)))
    }

    private class BookOf(private val entries: Map<Position, List<RankedMove>>) : OpeningBook {
        override fun moves(position: Position): List<RankedMove>? = entries[position]
    }

    private val startBook = BookOf(
        mapOf(Position.START to listOf(RankedMove(d3, 0), RankedMove(c4, 0), RankedMove(f5, -1), RankedMove(e6, -4))),
    )

    private suspend fun bookShare(stop: Int, picks: Int): Int {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(stop), startBook)
        return List(picks) { picker.pick(Position.START, Difficulties.forStop(stop)).source }
            .count { it == MoveSource.BOOK }
    }

    @Test
    fun bookUseGrowsFromMasterToInsaneAndBlendsBetween() = runBlocking {
        for (stop in 1..23) assertEquals("stop $stop", 0, Difficulties.forStop(stop).bookPercent)
        assertEquals(11, Difficulties.forStop(25).bookPercent)
        assertEquals(25, Difficulties.forStop(27).bookPercent)
        assertEquals(50, Difficulties.forStop(28).bookPercent)
        assertEquals(90, Difficulties.forStop(29).bookPercent)
        assertEquals(100, Difficulties.forStop(30).bookPercent)
        assertTrue(Difficulties.forStop(24).bookPercent in 1..10)
        val rising = Difficulties.all.map { it.bookPercent }
        assertEquals(rising.sorted(), rising)

        assertEquals(0, bookShare(stop = 20, picks = 200))
        assertTrue(bookShare(stop = 28, picks = 400) in 150..250)
        assertEquals(200, bookShare(stop = 30, picks = 200))
    }

    @Test
    fun theBookAnswersWithoutTheEngineAndVariesOnlyWithinTheLevelsDiscs() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1), startBook)
        val picks = List(200) { picker.pick(Position.START, top) }
        assertTrue(engine.requests.isEmpty())
        // d3 and c4 are equally good, so either is the book's best and neither always wins.
        assertTrue(picks.all { it.source == MoveSource.BOOK && it.bookBest in setOf(RankedMove(d3, 0), RankedMove(c4, 0)) })
        assertTrue(picks.count { it.bookBest == RankedMove(d3, 0) } in 60..140)
        // A move tied with the best is shown as the best, not as variety.
        assertTrue(picks.filter { it.square != f5 }.all { it.bookBest?.square == it.square })
        // Insane varies half its opening moves, by one disc at most.
        assertEquals(setOf(d3, c4, f5), picks.map { it.square }.toSet())
        assertTrue(picks.count { it.square == f5 } in 20..60)
    }

    @Test
    fun aPositionTheBookDoesNotKnowIsSearched() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1), startBook)
        val pick = picker.pick(midgame, top)
        assertEquals(MoveSource.SEARCH, pick.source)
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun illegalBookMovesAreIgnored() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1), BookOf(mapOf(midgame to listOf(RankedMove(0, 10), RankedMove(-1, 8)))))
        val pick = picker.pick(midgame, top, plan = searchOnly.copy(book = true))
        assertEquals(MoveSource.SEARCH, pick.source)
        assertTrue(midgame.isLegal(pick.square))
    }

    @Test
    fun diagnosticsSayAMoveCameFromTheBook() {
        val rows = diagnosticRows(EngineReport(null, MoveSource.BOOK, d3, RankedMove(d3, 2))).toMap()
        assertEquals("Opening book", rows["Method"])
        assertEquals("D3 · book +2", rows["Best"])
        assertNull(rows["Depth"])
        assertNull(rows["Effort"])

        val varied = diagnosticRows(EngineReport(null, MoveSource.BOOK, c4, RankedMove(d3, 0))).toMap()
        assertEquals("D3 · book 0 · played C4 for variety", varied["Best"])
    }

    @Test
    fun diagnosticsSayHowARememberedMoveWasFound() {
        val position = randomPosition(seed = 9, targetEmpties = 10, side = Disc.BLACK)
        val line = perfectLine(position)
        val status = solve(position, line)
        fun rows(source: MoveSource, report: SearchStatus? = status) = diagnosticRows(EngineReport(report, source, line[0])).toMap()

        assertEquals("Endgame solve reused from an earlier move (perfect play)", rows(MoveSource.SOLVED_EARLIER)["Method"])
        assertNull("no effort was spent on a reused solve", rows(MoveSource.SOLVED_EARLIER)["Effort"])
        assertEquals("Found while you were thinking (perfect play)", rows(MoveSource.PONDERED)["Method"])
        assertNotNull(rows(MoveSource.PONDERED)["Effort"])
        val midgameStatus = status.copy(depth = 6, confidence = 87, targetDepth = 8, empties = 30)
        assertEquals("Found while you were thinking", rows(MoveSource.PONDERED, midgameStatus)["Method"])
        assertEquals("Started while you were thinking", rows(MoveSource.PONDER_CONTINUED, midgameStatus)["Method"])
        assertEquals("Same search as before, answer reused", rows(MoveSource.REPEATED, midgameStatus)["Method"])
        assertEquals("Found while you were thinking", rows(MoveSource.PONDERED, null)["Method"])
        assertFalse(rows(MoveSource.PONDERED, null).containsKey("Depth"))
    }
}
