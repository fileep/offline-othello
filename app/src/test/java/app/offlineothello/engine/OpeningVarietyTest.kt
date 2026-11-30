package app.offlineothello.engine

import app.offlineothello.FakeEngine
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import app.offlineothello.ui.EngineReport
import app.offlineothello.ui.diagnosticRows
import java.io.File
import kotlin.math.abs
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
 * Equal moves take turns instead of the lowest square always winning: an opening search sees the
 * board through a random symmetry, and equal book moves are picked between at random. The dice are
 * the picker's seeded random, so a seed always plays the same game.
 */
class OpeningVarietyTest {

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
    }

    private val searchOnly = MovePlan(random = false, nextLevel = false, variety = false, book = false)
    private val firstMoves = setOf(Squares.of(3, 2), Squares.of(2, 3), Squares.of(5, 4), Squares.of(4, 5))

    // Forty empty squares, Black to move with eight moves along the sixth rank.
    private val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)

    private fun status(move: Int, line: List<Int>) = SearchStatus(
        running = false, depth = 5, confidence = 100, score = 1, move = move, nodes = 1_000L, timeMs = 10L,
        empties = 60, threads = 1, hashBits = 16, targetDepth = 5, targetConfidence = 100, line = line,
    )

    /** Whether every move of [line] can be played in turn from [position]. */
    private fun playsOut(position: Position, line: List<Int>): Boolean {
        var walk = position
        for (move in line) {
            if (!walk.isLegal(move)) return false
            walk = walk.play(move)
        }
        return true
    }

    /** Plays the lowest square of the board it is shown, and reports that move and the lowest reply. */
    private fun lowestSquareEngine() = FakeEngine().apply {
        answer = { shown ->
            val move = shown.legalSquares().first()
            status = status(move, listOf(move, shown.play(move).legalSquares().first()))
            move
        }
    }

    @Test
    fun theFourFirstMovesComeFromTheBoardsEightSymmetries() = runBlocking {
        val engine = lowestSquareEngine()
        val picker = MovePicker(engine, Random(1))
        val played = (0 until 8).map { symmetry -> picker.pick(Position.START, Difficulties.forStop(13), searchOnly.copy(symmetry = symmetry)) }
        assertEquals(firstMoves, played.map { it.square }.toSet())
        assertTrue("each twice", played.groupingBy { it.square }.eachCount().values.all { it == 2 })
        assertTrue(played.all { it.source == MoveSource.SEARCH })
        // The engine itself only ever sees an untouched board.
        assertTrue(engine.requests.all { it.second.symmetry == 0 })
    }

    @Test
    fun aTurnedSearchIsToldInTheRealBoardsSquares() = runBlocking {
        val engine = lowestSquareEngine()
        val opening = Position.START.play(Squares.of(5, 4))
        for (symmetry in 0 until 8) {
            val picker = MovePicker(engine, Random(1))
            val pick = picker.pick(opening, Difficulties.forStop(13), searchOnly.copy(symmetry = symmetry))
            val status = pick.status!!
            assertEquals(pick.square, status.move)
            assertEquals(pick.square, status.line.first())
            assertTrue("symmetry $symmetry: ${status.line}", playsOut(opening, status.line))
            // What the engine reports while it thinks reads the same way.
            assertEquals(status, picker.searchStatus())
            // Asked again the same way, the answer is remembered.
            assertEquals(MoveSource.REPEATED, picker.pick(opening, Difficulties.forStop(13), searchOnly.copy(symmetry = symmetry)).source)
        }
    }

    @Test
    fun pastTheOpeningTheBoardIsSearchedAsItIs() = runBlocking {
        val engine = lowestSquareEngine()
        val pick = MovePicker(engine, Random(1)).pick(midgame, Difficulties.forStop(13), searchOnly.copy(symmetry = 5))
        assertEquals(midgame, engine.requests.single().first)
        assertEquals(midgame.legalSquares().first(), pick.square)
        assertEquals(Difficulties.forStop(13).limits(), MovePicker(engine, Random(1)).searchLimits(midgame, Difficulties.forStop(13), searchOnly.copy(symmetry = 5)))
    }

    @Test
    fun theSeedDecidesTheSymmetryAndEveryOneComesUp() {
        val difficulty = Difficulties.forStop(13)
        val first = MovePicker(FakeEngine(), Random(3))
        val second = MovePicker(FakeEngine(), Random(3))
        assertEquals(List(50) { first.rollPlan(difficulty) }, List(50) { second.rollPlan(difficulty) })
        val counts = List(8_000) { first.rollPlan(difficulty).symmetry }.groupingBy { it }.eachCount()
        assertEquals((0 until 8).toSet(), counts.keys)
        assertTrue("$counts", counts.values.all { it in 850..1150 })
    }

    @Test
    fun equalBookMovesTakeTurnsAndStillSayBook() = runBlocking {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/${AssetOpeningBook.ASSET}") }
            .firstOrNull { it.exists() }
        assumeTrue("The opening book asset is missing", file != null)
        val book = file!!.inputStream().use { AssetOpeningBook.read(it) }
        val picker = MovePicker(FakeEngine(), Random(4), book)
        val bookOnly = searchOnly.copy(book = true)
        val picks = List(200) { picker.pick(Position.START, Difficulties.forStop(30), bookOnly) }
        assertTrue(picks.all { it.source == MoveSource.BOOK && it.bookBest?.square == it.square })
        val counts = picks.groupingBy { it.square }.eachCount()
        assertEquals(firstMoves, counts.keys)
        assertTrue("$counts", counts.values.all { it >= 30 })
        val rows = diagnosticRows(EngineReport(null, picks.first().source, picks.first().square, picks.first().bookBest)).toMap()
        assertEquals("Opening book", rows["Method"])
        assertFalse(rows.getValue("Best"), "variety" in rows.getValue("Best"))
    }

    @Test
    fun theRealEngineVariesItsFirstMovesAndATurnedSearchIsAsGood() = runBlocking {
        val engine = shared
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        val difficulty = Difficulties.forStop(13)
        val picker = MovePicker(engine!!, Random(1))
        val first = (0 until 8).map { picker.pick(Position.START, difficulty, searchOnly.copy(symmetry = it)) }
        assertEquals(firstMoves, first.map { it.square }.toSet())
        assertTrue(first.all { playsOut(Position.START, it.status!!.line) })

        // Openings a few moves in: each image's choice, judged by a deeper search, against the untouched board's.
        val judge = SearchLimits(level = 10, threads = 1, hashBits = 20, timeMs = 60_000L)
        val openings = Tournament.openings(6, plies = 6, seed = 11)
        var plain = 0.0
        var turned = 0.0
        var varied = 0
        for (opening in openings) {
            var position = Position.START
            for (move in opening) position = position.play(move)
            val choices = (0 until 8).map { symmetry -> picker.pick(position, difficulty, searchOnly.copy(symmetry = symmetry)).square }
            if (choices.toSet().size > 1) varied++
            val lost = choices.map { square ->
                engine.reviewMove(position, judge, square)!!.withSymmetricMovesEqual(position, square).discsLost
            }
            plain += lost.first()
            turned += lost.drop(1).average()
        }
        println("Opening choices: identity loses ${plain / openings.size}, turned ${turned / openings.size} on average; $varied of ${openings.size} varied")
        assertTrue("identity ${plain / openings.size}, turned ${turned / openings.size}", abs(plain - turned) / openings.size <= 1.0)
    }
}
