package app.offlineothello.engine

import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares

/**
 * Finished engine searches, so the same question is never searched twice. An exact endgame solve
 * also answers every later position along its line where the same side is to move, since perfect
 * play does not change with the level that found it. Only touched from one thread at a time.
 */
class MoveCache(private val capacity: Int = DEFAULT_CAPACITY) {

    /** A remembered answer: the move, the status of the search that found it, and how it was found. */
    data class Hit(val move: Int, val source: MoveSource, val status: SearchStatus?)

    private data class Key(val position: Position, val limits: SearchLimits)
    private class Searched(val move: Int, val status: SearchStatus?, val pondered: Boolean)
    private class Solved(val move: Int, val level: Int, val status: SearchStatus)

    private val searched = lru<Key, Searched>()
    private val solved = lru<Position, Solved>()

    /** The answer a search of [position] with [limits] would give, or null if it has to be searched. */
    fun find(position: Position, limits: SearchLimits): Hit? {
        val search = searched[Key(position, limits)]
        if (search != null && position.isLegal(search.move)) {
            return Hit(search.move, if (search.pondered) MoveSource.PONDERED else MoveSource.REPEATED, search.status)
        }
        // A solve found at a lower level is not used, so a level never plays better than it would have.
        val solve = solved[position]
        if (solve != null && limits.level >= solve.level && position.isLegal(solve.move)) {
            return Hit(solve.move, MoveSource.SOLVED_EARLIER, solve.status)
        }
        return null
    }

    /** Remembers a finished search. [pondered] marks one run on the player's turn, ahead of the engine's. */
    fun store(position: Position, limits: SearchLimits, move: Int, status: SearchStatus?, pondered: Boolean) {
        if (!position.isLegal(move)) return
        searched[Key(position, limits)] = Searched(move, status, pondered)
        if (status != null && solves(position, move, status)) storeLine(position, limits.level, status)
    }

    fun clear() {
        searched.clear()
        solved.clear()
    }

    /** Whether [status] is an exact solve of [position] that chose [move], and not a report of some other search. */
    private fun solves(position: Position, move: Int, status: SearchStatus): Boolean =
        status.isExactSolve && !status.running && status.empties == empties(position) && status.line.firstOrNull() == move

    private fun storeLine(position: Position, level: Int, status: SearchStatus) {
        val side = position.sideToMove
        var walk = position
        for ((index, move) in status.line.withIndex()) {
            if (move == Squares.PASS) {
                if (!walk.mustPass) return
                walk = walk.pass()
                continue
            }
            if (!walk.isLegal(move)) return
            if (walk.sideToMove == side) {
                // Along a perfect line the score stays the same for the side that found it.
                val later = if (index == 0) status else status.copy(
                    move = move,
                    depth = empties(walk),
                    empties = empties(walk),
                    line = status.line.drop(index),
                    nodes = 0L,
                    timeMs = 0L,
                )
                solved[walk] = Solved(move, level, later)
            }
            walk = walk.play(move)
        }
    }

    private fun empties(position: Position): Int = Squares.COUNT - position.blackCount - position.whiteCount

    private fun <K, V> lru(): LinkedHashMap<K, V> = object : LinkedHashMap<K, V>(INITIAL_SIZE, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    private companion object {
        const val DEFAULT_CAPACITY = 512
        const val INITIAL_SIZE = 64
        const val LOAD_FACTOR = 0.75f
    }
}
