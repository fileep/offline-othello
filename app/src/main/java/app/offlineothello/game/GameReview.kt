package app.offlineothello.game

import kotlin.math.exp
import kotlin.math.roundToInt

enum class MoveQuality(val label: String) {
    BEST("Best"),
    GOOD("Good"),
    MISTAKE("Mistake"),
    BLUNDER("Blunder");

    val isError: Boolean get() = this >= MISTAKE

    /** The mark a game record traditionally puts after a move of this quality. */
    val annotation: String
        get() = when (this) {
            BEST, GOOD -> ""
            MISTAKE -> "?"
            BLUNDER -> "??"
        }

    companion object {
        const val MISTAKE_DISCS = 6
        const val BLUNDER_DISCS = 10

        /** Even with only a few squares left, a win by less than this was made harder by the discs given away. */
        const val MIN_EASY_WIN_DISCS = 8

        fun of(discsLost: Int): MoveQuality = when {
            discsLost <= 0 -> BEST
            discsLost >= BLUNDER_DISCS -> BLUNDER
            discsLost >= MISTAKE_DISCS -> MISTAKE
            else -> GOOD
        }

        /**
         * Whether a move that solved exactly to [playedScore], leaving [emptiesAfter] squares empty,
         * keeps an easy forced win: a disc or more to spare for every empty square, so there is room
         * for plenty of later slips. Discs given away from such a win are no mistake. A win left
         * narrower than that was made harder, and the move is judged on its discs as usual.
         */
        fun keepsEasyWin(playedScore: Int, emptiesAfter: Int): Boolean = playedScore >= maxOf(MIN_EASY_WIN_DISCS, emptiesAfter)
    }
}

/**
 * Scores are from the point of view of the side that moved. [easyWin] is set when an exact solve
 * shows the move still keeps an easy forced win, as [MoveQuality.keepsEasyWin] has it.
 */
data class MoveAssessment(val best: Int, val bestScore: Int, val playedScore: Int, val easyWin: Boolean = false) {
    // Two separate searches can disagree by a disc or so, which is not a move better than best.
    val discsLost: Int get() = (bestScore - playedScore).coerceAtLeast(0)
    val quality: MoveQuality get() = MoveQuality.of(discsLost).let { if (easyWin) minOf(it, MoveQuality.GOOD) else it }
}

data class ReviewSummary(
    val blunders: Int,
    val mistakes: Int,
    val moves: Int,
    val accuracy: Int,
)

/** A finished game and what the engine thinks of each move. [cursor] is the ply being looked at. */
data class GameReview(
    val game: Game,
    val human: Disc,
    val assessments: Map<Int, MoveAssessment> = emptyMap(),
    val cursor: Int = 0,
    val analysing: Boolean = false,
    val failed: Boolean = false,
    val mode: GameMode = GameMode.VS_ENGINE,
    /** When the reviewed game was archived, which is how Past games knows it, or null if it was not. */
    val archivedAt: Long? = null,
) {
    val plyCount: Int get() = game.history.size
    val isAtEnd: Boolean get() = cursor >= plyCount

    val currentPly: Ply? get() = game.history.getOrNull(cursor)
    val currentAssessment: MoveAssessment? get() = assessments[cursor]

    /** The board just before the ply at [cursor], so the choice can be seen. */
    val position: Position get() = currentPly?.before ?: game.position

    val realPlies: List<Int> get() = game.history.indices.filter { !game.history[it].isPass }
    val pendingPlies: List<Int> get() = realPlies.filter { it !in assessments }

    /** Ply index and predicted final margin for the human, for each ply analysed so far. */
    val evaluation: List<Pair<Int, Int>>
        get() = assessments.entries.sortedBy { it.key }.map { (index, assessment) ->
            val forHuman = game.history[index].mover == human
            index to if (forHuman) assessment.bestScore else -assessment.bestScore
        }

    fun nextError(side: Disc? = null): Int? = errors(side).firstOrNull { it > cursor }
    fun previousError(side: Disc? = null): Int? = errors(side).lastOrNull { it < cursor }

    private fun isReviewedSide(mover: Disc): Boolean = mode != GameMode.VS_ENGINE || mover == human

    /**
     * [side]'s mistakes and blunders, or with no side the reviewed side's: the player's, or both
     * sides' in a game without the engine.
     */
    private fun errors(side: Disc?): List<Int> = assessments.entries
        .filter { (index, assessment) ->
            val mover = game.history[index].mover
            (if (side == null) isReviewedSide(mover) else mover == side) && assessment.quality.isError
        }
        .map { it.key }
        .sorted()

    fun summaryFor(side: Disc): ReviewSummary {
        val mine = assessments.filterKeys { game.history[it].mover == side }.values
        return ReviewSummary(
            blunders = mine.count { it.quality == MoveQuality.BLUNDER },
            mistakes = mine.count { it.quality == MoveQuality.MISTAKE },
            moves = mine.size,
            accuracy = if (mine.isEmpty()) 100 else (mine.map { moveAccuracy(it.discsLost) }.average()).roundToInt(),
        )
    }

    private fun moveAccuracy(discsLost: Int): Double = 100.0 * exp(-discsLost / ACCURACY_DECAY_DISCS)

    /** The moves in standard notation, ready to paste into other Reversi software. */
    val transcript: String
        get() = game.history.filter { !it.isPass }.joinToString("") { Squares.name(it.square) }

    private companion object {
        /** Giving away this many discs on a move scores it about 37%. */
        const val ACCURACY_DECAY_DISCS = 10.0
    }
}
