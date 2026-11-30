package app.offlineothello.data

import android.content.SharedPreferences
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.Outcome
import app.offlineothello.game.Squares

/**
 * Totals for the Statistics screen. The record, from [games] to [bestStreak], [biggestWin],
 * [wipeouts] and [passesForced], covers counted games against the engine, hardcore or not. The
 * other totals add finished two-player games and saved analysis games, [otherGames], too.
 */
data class LifetimeStats(
    val games: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
    val currentStreak: Int = 0,
    val bestStreak: Int = 0,
    val movesPlayed: Int = 0,
    val discsFlipped: Long = 0L,
    val mostFlippedInOneMove: Int = 0,
    val cornersTaken: Int = 0,
    /** The largest final disc margin of a win, or 0 before the first win. */
    val biggestWin: Int = 0,
    /** Wins that left the engine without a single disc. */
    val wipeouts: Int = 0,
    /** The player's moves on an edge square other than a corner. */
    val edgesTaken: Int = 0,
    /** Turns the engine had no move and had to pass. */
    val passesForced: Int = 0,
    val mostFlippedInOneGame: Int = 0,
    /** Finished two-player games and saved analysis games, which never count as a win or a loss. */
    val otherGames: Int = 0,
) {
    val winPercent: Int get() = if (games == 0) 0 else wins * PERCENT / games

    /** Every game in the totals, against the engine or not. */
    val gamesPlayed: Int get() = games + otherGames

    /** Adds one finished game in which the player had [human]. A resignation counts as a loss. */
    fun plus(game: Game, human: Disc, outcome: Outcome): LifetimeStats {
        val mine = game.history.filter { !it.isPass && it.mover == human }
        val flips = mine.map { it.flips.countOneBits() }
        val position = game.position
        val ownDiscs = if (human == Disc.BLACK) position.blackCount else position.whiteCount
        val theirDiscs = if (human == Disc.BLACK) position.whiteCount else position.blackCount
        val won = outcome == Outcome.WIN
        val streak = if (won) currentStreak + 1 else 0
        return copy(
            games = games + 1,
            wins = wins + if (won) 1 else 0,
            losses = losses + if (outcome == Outcome.LOSS) 1 else 0,
            draws = draws + if (outcome == Outcome.DRAW) 1 else 0,
            currentStreak = streak,
            bestStreak = maxOf(bestStreak, streak),
            movesPlayed = movesPlayed + mine.size,
            discsFlipped = discsFlipped + flips.sum(),
            mostFlippedInOneMove = maxOf(mostFlippedInOneMove, flips.maxOrNull() ?: 0),
            cornersTaken = cornersTaken + mine.count { it.square in CORNER_SQUARES },
            biggestWin = if (won) maxOf(biggestWin, ownDiscs - theirDiscs) else biggestWin,
            wipeouts = wipeouts + if (won && theirDiscs == 0) 1 else 0,
            edgesTaken = edgesTaken + mine.count { it.square in EDGE_SQUARES },
            passesForced = passesForced + game.history.count { it.isPass && it.mover != human },
            mostFlippedInOneGame = maxOf(mostFlippedInOneGame, flips.sum()),
        )
    }

    /** Adds a game with no engine opponent: both sides' moves count toward the totals, and nothing toward the record. */
    fun plusOtherGame(game: Game): LifetimeStats {
        val moves = game.history.filter { !it.isPass }
        val flips = moves.map { it.flips.countOneBits() }
        val bySide = listOf(Disc.BLACK, Disc.WHITE).map { side -> moves.filter { it.mover == side }.sumOf { it.flips.countOneBits() } }
        return copy(
            otherGames = otherGames + 1,
            movesPlayed = movesPlayed + moves.size,
            discsFlipped = discsFlipped + flips.sum(),
            mostFlippedInOneMove = maxOf(mostFlippedInOneMove, flips.maxOrNull() ?: 0),
            cornersTaken = cornersTaken + moves.count { it.square in CORNER_SQUARES },
            edgesTaken = edgesTaken + moves.count { it.square in EDGE_SQUARES },
            mostFlippedInOneGame = maxOf(mostFlippedInOneGame, bySide.max()),
        )
    }

    private companion object {
        const val PERCENT = 100
        const val LAST = 7
        val CORNER_SQUARES = setOf(Squares.of(0, 0), Squares.of(LAST, 0), Squares.of(0, LAST), Squares.of(LAST, LAST))
        val EDGE_SQUARES = (0 until Squares.COUNT).filter { square ->
            val onEdge = Squares.file(square) == 0 || Squares.file(square) == LAST ||
                Squares.rank(square) == 0 || Squares.rank(square) == LAST
            onEdge && square !in CORNER_SQUARES
        }.toSet()
    }
}

class LifetimeStatsStore(private val prefs: SharedPreferences) {

    fun load(): LifetimeStats {
        foldInOlderResults()
        return read()
    }

    private fun read(): LifetimeStats = LifetimeStats(
        games = prefs.getInt(KEY_GAMES, 0),
        wins = prefs.getInt(KEY_WINS, 0),
        losses = prefs.getInt(KEY_LOSSES, 0),
        draws = prefs.getInt(KEY_DRAWS, 0),
        currentStreak = prefs.getInt(KEY_STREAK, 0),
        bestStreak = prefs.getInt(KEY_BEST_STREAK, 0),
        movesPlayed = prefs.getInt(KEY_MOVES, 0),
        discsFlipped = prefs.getLong(KEY_FLIPPED, 0L),
        mostFlippedInOneMove = prefs.getInt(KEY_MOST_FLIPPED, 0),
        cornersTaken = prefs.getInt(KEY_CORNERS, 0),
        biggestWin = prefs.getInt(KEY_BIGGEST_WIN, 0),
        wipeouts = prefs.getInt(KEY_WIPEOUTS, 0),
        edgesTaken = prefs.getInt(KEY_EDGES, 0),
        passesForced = prefs.getInt(KEY_PASSES_FORCED, 0),
        mostFlippedInOneGame = prefs.getInt(KEY_MOST_FLIPPED_GAME, 0),
        otherGames = prefs.getInt(KEY_OTHER_GAMES, 0),
    )

    fun record(game: Game, human: Disc, outcome: Outcome): LifetimeStats {
        val updated = load().plus(game, human, outcome)
        prefs.edit().putStats(updated).apply()
        return updated
    }

    /** Adds a finished two-player game or a saved analysis game, as [LifetimeStats.plusOtherGame] does. */
    fun recordOtherGame(game: Game): LifetimeStats {
        val updated = load().plusOtherGame(game)
        prefs.edit().putStats(updated).apply()
        return updated
    }

    fun reset() {
        prefs.edit().apply { ALL_KEYS.forEach(::remove) }.apply()
    }

    private fun SharedPreferences.Editor.putStats(stats: LifetimeStats): SharedPreferences.Editor =
        putInt(KEY_GAMES, stats.games)
            .putInt(KEY_WINS, stats.wins)
            .putInt(KEY_LOSSES, stats.losses)
            .putInt(KEY_DRAWS, stats.draws)
            .putInt(KEY_STREAK, stats.currentStreak)
            .putInt(KEY_BEST_STREAK, stats.bestStreak)
            .putInt(KEY_MOVES, stats.movesPlayed)
            .putLong(KEY_FLIPPED, stats.discsFlipped)
            .putInt(KEY_MOST_FLIPPED, stats.mostFlippedInOneMove)
            .putInt(KEY_CORNERS, stats.cornersTaken)
            .putInt(KEY_BIGGEST_WIN, stats.biggestWin)
            .putInt(KEY_WIPEOUTS, stats.wipeouts)
            .putInt(KEY_EDGES, stats.edgesTaken)
            .putInt(KEY_PASSES_FORCED, stats.passesForced)
            .putInt(KEY_MOST_FLIPPED_GAME, stats.mostFlippedInOneGame)
            .putInt(KEY_OTHER_GAMES, stats.otherGames)

    /**
     * Version 1.0 kept wins, losses and draws only per level, for every counted game, and those
     * keys are no longer read. From 1.1 each counted game went into both records, so the per-level
     * sums cover every game and the larger count is the true one. The other totals cannot be
     * rebuilt from them and stay as they are.
     */
    private fun foldInOlderResults() {
        val older = prefs.all.filterKeys { key -> OLDER_PREFIXES.any(key::startsWith) }
        if (older.isEmpty()) return
        val sum = { prefix: String ->
            older.entries.sumOf { (key, value) -> if (key.startsWith(prefix)) (value as? Int) ?: 0 else 0 }
        }
        val current = read()
        val wins = maxOf(current.wins, sum(OLDER_WINS))
        val losses = maxOf(current.losses, sum(OLDER_LOSSES))
        val draws = maxOf(current.draws, sum(OLDER_DRAWS))
        val merged = current.copy(games = wins + losses + draws, wins = wins, losses = losses, draws = draws)
        val editor = prefs.edit()
        older.keys.forEach(editor::remove)
        editor.putStats(merged).apply()
    }

    private companion object {
        const val KEY_GAMES = "lifetime_games"
        const val KEY_WINS = "lifetime_wins"
        const val KEY_LOSSES = "lifetime_losses"
        const val KEY_DRAWS = "lifetime_draws"
        const val KEY_STREAK = "lifetime_streak"
        const val KEY_BEST_STREAK = "lifetime_best_streak"
        const val KEY_MOVES = "lifetime_moves"
        const val KEY_FLIPPED = "lifetime_discs_flipped"
        const val KEY_MOST_FLIPPED = "lifetime_most_flipped"
        const val KEY_CORNERS = "lifetime_corners"
        const val KEY_BIGGEST_WIN = "lifetime_biggest_win"
        const val KEY_WIPEOUTS = "lifetime_wipeouts"
        const val KEY_EDGES = "lifetime_edges"
        const val KEY_PASSES_FORCED = "lifetime_passes_forced"
        const val KEY_MOST_FLIPPED_GAME = "lifetime_most_flipped_game"
        const val KEY_OTHER_GAMES = "lifetime_other_games"
        val ALL_KEYS = listOf(
            KEY_GAMES, KEY_WINS, KEY_LOSSES, KEY_DRAWS, KEY_STREAK, KEY_BEST_STREAK, KEY_MOVES,
            KEY_FLIPPED, KEY_MOST_FLIPPED, KEY_CORNERS, KEY_BIGGEST_WIN, KEY_WIPEOUTS,
            KEY_EDGES, KEY_PASSES_FORCED, KEY_MOST_FLIPPED_GAME, KEY_OTHER_GAMES,
        )

        // Version 1.0's per-level results, as stats_wins_46 and so on.
        const val OLDER_WINS = "stats_wins_"
        const val OLDER_LOSSES = "stats_losses_"
        const val OLDER_DRAWS = "stats_draws_"
        val OLDER_PREFIXES = listOf(OLDER_WINS, OLDER_LOSSES, OLDER_DRAWS)
    }
}
