package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real book asset, read on the JVM. */
class AssetOpeningBookTest {

    private val book = shared

    private fun ply(position: Position): Int = position.blackCount + position.whiteCount - 4

    /** Plays random book moves from the start until the book runs out, returning every position it answered. */
    private fun bookLine(random: Random): List<Position> {
        val line = ArrayList<Position>()
        var position = Position.START
        while (true) {
            val moves = book.moves(position) ?: break
            line += position
            position = position.play(moves[random.nextInt(moves.size)].square)
            if (position.isGameOver) break
            if (position.mustPass) position = position.pass()
        }
        return line
    }

    private fun bookPositions(lines: Int, seed: Int): List<Position> {
        val random = Random(seed)
        return List(lines) { bookLine(random) }.flatten()
    }

    private fun image(square: Int, symmetry: Int): Int =
        Bitboards.transform(Squares.bit(square), symmetry).countTrailingZeroBits()

    private fun transformed(position: Position, symmetry: Int) = Position(
        black = Bitboards.transform(position.black, symmetry),
        white = Bitboards.transform(position.white, symmetry),
        sideToMove = position.sideToMove,
    )

    @Test
    fun theAssetHoldsTheConvertedBook() {
        assertTrue(book.plies in 20..60)
        assertEquals(2, book.maxLoss)
        assertTrue(book.size > 100_000)
    }

    @Test
    fun theStartPositionHasTheFourOpeningMovesAtEqualScores() {
        val moves = checkNotNull(book.moves(Position.START))
        assertEquals(listOf("d3", "c4", "f5", "e6"), moves.map { Squares.name(it.square) })
        assertEquals(1, moves.map { it.score }.distinct().size)
        assertTrue(abs(moves.first().score) <= 2)
    }

    @Test
    fun randomBookLinesStayLegal() {
        val random = Random(1)
        val lengths = List(300) {
            val line = bookLine(random)
            for (position in line) {
                val moves = checkNotNull(book.moves(position))
                val squares = moves.map { it.square }
                assertTrue(moves.isNotEmpty())
                assertEquals(squares.distinct(), squares)
                assertTrue(squares.all(position::isLegal))
                assertEquals(moves.sortedByDescending { it.score }, moves)
                assertTrue(moves.all { it.score in -64..64 && it.score >= moves.first().score - book.maxLoss })
                assertTrue(ply(position) < book.plies)
            }
            line.size
        }
        // A line can end early at a position the book has no moves for, but some reach the last ply.
        assertEquals(book.plies, lengths.max())
    }

    @Test
    fun everyMirrorImageGetsTheSameMovesMirrored() {
        val positions = bookPositions(lines = 60, seed = 2)
        assertTrue(positions.size > 1_000)
        for (position in positions) {
            val moves = checkNotNull(book.moves(position))
            for (symmetry in 1 until Bitboards.SYMMETRIES) {
                val expected = moves.map { it.copy(square = image(it.square, symmetry)) }
                    .sortedWith(compareByDescending<RankedMove> { it.score }.thenBy { it.square })
                assertEquals(expected, book.moves(transformed(position, symmetry)))
            }
        }
    }

    @Test
    fun movesAgreeWithTheBookValueOfWhereTheyLead() {
        var checked = 0
        for (position in bookPositions(lines = 60, seed = 3)) {
            val moves = checkNotNull(book.moves(position))
            for (move in moves) {
                val after = position.play(move.square)
                if (after.isGameOver) continue
                // After a pass the same side moves again, so its score keeps its sign.
                val (next, sign) = if (after.mustPass) after.pass() to 1 else after to -1
                val reply = book.moves(next)?.first() ?: continue
                assertEquals(move.score, sign * reply.score)
                checked++
            }
            // Moves to mirror images of one position are the same move, so they score the same.
            val scoresByResult = moves.groupBy({ position.play(it.square).symmetryKey() }, { it.score })
            assertTrue(scoresByResult.values.all { it.distinct().size == 1 })
        }
        assertTrue(checked > 1_000)
    }

    @Test
    fun positionsOutsideTheBookAreNull() {
        val random = Random(4)
        var position = Position.START
        while (ply(position) < book.plies && !position.isGameOver) {
            position = if (position.mustPass) position.pass() else position.legalSquares().random(random).let(position::play)
        }
        assertNull(book.moves(position))

        val discOnA1 = Position.START.copy(black = Position.START.black or Squares.bit(0))
        assertNull(book.moves(discOnA1))

        // Every square black except an empty a1 and a white b1, so white has to pass.
        val whiteMustPass = Position(
            black = (Squares.bit(0) or Squares.bit(1)).inv(),
            white = Squares.bit(1),
            sideToMove = Disc.WHITE,
        )
        assertTrue(whiteMustPass.mustPass)
        assertNull(book.moves(whiteMustPass))
    }

    @Test
    fun aStoredMoveThatIsIllegalMeansTheHashCollided() {
        val start = Position.START
        val key = AssetOpeningBook.hash(start.player, start.opponent)
        val legal = AssetOpeningBook(fakeBook(key, listOf(19 to 0)))
        assertEquals(listOf(RankedMove(19, 0)), legal.moves(start))
        val collided = AssetOpeningBook(fakeBook(key, listOf(19 to 0, 0 to -1)))
        assertNull(collided.moves(start))
    }

    @Test
    fun theHashMatchesTheConverter() {
        // Values printed by tools/opening-book/convert_book.py's key_hash.
        assertEquals(-972_091_869_234_291_113L, AssetOpeningBook.hash(1L, 2L))
        assertEquals(2_604_765_207_983_582_202L, AssetOpeningBook.hash(Position.START.player, Position.START.opponent))
    }

    @Test
    fun malformedBooksAreRejected() {
        val bytes = assetFile.readBytes()
        assertThrows(IllegalArgumentException::class.java) {
            AssetOpeningBook(ByteBuffer.wrap(bytes, 0, bytes.size - 1))
        }
        val badMagic = bytes.copyOf().also { it[0] = 'X'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) { AssetOpeningBook(ByteBuffer.wrap(badMagic)) }
        val badVersion = bytes.copyOf().also { it[4] = 9 }
        assertThrows(IllegalArgumentException::class.java) { AssetOpeningBook(ByteBuffer.wrap(badVersion)) }
        assertThrows(IllegalArgumentException::class.java) { AssetOpeningBook(ByteBuffer.wrap(ByteArray(3))) }
    }

    @Test
    fun aStreamReadsTheSameBook() {
        val fromStream = assetFile.inputStream().use(AssetOpeningBook::read)
        assertEquals(book.size, fromStream.size)
        for (position in bookPositions(lines = 10, seed = 5)) {
            assertNotNull(fromStream.moves(position))
            assertEquals(book.moves(position), fromStream.moves(position))
        }
    }

    private fun fakeBook(key: Long, moves: List<Pair<Int, Int>>): ByteBuffer {
        val buffer = ByteBuffer.allocate(16 + 8 + 8 + 2 * moves.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("FFBK".toByteArray()).put(1).put(29).put(2).put(0).putInt(1).putInt(moves.size)
        buffer.putLong(key).putInt(0).putInt(moves.size)
        for ((square, score) in moves) buffer.put(square.toByte()).put(score.toByte())
        buffer.flip()
        return buffer
    }

    companion object {
        private val assetFile: File by lazy {
            generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "app/src/main/assets/${AssetOpeningBook.ASSET}") }
                .first { it.exists() }
        }

        private val shared: AssetOpeningBook by lazy { AssetOpeningBook(ByteBuffer.wrap(assetFile.readBytes())) }
    }
}
