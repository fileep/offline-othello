package app.offlineothello.engine

import android.content.Context
import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel

/**
 * The opening book in assets/book.dat, made from Egaroucid's book by tools/opening-book/convert_book.py.
 *
 * Each position is stored once for all its rotations and reflections, under a 64-bit hash of its
 * canonical form, with the moves scoring within [maxLoss] discs of the best. The hash is all that
 * is stored of the position, so a stored move that is illegal in the position asked about marks a
 * hash collision, and that position counts as not in the book.
 */
class AssetOpeningBook(buffer: ByteBuffer) : OpeningBook {

    /** The book holds positions from the first [plies] moves of a game. */
    val plies: Int
    val maxLoss: Int
    val size: Int

    private val moveCount: Int
    private val keys: LongBuffer
    private val starts: IntBuffer
    private val moves: ByteBuffer

    init {
        val data = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        require(data.remaining() >= HEADER_BYTES) { "Too short for an opening book" }
        require(MAGIC.indices.all { data.get(it) == MAGIC[it] }) { "Not an opening book" }
        require(data.get(VERSION_AT).toInt() == VERSION) { "Unsupported opening book version" }
        plies = data.get(PLIES_AT).toInt() and BYTE_MASK
        maxLoss = data.get(LOSS_AT).toInt() and BYTE_MASK
        size = data.getInt(SIZE_AT)
        moveCount = data.getInt(MOVE_COUNT_AT)
        require(size >= 0 && moveCount >= 0) { "Negative counts in the opening book" }
        val keyBytes = size.toLong() * Long.SIZE_BYTES
        val startBytes = (size + 1L) * Int.SIZE_BYTES
        val moveBytes = moveCount.toLong() * MOVE_BYTES
        require(HEADER_BYTES + keyBytes + startBytes + moveBytes == data.remaining().toLong()) {
            "The opening book's size does not match its header"
        }
        keys = data.section(HEADER_BYTES, keyBytes.toInt()).asLongBuffer()
        starts = data.section(HEADER_BYTES + keyBytes.toInt(), startBytes.toInt()).asIntBuffer()
        moves = data.section(HEADER_BYTES + (keyBytes + startBytes).toInt(), moveBytes.toInt())
    }

    override fun moves(position: Position): List<RankedMove>? {
        val player = position.player
        val opponent = position.opponent
        var symmetry = 0
        var keyPlayer = player
        var keyOpponent = opponent
        for (candidate in 1 until Bitboards.SYMMETRIES) {
            val p = Bitboards.transform(player, candidate)
            val o = Bitboards.transform(opponent, candidate)
            if (p < keyPlayer || (p == keyPlayer && o < keyOpponent)) {
                symmetry = candidate
                keyPlayer = p
                keyOpponent = o
            }
        }
        val index = find(hash(keyPlayer, keyOpponent))
        if (index < 0) return null
        val first = starts.get(index)
        val end = starts.get(index + 1)
        if (first < 0 || first >= end || end > moveCount) return null

        val legal = position.legalMoves()
        val ranked = ArrayList<RankedMove>(end - first)
        for (move in first until end) {
            val stored = moves.get(move * MOVE_BYTES).toInt()
            val score = moves.get(move * MOVE_BYTES + 1).toInt()
            if (stored !in 0 until Squares.COUNT || score !in -MAX_SCORE..MAX_SCORE) return null
            val square = FROM_CANONICAL[symmetry * Squares.COUNT + stored]
            if (legal and Squares.bit(square) == 0L) return null
            ranked += RankedMove(square, score)
        }
        return ranked.sortedWith(BEST_FIRST)
    }

    private fun find(key: Long): Int {
        var low = 0
        var high = size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val probe = keys.get(middle)
            when {
                probe < key -> low = middle + 1
                probe > key -> high = middle - 1
                else -> return middle
            }
        }
        return -1
    }

    companion object {
        const val ASSET = "book.dat"

        private val MAGIC = byteArrayOf('F'.code.toByte(), 'F'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
        private const val VERSION = 1
        private const val VERSION_AT = 4
        private const val PLIES_AT = 5
        private const val LOSS_AT = 6
        private const val SIZE_AT = 8
        private const val MOVE_COUNT_AT = 12
        private const val HEADER_BYTES = 16
        private const val MOVE_BYTES = 2
        private const val MAX_SCORE = 64
        private const val BYTE_MASK = 0xFF

        // SplitMix64's finalizer and the golden ratio, as signed longs; convert_book.py uses the same.
        private const val GOLDEN = -0x61C8864680B583EBL
        private const val MIX_1 = -0x40A7B892E31B1A47L
        private const val MIX_2 = -0x6B2FB644ECCEEE15L

        private val BEST_FIRST = compareByDescending<RankedMove> { it.score }.thenBy { it.square }

        /** For each symmetry, the square that each canonical square came from. */
        private val FROM_CANONICAL = IntArray(Bitboards.SYMMETRIES * Squares.COUNT).also { table ->
            for (symmetry in 0 until Bitboards.SYMMETRIES) {
                for (square in 0 until Squares.COUNT) {
                    val image = Bitboards.transform(Squares.bit(square), symmetry).countTrailingZeroBits()
                    table[symmetry * Squares.COUNT + image] = square
                }
            }
        }

        /** The key of a canonical position, which is the smallest of its eight images compared as signed longs. */
        fun hash(player: Long, opponent: Long): Long = mix(player xor mix(opponent xor GOLDEN))

        private fun mix(value: Long): Long {
            var z = value
            z = (z xor (z ushr 30)) * MIX_1
            z = (z xor (z ushr 27)) * MIX_2
            return z xor (z ushr 31)
        }

        fun read(input: InputStream): AssetOpeningBook = AssetOpeningBook(ByteBuffer.wrap(input.readBytes()))

        /**
         * The app's book, memory-mapped from its asset the first time a move is asked for. If the asset
         * cannot be read, every position counts as not in the book.
         */
        fun fromAssets(context: Context): OpeningBook {
            val application = context.applicationContext ?: context
            return LazyOpeningBook {
                try {
                    AssetOpeningBook(map(application))
                } catch (ignored: IOException) {
                    null
                } catch (ignored: IllegalArgumentException) {
                    null
                }
            }
        }

        private fun map(context: Context): ByteBuffer = try {
            context.assets.openFd(ASSET).use { descriptor ->
                descriptor.createInputStream().channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.length)
                }
            }
        } catch (ignored: IOException) {
            // openFd only works on assets stored uncompressed.
            context.assets.open(ASSET).use { ByteBuffer.wrap(it.readBytes()) }
        }

        private fun ByteBuffer.section(offset: Int, length: Int): ByteBuffer {
            val view = duplicate()
            view.position(offset)
            view.limit(offset + length)
            return view.slice().order(ByteOrder.LITTLE_ENDIAN)
        }
    }
}

private class LazyOpeningBook(load: () -> OpeningBook?) : OpeningBook {
    private val book by lazy(load)

    override fun moves(position: Position): List<RankedMove>? = book?.moves(position)
}
