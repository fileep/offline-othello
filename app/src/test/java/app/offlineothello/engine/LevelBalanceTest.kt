package app.offlineothello.engine

import app.offlineothello.FakeEngine
import app.offlineothello.game.Bitboards
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.EngineReport
import app.offlineothello.ui.diagnosticRows
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * The levels' deliberate slips: big blunders on the weakest five levels only, and from level 6 small
 * slips that never hand over a corner. Then a short tournament with the real engine (built to
 * WebAssembly, see tools/wasm-engine) showing the tiers beating the ones below and sitting between
 * the reference opponents where tools/level-ladder.md puts them; LevelLadderTest plays the full
 * ladder. The real-engine checks are skipped if the engine is not built.
 */
class LevelBalanceTest {

    companion object {
        private var shared: WasmEngine? = null

        @JvmStatic
        @BeforeClass
        fun startEngine() {
            shared = WasmEngine.startOrNull()
        }

        @JvmStatic
        @AfterClass
        fun stopEngine() {
            shared?.close()
        }

        /** Tiers from Drowsy to Advanced, where the handicaps are, each a clear step above the last. */
        val TIER_STOPS = listOf(1, 3, 5, 8, 14, 20)

        /** Openings per match, each played once with each color. */
        const val OPENINGS = 6
    }

    private val slipOnly = MovePlan(random = false, nextLevel = false, variety = false, book = false, slip = true)

    // Forty empty squares, Black to move with eight moves along the sixth rank.
    private val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)

    /**
     * Black to move with b2 and g7, X-squares beside empty corners, and the safe c5 and d6: black d4
     * and e5, white c3, d5 and f6.
     */
    private val xSquaresOffered = Position(
        black = Squares.bit(Squares.of(3, 3)) or Squares.bit(Squares.of(4, 4)),
        white = Squares.bit(Squares.of(2, 2)) or Squares.bit(Squares.of(3, 4)) or Squares.bit(Squares.of(5, 5)),
        sideToMove = Disc.BLACK,
    )
    private val b2 = Squares.of(1, 1)
    private val g7 = Squares.of(6, 6)
    private val c5 = Squares.of(2, 4)
    private val d6 = Squares.of(3, 5)

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    /** An engine that scores [position]'s moves as given and every other position's moves alike, however it is asked. */
    private fun scoring(position: Position, scores: Map<Int, Int>) = FakeEngine().apply {
        val ranked = { asked: Position ->
            if (asked == position) {
                scores.map { (square, score) -> RankedMove(square, score) }.sortedByDescending { it.score }
            } else {
                asked.legalSquares().map { RankedMove(it, 0) }
            }
        }
        this.scores = ranked
        nearBest = ranked
    }

    /** As MovePicker judges it: an X- or C-square beside an empty corner, or a move that lets the opponent take a corner it could not before. */
    private fun risksCorner(position: Position, square: Int): Boolean {
        val corner = mapOf(9 to 0, 1 to 0, 8 to 0, 14 to 7, 6 to 7, 15 to 7, 49 to 56, 48 to 56, 57 to 56, 54 to 63, 55 to 63, 62 to 63)[square]
        if (corner != null && position.discAt(corner) == null) return true
        val before = Bitboards.legalMoves(position.opponent, position.player)
        return position.play(square).legalMoves() and before.inv() and corners != 0L
    }

    private val corners = Squares.bit(0) or Squares.bit(7) or Squares.bit(56) or Squares.bit(63)

    @Test
    fun theXSquarePositionOffersWhatItSays() {
        assertEquals(setOf(b2, g7, c5, d6), xSquaresOffered.legalSquares().toSet())
        assertTrue(risksCorner(xSquaresOffered, b2) && risksCorner(xSquaresOffered, g7))
        assertFalse(risksCorner(xSquaresOffered, c5) || risksCorner(xSquaresOffered, d6))
    }

    // ---------------------------------------------------------------- the weakest levels' blunders

    @Test
    fun aSlipIsClearlyWorseButComesFromTheMildestFewAndVaries() = runBlocking {
        val moves = midgame.legalSquares()
        // Losses of 0, 1, 2, 6, 8, 12, 20 and 30 discs, as a quick look sees them.
        val losses = listOf(0, 1, 2, 6, 8, 12, 20, 30)
        val engine = scoring(midgame, moves.zip(losses).associate { (square, lost) -> square to 10 - lost })
        val played = (1..200).map { seed ->
            val pick = MovePicker(engine, Random(seed)).pick(midgame, Difficulties.forStop(1), slipOnly)
            assertEquals(MoveSource.SLIP, pick.source)
            losses[moves.indexOf(pick.square)]
        }
        assertEquals("the three mildest clearly worse moves, each now and then", setOf(6, 8, 12), played.toSet())
        assertTrue(engine.scoreRequests.all { it.level == 3 })
    }

    @Test
    fun aWeakLevelsSlipCanHandOverACornerThatAQuickLookRatesOnlyThreeDiscsWorse() = runBlocking {
        // Everything else is within a disc of the best, so the X-square is the only slip.
        val inaccuracy = mapOf(b2 to 10 - 3, g7 to 10, c5 to 9, d6 to 9)
        val engine = scoring(xSquaresOffered, inaccuracy)
        repeat(20) { seed ->
            assertEquals(b2, MovePicker(engine, Random(seed)).pick(xSquaresOffered, Difficulties.forStop(3), slipOnly).square)
        }

        // A corner move a quick look thinks is nearly as good is no slip, and the level plays as usual.
        val nearlyAsGood = inaccuracy + (b2 to 9)
        val usual = MovePicker(scoring(xSquaresOffered, nearlyAsGood), Random(1)).pick(xSquaresOffered, Difficulties.forStop(3), slipOnly)
        assertEquals(MoveSource.SEARCH, usual.source)
    }

    @Test
    fun withNoClearlyWorseMoveTheLevelPlaysAsUsual() = runBlocking {
        for (stop in listOf(5, 10)) {
            val engine = scoring(midgame, midgame.legalSquares().associateWith { 4 })
            val pick = MovePicker(engine, Random(1)).pick(midgame, Difficulties.forStop(stop), slipOnly)
            assertEquals("level $stop", MoveSource.SEARCH, pick.source)
            assertEquals("level $stop", 2, engine.requests.size + engine.scoreRequests.size)
        }
    }

    // ---------------------------------------------------------------- the capped levels' small slips

    @Test
    fun aCappedSlipLosesAFewDiscsAtMostAndVaries() = runBlocking {
        val moves = midgame.legalSquares()
        val losses = listOf(0, 1, 2, 3, 5, 6, 8, 12)
        val engine = scoring(midgame, moves.zip(losses).associate { (square, lost) -> square to 10 - lost })
        for (stop in listOf(8, 14, 20, 23)) {
            val difficulty = Difficulties.forStop(stop)
            val played = (1..200).map { seed ->
                val pick = MovePicker(engine, Random(seed)).pick(midgame, difficulty, slipOnly)
                assertEquals(MoveSource.SLIP, pick.source)
                losses[moves.indexOf(pick.square)]
            }
            assertEquals("level $stop", losses.filter { it in 2..difficulty.slipMaxLoss }.toSet(), played.toSet())
            // Ranked ten deep, deeper than any capped level looks.
            assertEquals("level $stop", 10, engine.requests.last().second.level)
        }
    }

    @Test
    fun aCappedSlipNeverHandsTheOpponentACornerUnlessEveryMoveDoes() = runBlocking {
        // The X-squares lose a few discs, the safe moves next to nothing: there is no slip to make.
        val engine = scoring(xSquaresOffered, mapOf(b2 to 7, g7 to 6, c5 to 10, d6 to 9))
        repeat(20) { seed ->
            val pick = MovePicker(engine, Random(seed)).pick(xSquaresOffered, Difficulties.forStop(10), slipOnly)
            assertEquals(MoveSource.SEARCH, pick.source)
        }
        // With a safe move a few discs behind as well, that is the slip.
        val safeSlip = scoring(xSquaresOffered, mapOf(b2 to 7, g7 to 6, c5 to 10, d6 to 7))
        repeat(20) { seed ->
            assertEquals(d6, MovePicker(safeSlip, Random(seed)).pick(xSquaresOffered, Difficulties.forStop(10), slipOnly).square)
        }

        // Black d4 and e5 against white c3 and f6: b2 and g7 are the only moves, so one may be the slip.
        val onlyXSquares = Position(
            black = Squares.bit(Squares.of(3, 3)) or Squares.bit(Squares.of(4, 4)),
            white = Squares.bit(Squares.of(2, 2)) or Squares.bit(Squares.of(5, 5)),
            sideToMove = Disc.BLACK,
        )
        assertEquals(setOf(b2, g7), onlyXSquares.legalSquares().toSet())
        val pick = MovePicker(scoring(onlyXSquares, mapOf(b2 to 0, g7 to -3)), Random(1)).pick(onlyXSquares, Difficulties.forStop(10), slipOnly)
        assertEquals(MoveSource.SLIP, pick.source)
        assertEquals(g7, pick.square)
    }

    @Test
    fun withEveryMoveBesideACornerACappedSlipStillNeverHandsOneOverAtOnce() = runBlocking {
        // White to move, from a level 10 game: b2 and g7 are X-squares beside empty corners, and g8 is a
        // C-square that gives nothing away at once.
        val besideCorners = Position(black = 0x0020C1E1FDFBADFEL, white = 0x001A1E1E02045000L, sideToMove = Disc.WHITE)
        val g8 = Squares.of(6, 7)
        assertEquals(setOf(b2, g7, g8), besideCorners.legalSquares().toSet())
        assertTrue(besideCorners.legalSquares().all { risksCorner(besideCorners, it) })

        val engine = scoring(besideCorners, mapOf(g7 to 10, b2 to 7, g8 to 7))
        repeat(20) { seed ->
            assertEquals(g8, MovePicker(engine, Random(seed)).pick(besideCorners, Difficulties.forStop(10), slipOnly).square)
        }
        // With g8 the best move, the X-squares are no slip to make.
        val bestIsSafe = scoring(besideCorners, mapOf(g8 to 10, b2 to 7, g7 to 7))
        assertEquals(MoveSource.SEARCH, MovePicker(bestIsSafe, Random(1)).pick(besideCorners, Difficulties.forStop(10), slipOnly).source)
    }

    @Test
    fun randomAndVarietyMovesKeepCornersButTheBestMoveIsNeverHeldBack() = runBlocking {
        val careful = Difficulties.forStop(10)
        val randomOnly = MovePlan(random = true, nextLevel = false, variety = false, book = false)
        val random = (1..100).map { MovePicker(FakeEngine(), Random(it)).pick(xSquaresOffered, careful, randomOnly).square }
        assertEquals(setOf(c5, d6), random.toSet())

        // The best move is an X-square here, and stays a choice; the other X-square never is.
        val engine = scoring(xSquaresOffered, mapOf(b2 to 10, g7 to 9, c5 to 8, d6 to 7))
        val varietyOnly = MovePlan(random = false, nextLevel = false, variety = true, book = false)
        val varied = (1..100).map { MovePicker(engine, Random(it)).pick(xSquaresOffered, careful, varietyOnly) }
        assertTrue(varied.all { it.source == MoveSource.NEAR_BEST })
        assertEquals(setOf(b2, c5, d6), varied.map { it.square }.toSet())

        // The weakest levels' random moves are any move at all.
        val reckless = (1..100).map { MovePicker(FakeEngine(), Random(it)).pick(xSquaresOffered, Difficulties.forStop(1), randomOnly).square }
        assertEquals(setOf(b2, g7, c5, d6), reckless.toSet())
    }

    @Test
    fun aSlipSaysWhatItIsAndShowsNoSearch() {
        val rows = diagnosticRows(EngineReport(status = null, source = MoveSource.SLIP, played = 19))
        assertEquals(listOf("Method" to "Deliberate slip (level handicap)"), rows)
    }

    @Test
    fun slipsAndRandomMovesAreSharesOfAllMovesAndNeverOverlap() {
        for (stop in listOf(1, 2, 3, 5, 7, 8, 10, 14, 20, 23)) {
            val difficulty = Difficulties.forStop(stop)
            val picker = MovePicker(FakeEngine(), Random(stop))
            val plans = List(20_000) { picker.rollPlan(difficulty) }
            assertFalse("stop $stop", plans.any { it.random && it.slip })
            val random = plans.count { it.random } / 200.0
            val slips = plans.count { it.slip } / 200.0
            assertEquals("stop $stop random", difficulty.randomPercent.toDouble(), random, 1.0)
            assertEquals("stop $stop slips", difficulty.slipPercent.toDouble(), slips, 1.0)
        }
    }

    @Test
    fun onlyTheWeakestSevenLevelsBlunderAndTheRestSlipLessAsTheyRise() {
        for (difficulty in Difficulties.all) {
            val stop = "level ${difficulty.stop}"
            assertEquals(stop, difficulty.stop <= 7, !difficulty.protectsCorners)
            assertEquals(stop, difficulty.stop <= 7, difficulty.slipMaxLoss == Difficulties.UNCAPPED)
            assertEquals(stop, difficulty.stop <= 7, difficulty.randomPercent > 0)
            if (difficulty.protectsCorners) assertTrue(stop, difficulty.slipMaxLoss in 2..MoveQuality.BLUNDER_DISCS - 1)
        }
        for ((lower, higher) in Difficulties.all.filter { it.protectsCorners }.zipWithNext()) {
            assertTrue("level ${higher.stop}", higher.slipPercent <= lower.slipPercent)
            assertTrue("level ${higher.stop}", higher.slipMaxLoss <= lower.slipMaxLoss)
        }
        // Every level a human can match slips now and then, and the superhuman ones never do.
        assertTrue(Difficulties.all.filter { it.stop in 8..27 }.all { it.slipPercent > 0 })
        assertTrue(Difficulties.all.filter { it.stop >= 28 }.all { it.slipPercent == 0 })
        // Drowsy never searches: every move is random or a slip.
        assertEquals(100, Difficulties.forStop(1).randomPercent + Difficulties.forStop(1).slipPercent)
    }

    // ---------------------------------------------------------------- with the real engine

    /** Positions from random play with at least three moves, Black or White to move. */
    private fun randomPositions(count: Int, seed: Int): List<Position> {
        val random = Random(seed)
        val found = mutableListOf<Position>()
        while (found.size < count) {
            var position = Position.START
            val stopAt = 14 + random.nextInt(32)
            while (!position.isGameOver && empties(position) > stopAt) {
                position = if (position.mustPass) position.pass() else position.play(position.legalSquares().random(random))
            }
            if (!position.isGameOver && !position.mustPass && position.legalSquares().size >= 3) found += position
        }
        return found
    }

    /** The slips [stop] makes in [positions], each with the discs a deeper search says it lost. */
    private suspend fun slipsJudged(engine: WasmEngine, stop: Int, positions: List<Position>): List<Pair<Position, Pick>> =
        positions.mapIndexedNotNull { seed, position ->
            val pick = MovePicker(PhoneRanking(engine), Random(seed)).pick(position, Difficulties.forStop(stop), slipOnly)
            if (pick.source == MoveSource.SLIP) position to pick else null
        }

    private suspend fun lost(engine: WasmEngine, position: Position, square: Int): Int =
        engine.reviewMove(position, Difficulties.analysisLimits(), square)!!.withSymmetricMovesEqual(position, square).discsLost

    @Test
    fun theRealEnginesWeakSlipsAreRealMistakes() = runBlocking {
        val engine = shared
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        val slips = slipsJudged(engine!!, 3, randomPositions(30, seed = 2))
        val losses = slips.map { (position, pick) -> lost(engine, position, pick.square) }
        assertTrue("slips found: ${slips.size}", slips.size >= 15)
        val average = losses.average()
        assertTrue("a slip loses $average discs on average", average >= MoveQuality.MISTAKE_DISCS)
        println("Novice slips: ${slips.size}, ${"%.1f".format(average)} discs lost on average, worst ${losses.max()}")
    }

    @Test
    fun theRealEnginesCappedSlipsAreSmallAndNeverGiveACornerAway() = runBlocking {
        val engine = shared
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        val positions = randomPositions(30, seed = 5)
        for (stop in listOf(8, 20)) {
            val cap = Difficulties.forStop(stop).slipMaxLoss
            val slips = slipsJudged(engine!!, stop, positions)
            for ((position, pick) in slips) {
                val everyMoveDoes = position.legalSquares().all { risksCorner(position, it) }
                assertTrue("level $stop risked a corner in $position", everyMoveDoes || !risksCorner(position, pick.square))
            }
            val losses = slips.map { (position, pick) -> lost(engine, position, pick.square) }
            assertTrue("level $stop slips found: ${slips.size}", slips.size >= 15)
            val average = losses.average()
            println("Level $stop slips: ${slips.size}, ${"%.1f".format(average)} discs lost on average, worst ${losses.max()}, cap $cap")
            // Judged by a deeper search than the level's own look, a slip still costs about what the cap allows.
            assertTrue("level $stop slips lose $average discs on average", average in 1.0..cap.toDouble())
            assertTrue("level $stop: $losses", losses.count { it >= MoveQuality.BLUNDER_DISCS } <= slips.size / 10)
        }
    }

    // ---------------------------------------------------------------- tournament

    /** A beginner's rule of thumb: corners first, never next to one, edges are good, flip the most. */
    private val ruleOfThumb = Contender("Rule of thumb") { engine, _ ->
        val picker = MovePicker(engine, Random(0))
        Player { position -> picker.fallbackMove(position) }
    }

    @Test
    fun eachTierBeatsTheOneBelowAndTheMiddleSitsAmongTheReferencePlayers() {
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", shared != null)
        val openings = Tournament.openings(OPENINGS, plies = 4, seed = 7)
        val games = 2 * OPENINGS
        val pairings = TIER_STOPS.zipWithNext { lower, higher -> Contenders.level(higher) to Contenders.level(lower) } +
            listOf(1, 2).map { ruleOfThumb to Contenders.level(it) } +
            listOf(
                Contenders.level(10) to Contenders.positional,
                Contenders.edax(4) to Contenders.level(10),
            )
        // Every game from an empty hash table, so the results are the same every run.
        val results = Tournament(workers = 3, newEngine = { checkNotNull(WasmEngine.startOrNull()) }, freshHash = true).use {
            it.play(pairings, openings)
        }
        val lines = pairings.map { (first, second) ->
            val (points, played) = Tournament.score(results, first.name, second.name)
            assertEquals(games, played)
            Triple(first.name, second.name, points)
        }
        val report = lines.joinToString("\n") { (first, second, points) -> "$first vs $second: $points of $games" }
        for ((_, _, points) in lines) assertTrue(report, points > games * 0.6)
        println(report)
    }
}
