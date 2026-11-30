package app.offlineothello.game

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Past games as a CSV file, newest first, one row per game with only what a Reversi game record
 * carries: the date, the players, the final discs, the result and the moves as one string of
 * coordinates such as f5d6c3, which other Reversi programs read. A game that did not start from
 * the usual four discs also gets its starting board, in the GGF board format.
 */
object GameExport {
    private val DAY: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    const val MIME_TYPE = "text/csv"

    val COLUMNS = listOf("Date", "Black", "White", "Black discs", "White discs", "Result", "Moves", "Start position")

    fun fileName(on: LocalDate): String = "othello-games-${DAY.format(on)}.csv"

    fun csv(games: List<ArchivedGame>, zone: ZoneId = ZoneId.systemDefault()): String =
        (listOf(COLUMNS) + games.map { row(it, zone) }).joinToString("") { fields -> fields.joinToString(",", transform = ::field) + LINE_END }

    private fun row(archived: ArchivedGame, zone: ZoneId): List<String> {
        val saved = archived.saved
        val game = saved.game
        val (black, white) = players(saved)
        val position = game.position
        return listOf(
            DAY.format(Instant.ofEpochMilli(archived.whenMs).atZone(zone).toLocalDate()),
            black,
            white,
            position.blackCount.toString(),
            position.whiteCount.toString(),
            result(archived),
            game.history.filter { !it.isPass }.joinToString("") { Squares.name(it.square) },
            if (game.start == Position.START) "" else ggfBoard(game.start),
        )
    }

    /** Black's name and White's: the player and the engine at its level, or two people at one phone. */
    private fun players(saved: SavedGame): Pair<String, String> {
        if (saved.mode != GameMode.VS_ENGINE) return "Player 1" to "Player 2"
        val difficulty = Difficulties.forStop(saved.difficultyStop)
        val engine = "Engine level ${difficulty.stop} (${difficulty.name})"
        return if (saved.human == Disc.BLACK) "You" to engine else engine to "You"
    }

    /** Who won on the discs, who ran out of time, or who resigned, which only the player can. */
    private fun result(archived: ArchivedGame): String {
        archived.saved.timedOut?.let { return "${it.label} lost on time" }
        if (archived.resigned) return "${archived.saved.human.label} resigned"
        val position = archived.saved.game.position
        return when {
            position.blackCount > position.whiteCount -> "Black won"
            position.whiteCount > position.blackCount -> "White won"
            else -> "Draw"
        }
    }

    /**
     * A board as GGF writes one: the board size, the 64 squares a1 to h1, then a2 and on, with *
     * for Black, O for White and - for an empty square, and the side to move. Starting with the
     * size also keeps a spreadsheet from reading a leading - as a formula.
     */
    internal fun ggfBoard(position: Position): String {
        val squares = (0 until Squares.COUNT).joinToString("") { square ->
            when (position.discAt(square)) {
                Disc.BLACK -> "*"
                Disc.WHITE -> "O"
                null -> "-"
            }
        }
        return "8 $squares ${if (position.sideToMove == Disc.BLACK) "*" else "O"}"
    }

    /** A CSV field, in double quotes when it holds a comma, a quote or a line break, with its quotes doubled. */
    internal fun field(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${value.replace("\"", "\"\"")}\"" else value

    /** CSV rows end in a carriage return and a line feed. */
    private const val LINE_END = "\r\n"
}
