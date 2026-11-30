package app.offlineothello.engine

import android.content.Context
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

/**
 * Puzzles made ahead of time on a computer (PuzzleBankBuilder in the tests) and shipped with the app,
 * so the puzzle screen opens on one at once. Each level has its own list, played in order, and each
 * day from the first in the bank has its daily puzzle, the same for everyone.
 *
 * Lines are kept as text and read into puzzles only when asked for, so opening the bank costs little.
 */
class PuzzleBank private constructor(
    private val levelLines: Map<PuzzleLevel, List<String>>,
    private val dailyLines: Map<Long, String>,
) {
    /** The daily puzzle shipped for [day], counted in days from 1970-01-01, or null past the bank's last day. */
    fun daily(day: Long): Puzzle? = dailyLines[day]?.let(::decode)

    /** The days with a shipped daily puzzle, earliest first. */
    val dailyDays: List<Long> by lazy { dailyLines.keys.sorted() }

    fun count(level: PuzzleLevel): Int = levelLines[level]?.size ?: 0

    /** The [index]th puzzle shipped for [level], or null if there are not that many or it is damaged. */
    fun puzzle(level: PuzzleLevel, index: Int): Puzzle? = levelLines[level]?.getOrNull(index)?.let(::decode)

    companion object {
        const val ASSET = "puzzles.txt"

        /** The bank shipped as [ASSET], or null if it is missing or cannot be read. */
        fun fromAssets(context: Context): PuzzleBank? = try {
            context.assets.open(ASSET).use(::read)
        } catch (ignored: IOException) {
            null
        }

        /**
         * Each line is a key, the daily puzzle's date or a level's name, then the puzzle as [encode]
         * writes it. Blank lines and lines starting with # are skipped. A level's puzzles keep the
         * order of their lines.
         */
        fun read(input: InputStream): PuzzleBank {
            val levels = mutableMapOf<PuzzleLevel, MutableList<String>>()
            val dailies = mutableMapOf<Long, String>()
            val names = PuzzleLevel.entries.associateBy { it.name }
            input.bufferedReader().forEachLine { line ->
                if (line.isBlank() || line.startsWith(COMMENT)) return@forEachLine
                val key = line.substringBefore(SEPARATOR)
                val level = names[key]
                if (level != null) {
                    levels.getOrPut(level) { mutableListOf() } += line
                } else if (key.length == DATE_LENGTH) {
                    runCatching { LocalDate.parse(key).toEpochDay() }.getOrNull()?.let { dailies[it] = line }
                }
            }
            return PuzzleBank(levels, dailies)
        }

        /** One line of the bank: [key], then the position, the scored moves, and what was measured and said about it. */
        fun encode(key: String, puzzle: Puzzle): String {
            val position = puzzle.position
            val grade = puzzle.grade
            return listOf(
                key,
                java.lang.Long.toHexString(position.black),
                java.lang.Long.toHexString(position.white),
                if (position.sideToMove == Disc.BLACK) "B" else "W",
                puzzle.moves.joinToString(",") { "${Squares.name(it.square)}:${it.score}" },
                if (puzzle.exact) "1" else "0",
                puzzle.theme?.name.orEmpty(),
                grade?.depth?.toString().orEmpty(),
                grade?.instincts?.let(::letters).orEmpty(),
                grade?.traps?.let(::letters).orEmpty(),
                puzzle.note.orEmpty(),
            ).joinToString(SEPARATOR)
        }

        /** The key [encode] gives a day's puzzle: its date. */
        fun dailyKey(day: Long): String = LocalDate.ofEpochDay(day).toString()

        /** The puzzle on a bank line, or null if the line is damaged or the puzzle cannot be won. */
        fun decode(line: String): Puzzle? = try {
            val fields = line.split(SEPARATOR)
            require(fields.size >= FIELDS)
            val position = Position(
                black = java.lang.Long.parseUnsignedLong(fields[1], HEX),
                white = java.lang.Long.parseUnsignedLong(fields[2], HEX),
                sideToMove = if (fields[3] == "B") Disc.BLACK else Disc.WHITE,
            )
            val moves = fields[4].split(",").map { move ->
                val (name, score) = move.split(":")
                RankedMove(square(name), score.toInt())
            }
            require(moves.size == position.legalMoves().countOneBits() && moves.all { position.isLegal(it.square) })
            require(moves.any { it.score > 0 })
            val grade = fields[7].takeIf { it.isNotEmpty() }?.let { depth ->
                PuzzleGrade(depth.toInt(), instincts(fields[8]), instincts(fields[9]))
            }
            Puzzle(
                position = position,
                moves = moves,
                exact = fields[5] == "1",
                theme = fields[6].takeIf { it.isNotEmpty() }?.let(PuzzleTheme::valueOf),
                grade = grade,
                note = fields[10].takeIf { it.isNotEmpty() },
            )
        } catch (ignored: RuntimeException) {
            null
        }

        private fun square(name: String): Int {
            require(name.length == 2 && name[0] in 'a'..'h' && name[1] in '1'..'8')
            return Squares.of(name[0] - 'a', name[1] - '1')
        }

        private fun letters(instincts: Set<Instinct>): String =
            Instinct.entries.filter { it in instincts }.joinToString("") { INSTINCT_LETTERS.getValue(it).toString() }

        private fun instincts(letters: String): Set<Instinct> =
            letters.mapNotNull { letter -> INSTINCT_LETTERS.entries.firstOrNull { it.value == letter }?.key }.toSet()

        private val INSTINCT_LETTERS = mapOf(
            Instinct.CORNER to 'C',
            Instinct.MOST_FLIPS to 'F',
            Instinct.FEWEST_REPLIES to 'R',
            Instinct.SQUARE_VALUES to 'V',
            Instinct.SAFE to 'S',
        )

        private const val SEPARATOR = "|"
        private const val COMMENT = "#"
        private const val FIELDS = 11
        private const val HEX = 16
        private const val DATE_LENGTH = 10
    }
}
