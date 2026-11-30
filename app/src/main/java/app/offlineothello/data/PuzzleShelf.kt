package app.offlineothello.data

import android.content.SharedPreferences
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleBank
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.game.Position

/**
 * The puzzles shipped with the app, read from [load] the first time they are wanted, and how far
 * into each level's list this player has got, kept in [prefs] when given, so no shipped puzzle
 * comes round again until every one at its level has been shown.
 */
class PuzzleShelf(load: () -> PuzzleBank?, private val prefs: SharedPreferences? = null) {

    private val bank: PuzzleBank? by lazy(load)

    /** Counts kept for this run only, when there is nowhere to save them. */
    private val shownHere = mutableMapOf<PuzzleLevel, Int>()

    /** Reads the bank now, off the main thread, so the first puzzle shown does not wait for it. */
    fun prefetch() {
        bank
    }

    /** The daily puzzle shipped for [day], the same for everyone, or null for a day past the bank. */
    fun daily(day: Long): Puzzle? = bank?.daily(day)

    /**
     * The next shipped puzzle at [level] that has not been shown yet, or with [again], once every one
     * has, the one shown longest ago. Never [avoid]. Null when there is none to give, so the caller
     * builds one instead.
     */
    fun next(level: PuzzleLevel, again: Boolean, avoid: Position? = null): Puzzle? {
        val bank = bank ?: return null
        val count = bank.count(level)
        var index = shown(level)
        repeat(count) {
            if (index >= count && !again) return null
            val puzzle = bank.puzzle(level, index % count)
            index++
            setShown(level, index)
            if (puzzle != null && puzzle.position != avoid) return puzzle
        }
        return null
    }

    private fun shown(level: PuzzleLevel): Int = prefs?.getInt(key(level), 0) ?: shownHere[level] ?: 0

    private fun setShown(level: PuzzleLevel, count: Int) {
        if (prefs != null) prefs.edit().putInt(key(level), count).apply() else shownHere[level] = count
    }

    private fun key(level: PuzzleLevel): String = "$KEY_PREFIX${level.name.lowercase()}"

    private companion object {
        const val KEY_PREFIX = "puzzle_bank_shown_"
    }
}
