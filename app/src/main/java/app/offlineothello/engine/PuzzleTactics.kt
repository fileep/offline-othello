package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.Squares

/** Tactics worth a puzzle of their own, found by reading a few moves ahead without the engine. */
object PuzzleTactics {

    /**
     * The fewest of their own moves, up to [maxMoves], in which the side to move can take every
     * disc the opponent has whatever the opponent replies, or null if they cannot or reading that
     * far would take more than [maxNodes] positions.
     */
    fun wipeoutIn(position: Position, maxMoves: Int, maxNodes: Int = DEFAULT_NODES): Int? {
        val budget = intArrayOf(maxNodes)
        for (moves in 1..maxMoves) {
            val forced = canWipe(position.player, position.opponent, moves, budget) ?: return null
            if (forced) return moves
        }
        return null
    }

    /** The moves in [position] after which the side to move can force a wipeout within [maxMoves] of their own, counting this one. */
    fun wipeoutMoves(position: Position, maxMoves: Int, maxNodes: Int = DEFAULT_NODES): Set<Int> =
        position.legalSquares().filter { square ->
            val after = position.play(square)
            when {
                after.player == 0L -> true
                maxMoves <= 1 -> false
                else -> {
                    val budget = intArrayOf(maxNodes)
                    // The opponent is to move after it, so the mover's next turns come after each reply.
                    afterReplies(after.player, after.opponent, maxMoves - 1, budget) == true
                }
            }
        }.toSet()

    /**
     * Whether the side with [player] to move can wipe out [opponent] within [moves] of their own
     * moves, or null when the budget ran out first.
     */
    private fun canWipe(player: Long, opponent: Long, moves: Int, budget: IntArray): Boolean? {
        if (moves <= 0) return false
        val legal = Bitboards.legalMoves(player, opponent)
        if (legal == 0L) {
            // The mover passes: the opponent plays on, and the wipeout has to come after that.
            if (Bitboards.legalMoves(opponent, player) == 0L) return false
            return replies(opponent, player, moves, budget)
        }
        var rest = legal
        var exhausted = false
        while (rest != 0L) {
            if (--budget[0] < 0) return null
            val square = rest.countTrailingZeroBits()
            rest = rest and (rest - 1)
            val flipped = Bitboards.flips(square, player, opponent)
            val mine = player or flipped or Squares.bit(square)
            val theirs = opponent and flipped.inv()
            if (theirs == 0L) return true
            if (moves == 1) continue
            when (afterReplies(theirs, mine, moves - 1, budget)) {
                true -> return true
                null -> exhausted = true
                false -> Unit
            }
        }
        return if (exhausted) null else false
    }

    /** With [opponent] to move against [player], whether every reply still lets [player] wipe them out within [moves]. */
    private fun afterReplies(opponent: Long, player: Long, moves: Int, budget: IntArray): Boolean? {
        val legal = Bitboards.legalMoves(opponent, player)
        if (legal == 0L) {
            // The opponent passes and the mover goes again, unless neither can move and the game is over.
            if (Bitboards.legalMoves(player, opponent) == 0L) return false
            return canWipe(player, opponent, moves, budget)
        }
        return replies(opponent, player, moves, budget)
    }

    private fun replies(opponent: Long, player: Long, moves: Int, budget: IntArray): Boolean? {
        var rest = Bitboards.legalMoves(opponent, player)
        while (rest != 0L) {
            if (--budget[0] < 0) return null
            val square = rest.countTrailingZeroBits()
            rest = rest and (rest - 1)
            val flipped = Bitboards.flips(square, opponent, player)
            val theirs = opponent or flipped or Squares.bit(square)
            val mine = player and flipped.inv()
            if (mine == 0L) return false
            when (canWipe(mine, theirs, moves, budget)) {
                false -> return false
                null -> return null
                true -> Unit
            }
        }
        return true
    }

    /**
     * How many times in a row the side to move can leave the opponent without a move, starting
     * with [square]: 0 if the opponent can answer it, 1 for a single forced pass, and so on, up to
     * [maxPasses].
     */
    fun passesInARow(position: Position, square: Int, maxPasses: Int = MAX_PASSES): Int {
        val after = position.play(square)
        if (!after.mustPass) return 0
        if (maxPasses <= 1) return 1
        val again = after.pass()
        val more = again.legalSquares().maxOfOrNull { passesInARow(again, it, maxPasses - 1) } ?: 0
        return 1 + more
    }

    private const val DEFAULT_NODES = 400_000
    private const val MAX_PASSES = 4
}

/**
 * Writes a short, plain explanation of what makes a puzzle special, from its scores and the line
 * of perfect play after the winning move. Shown once the puzzle is over, in place of the theme's
 * general lesson.
 */
object PuzzleNotes {

    /**
     * [line] is the best play after the answer, opponent first, with [Squares.PASS] for a pass, as
     * the engine reports it. It may stop before the end of the game.
     */
    fun write(puzzle: Puzzle, line: List<Int>): String? {
        val theme = puzzle.theme ?: return null
        val position = puzzle.position
        val answer = puzzle.best
        val side = position.sideToMove.label
        val other = position.sideToMove.opposite.label
        val move = name(answer.square)
        val result = outcome(puzzle, answer.score)
        val replay = Replay(position.play(answer.square), line)
        // Several moves may win, so a note only calls the answer the one that wins when it is.
        val alone = puzzle.winning.size == 1
        val main = when (theme) {
            PuzzleTheme.WIPEOUT -> {
                val moves = replay.moverMovesToWipeout
                when {
                    moves == 0 -> "$move takes every one of $other's last discs at once."
                    moves != null -> "$move is the first of ${countWord(moves + 1)} moves that take every one of $other's discs, whatever $other plays."
                    else -> "$move starts a run that takes every one of $other's discs, whatever $other plays."
                }
            }
            PuzzleTheme.LOCKOUT, PuzzleTheme.FORCED_PASS -> {
                val passes = replay.passesInARow
                val possible = PuzzleTactics.passesInARow(position, answer.square)
                when {
                    passes >= 2 -> "After $move, $other has no move, and $side keeps it that way: $other passes ${countWord(passes)} times in a row."
                    possible >= 2 -> "After $move, $other has no move, and $side could leave $other stuck ${countWord(possible)} times in a row."
                    else -> "After $move, $other has no move at all, so $side plays twice in a row, and $side $result."
                }
            }
            PuzzleTheme.DENIAL -> {
                val corner = checkNotNull(PuzzleTheme.deniedCorner(position, answer.square))
                val openNow = Bitboards.legalMoves(position.opponent, position.player) and Squares.bit(corner) != 0L
                if (openNow) {
                    "After $move, $other can no longer play at ${name(corner)}, which was open to $other before, and $side $result."
                } else {
                    "After $move, $other cannot play at ${name(corner)}, which every other move would have opened for $other, and $side $result."
                }
            }
            PuzzleTheme.CORNER_GIFT -> {
                val gifted = Squares.list(position.play(answer.square).legalMoves()).filter { it in CORNERS }
                val taken = replay.opponentMoves.firstOrNull { it in gifted }
                if (taken != null) {
                    "$move lets $other take the corner at ${name(taken)}, and $other takes it, yet $side still $result."
                } else {
                    "$move lets $other take the corner at ${gifted.firstOrNull()?.let(::name)}, but taking it costs $other more than it gains: $side $result."
                }
            }
            PuzzleTheme.SAFE_CORNER -> {
                val corner = Instinct.cornerBeside(answer.square)?.let(::name)
                "$move sits next to the empty corner at $corner, but $other has no way to reach it, and $side $result."
            }
            PuzzleTheme.X_SQUARE, PuzzleTheme.C_SQUARE -> {
                val corner = checkNotNull(Instinct.cornerBeside(answer.square))
                val tail = when {
                    replay.takesCorner(corner) -> "$other does take ${name(corner)}, yet $side still $result."
                    alone -> "Here it is the only move that wins."
                    else -> "Here it wins all the same."
                }
                "$move sits next to the empty corner at ${name(corner)}, usually a mistake. $tail"
            }
            PuzzleTheme.QUIET -> "$move flips a single disc and leaves $other only poor replies, so $side $result."
            PuzzleTheme.CORNER_REFUSED -> if (alone) {
                "Taking a corner is the natural move, but here only $move wins: $side $result."
            } else {
                val names = puzzle.winning.map { name(it.square) }
                val listed = names.dropLast(1).joinToString(", ") + " and " + names.last()
                "Taking a corner is the natural move, but here it does not win, while $listed do: $move $result."
            }
            PuzzleTheme.PARITY -> "$move fills a lone hole, so $other never gets to answer there, and $side $result."
            PuzzleTheme.WEDGE -> "$move wedges a disc between two of $other's on the edge, where it can never be flipped back."
            PuzzleTheme.SQUEEZE -> "After $move, $other has only one move, and it is a bad one: $side $result."
        }
        val trap = trap(puzzle)
        return if (trap == null) main else "$main $trap"
    }

    /** What the most tempting losing move does: a corner if one fails, else the biggest flip, else the textbook square. */
    private fun trap(puzzle: Puzzle): String? {
        val position = puzzle.position
        val winning = puzzle.winning.map { it.square }.toSet()
        for (instinct in TRAP_ORDER) {
            val choices = instinct.choices(position)
            if (choices.isEmpty() || choices.any { it in winning }) continue
            val square = choices.minOf { it }
            val score = puzzle.moves.firstOrNull { it.square == square }?.score ?: continue
            val what = when (instinct) {
                Instinct.CORNER -> "Taking the corner at ${name(square)}"
                Instinct.MOST_FLIPS -> "The big flip at ${name(square)}"
                else -> "The natural-looking ${name(square)}"
            }
            return "$what ${failure(puzzle, score)}."
        }
        return null
    }

    private fun outcome(puzzle: Puzzle, score: Int): String =
        if (puzzle.exact) "wins by $score" else "keeps a clear lead"

    private fun failure(puzzle: Puzzle, score: Int): String = when {
        !puzzle.exact -> "gives the lead away"
        score == 0 -> "only draws"
        else -> "loses by ${-score}"
    }

    private fun name(square: Int): String = Squares.name(square).uppercase()

    private fun countWord(count: Int): String = COUNT_WORDS.getOrElse(count) { count.toString() }

    private val TRAP_ORDER = listOf(Instinct.CORNER, Instinct.MOST_FLIPS, Instinct.SQUARE_VALUES)
    private val CORNERS = setOf(0, 7, 56, 63)
    private val COUNT_WORDS = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

    /** Plays [line] on from [start], the position after the answer, noting what happens on the way. */
    private class Replay(start: Position, line: List<Int>) {
        private val mover = start.sideToMove.opposite
        var passesInARow = 0

        /** How many more moves the side that played the answer needed to take the opponent's last disc, if it did. */
        var moverMovesToWipeout: Int? = if (start.player == 0L) 0 else null
        val opponentMoves = mutableListOf<Int>()

        init {
            var position = start
            var counting = true
            var moverMoves = 0
            for (square in line) {
                // A pass may be in the line or left out of it, so one is made wherever the side to move has no move.
                if (position.mustPass) {
                    if (position.sideToMove != mover && counting) passesInARow++
                    position = position.pass()
                }
                if (square == Squares.PASS) continue
                if (!position.isLegal(square)) break
                if (position.sideToMove != mover) {
                    counting = false
                    opponentMoves += square
                } else {
                    moverMoves++
                }
                position = position.play(square)
                val theirs = if (mover == position.sideToMove) position.opponent else position.player
                if (theirs == 0L) {
                    moverMovesToWipeout = moverMoves
                    break
                }
            }
        }

        fun takesCorner(corner: Int): Boolean = corner in opponentMoves
    }
}
