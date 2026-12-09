package app.offlineothello.game

data class Ply(
    val mover: Disc,
    val square: Int,
    val flips: Long,
    val before: Position,
    val after: Position,
) {
    val isPass: Boolean get() = square == Squares.PASS
}

enum class Outcome { WIN, LOSS, DRAW }

/** [ANALYSIS] plays both sides with engine scores and is never saved or counted. */
enum class GameMode { VS_ENGINE, TWO_PLAYER, ANALYSIS }

data class GameResult(val outcome: Outcome, val black: Int, val white: Int)

data class Game(val start: Position, val history: List<Ply> = emptyList()) {
    val position: Position get() = history.lastOrNull()?.after ?: start
    val lastPly: Ply? get() = history.lastOrNull()
    val lastMove: Int? get() = history.lastOrNull { !it.isPass }?.square

    fun play(square: Int): Game {
        val before = position
        val after = before.play(square)
        val ply = Ply(before.sideToMove, square, before.flips(square), before, after)
        return copy(history = history + ply)
    }

    fun pass(): Game {
        val before = position
        require(before.mustPass) { "Passing is only allowed with no legal move" }
        val ply = Ply(before.sideToMove, Squares.PASS, 0L, before, before.pass())
        return copy(history = history + ply)
    }

    /** Rewinds to just before the human's most recent real move, or null if there is none. */
    fun undoToHumanTurn(human: Disc): Game? {
        val index = history.indexOfLast { it.mover == human && !it.isPass }
        return if (index < 0) null else copy(history = history.take(index))
    }

    fun canUndo(human: Disc): Boolean = hasMoveBy(human, bothSides = false)

    /** Whether [human] has put down a disc, or anyone has when the player moves [bothSides]. */
    fun hasMoveBy(human: Disc, bothSides: Boolean): Boolean = history.any { !it.isPass && (bothSides || it.mover == human) }

    /** Rewinds to just before the most recent real move by either side, or null if there is none. */
    fun undoLastMove(): Game? {
        val index = history.indexOfLast { !it.isPass }
        return if (index < 0) null else copy(history = history.take(index))
    }

    fun resultFor(human: Disc): GameResult {
        val black = position.blackCount
        val white = position.whiteCount
        val humanCount = if (human == Disc.BLACK) black else white
        val engineCount = if (human == Disc.BLACK) white else black
        val outcome = when {
            humanCount > engineCount -> Outcome.WIN
            humanCount < engineCount -> Outcome.LOSS
            else -> Outcome.DRAW
        }
        return GameResult(outcome, black, white)
    }

    companion object {
        /** Replays [moves] from [start]; throws IllegalArgumentException if any is illegal. */
        fun replay(start: Position, moves: List<Int>): Game =
            moves.fold(Game(start)) { game, move ->
                if (move == Squares.PASS) game.pass() else game.play(move)
            }
    }
}
