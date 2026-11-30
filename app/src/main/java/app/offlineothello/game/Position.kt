package app.offlineothello.game

enum class Disc {
    BLACK,
    WHITE;

    val opposite: Disc get() = if (this == BLACK) WHITE else BLACK
    val label: String get() = if (this == BLACK) "Black" else "White"
}

/** Squares are bit indices: rank * 8 + file, so A1 is bit 0 and H8 is bit 63. */
object Squares {
    const val COUNT = 64
    const val PASS = -1

    fun of(file: Int, rank: Int): Int = rank * 8 + file
    fun file(square: Int): Int = square and 7
    fun rank(square: Int): Int = square ushr 3
    fun bit(square: Int): Long = 1L shl square
    fun name(square: Int): String = "${'a' + file(square)}${rank(square) + 1}"

    fun list(bits: Long): List<Int> {
        val squares = ArrayList<Int>(bits.countOneBits())
        var rest = bits
        while (rest != 0L) {
            squares += rest.countTrailingZeroBits()
            rest = rest and (rest - 1)
        }
        return squares
    }
}

internal object Bitboards {
    private const val NOT_FILE_A = -0x0101010101010102L
    private const val NOT_FILE_H = 0x7F7F7F7F7F7F7F7FL
    private const val DIRECTIONS = 8

    private fun step(bits: Long, direction: Int): Long = when (direction) {
        0 -> (bits shl 1) and NOT_FILE_A
        1 -> (bits ushr 1) and NOT_FILE_H
        2 -> bits shl 8
        3 -> bits ushr 8
        4 -> (bits shl 9) and NOT_FILE_A
        5 -> (bits shl 7) and NOT_FILE_H
        6 -> (bits ushr 7) and NOT_FILE_A
        else -> (bits ushr 9) and NOT_FILE_H
    }

    fun legalMoves(player: Long, opponent: Long): Long {
        val empty = (player or opponent).inv()
        var moves = 0L
        for (direction in 0 until DIRECTIONS) {
            var line = step(player, direction) and opponent
            repeat(5) { line = line or (step(line, direction) and opponent) }
            moves = moves or step(line, direction)
        }
        return moves and empty
    }

    const val SYMMETRIES = 8

    /** One of the board's eight symmetries: bit 0 mirrors left to right, bit 1 top to bottom, bit 2 across the a1-h8 diagonal. */
    fun transform(bits: Long, symmetry: Int): Long {
        var result = bits
        if (symmetry and 1 != 0) result = mirrorFiles(result)
        if (symmetry and 2 != 0) result = java.lang.Long.reverseBytes(result)
        if (symmetry and 4 != 0) result = transpose(result)
        return result
    }

    private fun mirrorFiles(bits: Long): Long {
        var x = bits
        x = ((x ushr 1) and 0x5555555555555555L) or ((x and 0x5555555555555555L) shl 1)
        x = ((x ushr 2) and 0x3333333333333333L) or ((x and 0x3333333333333333L) shl 2)
        x = ((x ushr 4) and 0x0F0F0F0F0F0F0F0FL) or ((x and 0x0F0F0F0F0F0F0F0FL) shl 4)
        return x
    }

    /** Swaps file and rank, so a2 goes to b1. */
    private fun transpose(bits: Long): Long {
        var x = bits
        var t = 0x0F0F0F0F00000000L and (x xor (x shl 28))
        x = x xor (t xor (t ushr 28))
        t = 0x3333000033330000L and (x xor (x shl 14))
        x = x xor (t xor (t ushr 14))
        t = 0x5500550055005500L and (x xor (x shl 7))
        x = x xor (t xor (t ushr 7))
        return x
    }

    /** Every square touching one of [bits], which may include some of [bits] themselves. */
    fun neighbours(bits: Long): Long {
        var around = 0L
        for (direction in 0 until DIRECTIONS) around = around or step(bits, direction)
        return around
    }

    fun flips(square: Int, player: Long, opponent: Long): Long {
        var flipped = 0L
        for (direction in 0 until DIRECTIONS) {
            var line = 0L
            var cursor = step(1L shl square, direction)
            while (cursor and opponent != 0L) {
                line = line or cursor
                cursor = step(cursor, direction)
            }
            if (cursor and player != 0L) flipped = flipped or line
        }
        return flipped
    }
}

data class Position(val black: Long, val white: Long, val sideToMove: Disc) {
    init {
        require(black and white == 0L) { "A square cannot hold two discs" }
    }

    val player: Long get() = if (sideToMove == Disc.BLACK) black else white
    val opponent: Long get() = if (sideToMove == Disc.BLACK) white else black
    val blackCount: Int get() = black.countOneBits()
    val whiteCount: Int get() = white.countOneBits()

    fun legalMoves(): Long = Bitboards.legalMoves(player, opponent)
    fun legalSquares(): List<Int> = Squares.list(legalMoves())
    fun isLegal(square: Int): Boolean =
        square in 0 until Squares.COUNT && legalMoves() and Squares.bit(square) != 0L

    fun flips(square: Int): Long = Bitboards.flips(square, player, opponent)

    fun play(square: Int): Position {
        require(isLegal(square)) { "Illegal move ${Squares.name(square)}" }
        val flipped = flips(square)
        val mine = player or flipped or Squares.bit(square)
        val theirs = opponent and flipped.inv()
        return if (sideToMove == Disc.BLACK) {
            Position(mine, theirs, Disc.WHITE)
        } else {
            Position(theirs, mine, Disc.BLACK)
        }
    }

    fun pass(): Position = copy(sideToMove = sideToMove.opposite)

    val mustPass: Boolean
        get() = legalMoves() == 0L && Bitboards.legalMoves(opponent, player) != 0L

    val isGameOver: Boolean
        get() = legalMoves() == 0L && Bitboards.legalMoves(opponent, player) == 0L

    fun discAt(square: Int): Disc? {
        val bit = Squares.bit(square)
        return when {
            black and bit != 0L -> Disc.BLACK
            white and bit != 0L -> Disc.WHITE
            else -> null
        }
    }

    /**
     * The same for every rotation and reflection of this position, so two positions that are
     * mirror images of each other share it.
     */
    fun symmetryKey(): Triple<Long, Long, Disc> {
        var best: Pair<Long, Long>? = null
        for (transform in 0 until Bitboards.SYMMETRIES) {
            val candidate = Bitboards.transform(black, transform) to Bitboards.transform(white, transform)
            val current = best
            if (current == null || candidate.first < current.first ||
                (candidate.first == current.first && candidate.second < current.second)
            ) {
                best = candidate
            }
        }
        val chosen = checkNotNull(best)
        return Triple(chosen.first, chosen.second, sideToMove)
    }

    /** Returns why this position cannot start a game, or null when it can. */
    fun setupError(): String? =
        if (isGameOver) "Neither side has a legal move here, so there is no game to play." else null

    companion object {
        val START = Position(
            black = 0x0000000810000000L,
            white = 0x0000001008000000L,
            sideToMove = Disc.BLACK,
        )
    }
}
