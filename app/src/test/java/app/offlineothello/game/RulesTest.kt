package app.offlineothello.game

import app.offlineothello.FakeEngine
import app.offlineothello.engine.MoveCache
import app.offlineothello.engine.MovePicker
import app.offlineothello.engine.RankedMove
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {

    private fun perft(position: Position, depth: Int): Long {
        if (depth == 0) return 1L
        if (position.isGameOver) return 1L
        if (position.mustPass) return perft(position.pass(), depth - 1)
        return position.legalSquares().sumOf { perft(position.play(it), depth - 1) }
    }

    private fun square(name: String): Int = Squares.of(name[0] - 'a', name[1] - '1')

    // Every square black except an empty a1 and a white b1.
    private val oneMoveLeft = Position(
        black = (Squares.bit(0) or Squares.bit(1)).inv(),
        white = Squares.bit(1),
        sideToMove = Disc.BLACK,
    )

    @Test
    fun perftMatchesKnownCounts() {
        val expected = listOf(4L, 12L, 56L, 244L, 1396L, 8200L)
        expected.forEachIndexed { index, nodes ->
            assertEquals(nodes, perft(Position.START, index + 1))
        }
    }

    @Test
    fun startPositionHasFourLegalMoves() {
        val names = Position.START.legalSquares().map(Squares::name).toSet()
        assertEquals(setOf("d3", "c4", "f5", "e6"), names)
    }

    @Test
    fun squareNamingMatchesBitIndex() {
        assertEquals(0, square("a1"))
        assertEquals(63, square("h8"))
        assertEquals("a1", Squares.name(0))
        assertEquals("h8", Squares.name(63))
        assertEquals("d3", Squares.name(19))
    }

    @Test
    fun playingFlipsTheTrappedDiscAndSwapsSides() {
        val after = Position.START.play(square("d3"))
        assertEquals(4, after.blackCount)
        assertEquals(1, after.whiteCount)
        assertEquals(Disc.WHITE, after.sideToMove)
        assertEquals(Disc.BLACK, after.discAt(square("d4")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun illegalMoveIsRejected() {
        Position.START.play(square("a1"))
    }

    @Test
    fun flipsWorkInEveryDirection() {
        val centre = Squares.of(3, 3)
        var white = 0L
        var black = 0L
        for (fileStep in -1..1) {
            for (rankStep in -1..1) {
                if (fileStep == 0 && rankStep == 0) continue
                white = white or Squares.bit(Squares.of(3 + fileStep, 3 + rankStep))
                black = black or Squares.bit(Squares.of(3 + 2 * fileStep, 3 + 2 * rankStep))
            }
        }
        val position = Position(black, white, Disc.BLACK)
        assertEquals(8, position.flips(centre).countOneBits())
    }

    @Test
    fun linesDoNotWrapAroundTheBoardEdge() {
        // h1 white and a2 black are adjacent bits but not adjacent squares.
        val position = Position(
            black = Squares.bit(square("a2")),
            white = Squares.bit(square("h1")),
            sideToMove = Disc.BLACK,
        )
        assertFalse(position.isLegal(square("g1")))
    }

    @Test
    fun mustPassWhenOnlyTheOpponentCanMove() {
        val position = oneMoveLeft.pass()
        assertEquals(Disc.WHITE, position.sideToMove)
        assertTrue(position.mustPass)
        assertFalse(position.isGameOver)
    }

    @Test
    fun gameEndsWhenNeitherSideCanMove() {
        val finished = oneMoveLeft.play(0)
        assertTrue(finished.isGameOver)
        assertFalse(finished.mustPass)
        assertEquals(64, finished.blackCount)
        assertEquals(0, finished.whiteCount)
    }

    @Test
    fun setupValidationRejectsDeadPositions() {
        assertNull(Position.START.setupError())
        assertTrue(Position(0L, 0L, Disc.BLACK).setupError() != null)
        assertTrue(Position(-1L, 0L, Disc.BLACK).setupError() != null)
    }

    @Test
    fun undoRemovesAiReplyAndHumanMove() {
        val game = Game(Position.START).play(square("d3")).play(square("c3"))
        assertEquals(Game(Position.START), game.undoToHumanTurn(Disc.BLACK))
    }

    @Test
    fun undoWhileAiIsThinkingRemovesOnlyHumanMove() {
        val game = Game(Position.START).play(square("d3"))
        assertEquals(Game(Position.START), game.undoToHumanTurn(Disc.BLACK))
    }

    @Test
    fun undoIsUnavailableBeforeTheHumanHasMoved() {
        val game = Game(Position.START).play(square("d3"))
        assertFalse(game.canUndo(Disc.WHITE))
        assertNull(game.undoToHumanTurn(Disc.WHITE))
    }

    @Test
    fun undoSkipsOverPasses() {
        val game = Game(oneMoveLeft.pass()).pass().play(0)
        val rewound = game.undoToHumanTurn(Disc.BLACK)
        assertEquals(oneMoveLeft, rewound?.position)
        assertEquals(1, rewound?.history?.size)
    }

    @Test
    fun resultIsFromTheHumansPointOfView() {
        val finished = Game(oneMoveLeft).play(0)
        assertEquals(Outcome.WIN, finished.resultFor(Disc.BLACK).outcome)
        assertEquals(Outcome.LOSS, finished.resultFor(Disc.WHITE).outcome)
    }

    @Test
    fun evenCountIsADraw() {
        val row = 0xFFL
        val position = Position(row, row shl 8, Disc.BLACK)
        val tied = Position(position.black or (row shl 16), position.white or (row shl 24), Disc.BLACK)
        assertEquals(Outcome.DRAW, Game(tied).resultFor(Disc.BLACK).outcome)
    }

    @Test
    fun difficultyScaleCoversThirtyLevelsInOrder() {
        assertEquals((1..30).toList(), Difficulties.all.map { it.stop })
        assertEquals(100, Difficulties.forStop(1).randomPercent + Difficulties.forStop(1).slipPercent)
        assertEquals(30, Difficulties.forStop(30).level)
        assertEquals(0, Difficulties.forStop(30).nextLevelPercent)
        assertEquals(Difficulties.forStop(30), Difficulties.forStop(999))
        assertEquals(Difficulties.forStop(1), Difficulties.forStop(-5))
        assertEquals("Casual", Difficulties.forStop(Difficulties.DEFAULT_STOP).name)
    }

    @Test
    fun everyStopIsStrongerThanTheOneBelow() {
        for ((lower, higher) in Difficulties.all.zipWithNext()) {
            val lowerDepth = lower.level * 100 + lower.nextLevelPercent
            val higherDepth = higher.level * 100 + higher.nextLevelPercent
            val stop = "Stop ${higher.stop}"
            assertTrue(stop, higher.randomPercent <= lower.randomPercent)
            // Slips only grow more frequent where they stop being blunders and become small.
            val slipsCapped = lower.slipMaxLoss == Difficulties.UNCAPPED && higher.slipMaxLoss != Difficulties.UNCAPPED
            assertTrue(stop, higher.slipPercent <= lower.slipPercent || slipsCapped)
            assertTrue(stop, higher.slipMaxLoss <= lower.slipMaxLoss)
            assertTrue(stop, higherDepth >= lowerDepth)
            val lowerHandicap = lower.randomPercent + lower.slipPercent
            assertTrue(stop, higher.randomPercent + higher.slipPercent < lowerHandicap || higherDepth > lowerDepth || slipsCapped)
            assertTrue(stop, higher.threads >= lower.threads)
            assertTrue(stop, higher.hashBits >= lower.hashBits)
            assertTrue(stop, higher.nodes >= lower.nodes)
            assertTrue(stop, higher.referenceMs >= lower.referenceMs)
            assertTrue(stop, higher.varietyDiscs <= lower.varietyDiscs)
            assertTrue(stop, higher.varietyMinEmpties >= lower.varietyMinEmpties)
        }
    }

    @Test
    fun mistakesTurnFromRandomIntoNearBestAsLevelsRise() {
        for (difficulty in Difficulties.all) {
            val stop = "Stop ${difficulty.stop}"
            assertEquals(stop, difficulty.stop >= 8, difficulty.varietyPercent > 0)
            assertEquals(stop, difficulty.stop < 8, difficulty.randomPercent > 0)
        }
    }

    @Test
    fun varietyOnlyPlaysMovesNearTheBest() = runBlocking {
        val engine = FakeEngine()
        // Forty empty squares, with black able to play anywhere along the sixth rank.
        val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)
        val (searched, near, nearer) = midgame.legalSquares()
        engine.nearBest = { listOf(RankedMove(nearer, 2), RankedMove(near, 0)) }
        val picker = MovePicker(engine, Random(1))
        val played = List(200) { picker.pick(midgame, Difficulties.forStop(28)).square }
        assertEquals(setOf(searched, near, nearer), played.toSet())
    }

    @Test
    fun theHighestLevelsOnlyVaryInTheOpening() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        val top = Difficulties.forStop(30)
        // Forty empty squares, with black able to play anywhere along the sixth rank.
        val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)

        repeat(100) { picker.pick(midgame, top) }
        assertEquals(0, engine.nearBestCalls)

        repeat(100) { picker.pick(Position.START, top) }
        assertTrue(engine.nearBestCalls in 30..70)
    }

    @Test
    fun rankingStaysShallowOnTheHighestLevels() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        repeat(50) { picker.pick(Position.START, Difficulties.forStop(30)) }
        assertEquals(setOf(16, 30), engine.requests.map { it.second.level }.toSet())
    }

    @Test
    fun inBetweenStopsMixTheTwoNearestSearchDepths() = runBlocking {
        val engine = FakeEngine()
        // Remembering nothing, so every pick searches and shows the depth it chose.
        val picker = MovePicker(engine, Random(1), cache = MoveCache(capacity = 0))
        // Stop 23 searches level 5, and level 6 on 40% of its moves. Its slips would rank at level 6 too.
        val stop = Difficulties.forStop(23).copy(slipPercent = 0)
        repeat(300) { picker.pick(Position.START, stop) }
        val levels = engine.requests.map { it.second.level }
        assertEquals(setOf(5, 6), levels.toSet())
        assertTrue(levels.count { it == 6 } in 90..150)
    }

    @Test
    fun everyLevelSearchesAFixedBudgetWithOnlyAGenerousTimeCap() {
        for (difficulty in Difficulties.all) {
            val limits = difficulty.limits()
            assertEquals(difficulty.nodes, limits.nodes)
            assertEquals(Difficulties.SAFETY_TIME_MS, limits.timeMs)
            assertEquals(limits.copy(level = limits.level + 1), difficulty.limits(useNextLevel = true))
            assertTrue("stop ${difficulty.stop}", difficulty.nodes > 0L)
        }
        val hardest = Difficulties.forStop(30)
        assertEquals(6, hardest.threads)
        assertEquals("the hardest move takes up to two minutes on the reference phone", 120_000L, hardest.referenceMs)
        // The safety cap is far beyond the hardest budget on the reference phone.
        assertTrue(Difficulties.SAFETY_TIME_MS >= 5 * hardest.referenceMs)
    }

    @Test
    fun theLowerTiersKeepTheirTimesOnTheReferencePhone() {
        val listed = mapOf(1 to 100L, 3 to 500L, 8 to 500L, 14 to 1_000L, 20 to 1_200L, 23 to 1_700L, 25 to 2_200L, 27 to 2_500L, 28 to 3_000L, 29 to 6_000L)
        for ((stop, ms) in listed) {
            val difficulty = Difficulties.forStop(stop)
            assertEquals("stop $stop", ms, difficulty.referenceMs)
            assertEquals("stop $stop", ms * ReferencePhone.nodesPerMs(difficulty.threads), difficulty.nodes)
        }
    }

    @Test
    fun easyLevelsAreHeldByTheirDepthAndHardOnesByTheirBudget() {
        assertTrue(Difficulties.forStop(5).worstNodes < Difficulties.forStop(5).nodes)
        assertEquals(Difficulties.forStop(30).nodes, Difficulties.forStop(30).worstNodes)
        for ((lower, higher) in Difficulties.all.zipWithNext()) {
            assertTrue("stop ${higher.stop}", higher.worstNodes >= lower.worstNodes)
        }
    }
}
