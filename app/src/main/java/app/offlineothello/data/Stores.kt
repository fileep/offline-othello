package app.offlineothello.data

import android.content.SharedPreferences
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleTheme
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.GameCodec
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import java.time.LocalDate
import kotlin.math.pow
import kotlin.math.roundToInt

class SavedGameStore(private val prefs: SharedPreferences) {

    fun load(): SavedGame? = prefs.getString(KEY_GAME, null)?.let(GameCodec::decode)

    fun save(saved: SavedGame) {
        prefs.edit().putString(KEY_GAME, GameCodec.encode(saved)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_GAME).apply()
    }

    /** Newest first. */
    fun loadArchive(): List<ArchivedGame> =
        prefs.getString(KEY_ARCHIVE, null).orEmpty().lines().mapNotNull(GameCodec::decodeArchived)

    /** Adds [game] and returns the updated list. */
    fun archive(game: ArchivedGame): List<ArchivedGame> = saveArchive(listOf(game) + loadArchive())

    /** Marks the game archived at [whenMs] as a favorite or not, and returns the updated list. */
    fun setFavorite(whenMs: Long, favorite: Boolean): List<ArchivedGame> =
        saveArchive(loadArchive().map { if (it.whenMs == whenMs) it.copy(favorite = favorite) else it })

    /**
     * Keeps the newest [MAX_ARCHIVED] games plus every favorite, so starring a game keeps it for
     * good. Favorites are capped too, at [MAX_FAVORITES], so the list cannot grow without end.
     */
    private fun saveArchive(games: List<ArchivedGame>): List<ArchivedGame> {
        val recent = games.take(MAX_ARCHIVED).toSet()
        val favorites = games.filter { it.favorite }.take(MAX_FAVORITES).toSet()
        val kept = games.filter { it in recent || it in favorites }
        prefs.edit().putString(KEY_ARCHIVE, kept.joinToString("\n", transform = GameCodec::encodeArchived)).apply()
        return kept
    }

    private companion object {
        const val KEY_GAME = "saved_game"
        const val KEY_ARCHIVE = "game_archive"
        const val MAX_ARCHIVED = 50
        const val MAX_FAVORITES = 200
    }
}

data class StatLine(val wins: Int = 0, val losses: Int = 0, val draws: Int = 0)

/** [solved] counts puzzles won without the answer, [streak] only those won with the first move. */
data class PuzzleStats(
    val solved: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val rating: Int = STARTING_RATING,
    val dailyStreak: Int = 0,
    val dailyAttemptDay: Long = NEVER,
    val dailySolvedDay: Long = NEVER,
) {
    /** The daily streak as it stands on [today]: it lapses once a whole day goes by without the daily puzzle solved. */
    fun dailyStreakOn(today: Long): Int = if (dailySolvedDay >= today - 1) dailyStreak else 0

    companion object {
        const val STARTING_RATING = 1000
        const val NEVER = -1L
    }
}

/** How the rated attempt at a puzzle has gone. Only [UNTRIED] and [MISSED] can still move the rating. */
enum class PuzzleAttempt {
    /** The first move, or showing the answer, is still to come and will be rated. */
    UNTRIED,

    /** Won with the first move. */
    SOLVED,

    /** The first move did not win. Winning later without the answer wins back part of the loss. */
    MISSED,

    /** Missed, then won without seeing the answer. */
    RECOVERED,

    /** The answer was shown before the puzzle was won. */
    SHOWN,
    ;

    val settled: Boolean get() = this == SOLVED || this == RECOVERED || this == SHOWN
    val won: Boolean get() = this == SOLVED || this == RECOVERED
}

/** One day's puzzle and how it went. [ratingChange] is what it has done to the rating so far. */
data class DailyPuzzle(
    val day: Long,
    val puzzle: Puzzle,
    val attempt: PuzzleAttempt = PuzzleAttempt.UNTRIED,
    val ratingChange: Int = 0,
) {
    companion object {
        /** The first day with a daily puzzle, 1 January 2026. Every day since has one. */
        val FIRST_DAY: Long = LocalDate.of(2026, 1, 1).toEpochDay()

        /** The first day there is a puzzle for on [today]: [FIRST_DAY], or today itself on a clock set before it. */
        fun firstDay(today: Long): Long = minOf(FIRST_DAY, today)
    }
}

class StatsStore(private val prefs: SharedPreferences) {

    /** Wins, losses and draws at each level, from hardcore games only. Every counted game is in the lifetime totals. */
    fun load(): Map<Int, StatLine> =
        (Difficulties.MIN_STOP..Difficulties.MAX_STOP).associateWith { stop ->
            StatLine(
                wins = prefs.getInt(key(WINS, stop), 0),
                losses = prefs.getInt(key(LOSSES, stop), 0),
                draws = prefs.getInt(key(DRAWS, stop), 0),
            )
        }

    fun record(stop: Int, outcome: Outcome) {
        val name = key(
            when (outcome) {
                Outcome.WIN -> WINS
                Outcome.LOSS -> LOSSES
                Outcome.DRAW -> DRAWS
            },
            stop,
        )
        prefs.edit().putInt(name, prefs.getInt(name, 0) + 1).apply()
    }

    fun reset() {
        val editor = prefs.edit()
        for (stop in Difficulties.MIN_STOP..Difficulties.MAX_STOP) {
            editor.remove(key(WINS, stop)).remove(key(LOSSES, stop)).remove(key(DRAWS, stop))
        }
        editor.apply()
    }

    fun loadPuzzles(): PuzzleStats = PuzzleStats(
        solved = prefs.getInt(PUZZLES_SOLVED, 0),
        streak = prefs.getInt(PUZZLES_STREAK, 0),
        bestStreak = prefs.getInt(PUZZLES_BEST, 0),
        rating = prefs.getInt(PUZZLES_RATING, PuzzleStats.STARTING_RATING),
        dailyStreak = prefs.getInt(DAILY_STREAK, 0),
        dailyAttemptDay = prefs.getLong(DAILY_ATTEMPT, PuzzleStats.NEVER),
        dailySolvedDay = prefs.getLong(DAILY_SOLVED, PuzzleStats.NEVER),
    )

    /**
     * Rates a puzzle's first attempt the way a rated game would be: a win if the first move won, a
     * loss if it did not or the answer was asked for first. Only a first-move win extends the streak.
     */
    fun recordPuzzle(solved: Boolean, puzzleRating: Int): PuzzleStats {
        val before = loadPuzzles()
        val streak = if (solved) before.streak + 1 else 0
        val expected = 1.0 / (1.0 + 10.0.pow((puzzleRating - before.rating) / ELO_SCALE))
        val actual = if (solved) 1.0 else 0.0
        val after = before.copy(
            solved = before.solved + if (solved) 1 else 0,
            streak = streak,
            bestStreak = maxOf(before.bestStreak, streak),
            rating = (before.rating + ELO_K * (actual - expected)).roundToInt().coerceAtLeast(MIN_RATING),
        )
        savePuzzles(after)
        return after
    }

    /** A puzzle missed at first and then won without the answer: it counts as solved and wins back [points]. */
    fun recordRecovery(points: Int): PuzzleStats {
        val before = loadPuzzles()
        val after = before.copy(solved = before.solved + 1, rating = before.rating + points.coerceAtLeast(0))
        savePuzzles(after)
        return after
    }

    private fun savePuzzles(stats: PuzzleStats) {
        prefs.edit()
            .putInt(PUZZLES_SOLVED, stats.solved)
            .putInt(PUZZLES_STREAK, stats.streak)
            .putInt(PUZZLES_BEST, stats.bestStreak)
            .putInt(PUZZLES_RATING, stats.rating)
            .apply()
    }

    fun recordDailySolved(day: Long): PuzzleStats {
        val before = loadPuzzles()
        if (before.dailySolvedDay == day) return before
        val streak = if (before.dailySolvedDay == day - 1) before.dailyStreak + 1 else 1
        prefs.edit().putLong(DAILY_SOLVED, day).putInt(DAILY_STREAK, streak).apply()
        return before.copy(dailySolvedDay = day, dailyStreak = streak)
    }

    /** Every kept daily puzzle, newest first. */
    fun loadDailies(): List<DailyPuzzle> {
        val stored = prefs.getString(DAILY_PUZZLES, null) ?: return migrateDaily()
        return stored.lines().mapNotNull(::decodeDaily)
    }

    fun loadDaily(day: Long): DailyPuzzle? = loadDailies().firstOrNull { it.day == day }

    /**
     * Keeps [daily] in place of any earlier copy of its day. Every day from the first daily puzzle up
     * to [today] is kept, so the list of past days can show how each one went.
     */
    fun saveDaily(daily: DailyPuzzle, today: Long) {
        val kept = (loadDailies().filter { it.day != daily.day } + daily)
            .filter { it.day in DailyPuzzle.firstDay(today)..today }
            .sortedByDescending { it.day }
        prefs.edit().putString(DAILY_PUZZLES, kept.joinToString("\n", transform = ::encodeDaily)).apply()
    }

    /** Moves the single daily puzzle older versions kept into the list, with what the stats say about it. */
    private fun migrateDaily(): List<DailyPuzzle> {
        val old = prefs.getString(DAILY_PUZZLE, null) ?: return emptyList()
        val stats = loadPuzzles()
        val migrated = decodeDaily(old)?.let { daily ->
            val attempt = when (daily.day) {
                stats.dailySolvedDay -> PuzzleAttempt.SOLVED
                stats.dailyAttemptDay -> PuzzleAttempt.MISSED
                else -> PuzzleAttempt.UNTRIED
            }
            daily.copy(attempt = attempt)
        }
        val kept = listOfNotNull(migrated)
        prefs.edit()
            .putString(DAILY_PUZZLES, kept.joinToString("\n", transform = ::encodeDaily))
            .remove(DAILY_PUZZLE)
            .apply()
        return kept
    }

    /**
     * Fields: day, black, white, side to move, square:score list, then attempt, rating change, whether
     * the scores are exact and the theme. Older entries stop after the moves. A puzzle that cannot be
     * won is dropped, so its day is built again.
     */
    private fun decodeDaily(line: String): DailyPuzzle? {
        val fields = line.split(";")
        return try {
            require(fields.size >= DAILY_FIELDS)
            val position = Position(
                black = java.lang.Long.parseUnsignedLong(fields[1], 16),
                white = java.lang.Long.parseUnsignedLong(fields[2], 16),
                sideToMove = Disc.valueOf(fields[3]),
            )
            val moves = fields[4].split(",").map { move ->
                val (square, score) = move.split(":")
                RankedMove(square.toInt(), score.toInt())
            }
            require(moves.size >= 2 && moves.all { position.isLegal(it.square) } && moves.any { it.score > 0 })
            val puzzle = Puzzle(
                position = position,
                moves = moves,
                exact = fields.getOrNull(7) != "0",
                theme = fields.getOrNull(8)?.takeIf { it.isNotEmpty() }?.let(PuzzleTheme::valueOf),
            )
            DailyPuzzle(
                day = fields[0].toLong(),
                puzzle = puzzle,
                attempt = fields.getOrNull(5)?.let(PuzzleAttempt::valueOf) ?: PuzzleAttempt.UNTRIED,
                ratingChange = fields.getOrNull(6)?.toInt() ?: 0,
            )
        } catch (ignored: RuntimeException) {
            // A damaged entry is dropped, so its day is built again.
            null
        }
    }

    private fun encodeDaily(daily: DailyPuzzle): String {
        val position = daily.puzzle.position
        return listOf(
            daily.day.toString(),
            java.lang.Long.toHexString(position.black),
            java.lang.Long.toHexString(position.white),
            position.sideToMove.name,
            daily.puzzle.moves.joinToString(",") { "${it.square}:${it.score}" },
            daily.attempt.name,
            daily.ratingChange.toString(),
            if (daily.puzzle.exact) "1" else "0",
            daily.puzzle.theme?.name.orEmpty(),
        ).joinToString(";")
    }

    // Versions 1.0 and 1.1 counted every game per level as stats_wins_46 and so on, on the old
    // 100-level scale. LifetimeStatsStore folds those into its totals, and this record starts afresh.
    private fun key(kind: String, stop: Int): String = "hardcore_${kind}_$stop"

    private companion object {
        const val WINS = "wins"
        const val LOSSES = "losses"
        const val DRAWS = "draws"
        const val PUZZLES_SOLVED = "puzzles_solved"
        const val PUZZLES_STREAK = "puzzles_streak"
        const val PUZZLES_BEST = "puzzles_best_streak"
        const val PUZZLES_RATING = "puzzles_rating"
        const val DAILY_STREAK = "daily_streak"
        const val DAILY_ATTEMPT = "daily_attempt_day"
        const val DAILY_SOLVED = "daily_solved_day"
        const val DAILY_PUZZLE = "daily_puzzle"
        const val DAILY_PUZZLES = "daily_puzzles"
        const val DAILY_FIELDS = 5
        const val ELO_K = 24
        const val ELO_SCALE = 400.0
        const val MIN_RATING = 100
    }
}
