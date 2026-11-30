package app.offlineothello.engine

import app.offlineothello.game.Position

/*
 * Why this is needed: each move is scored by its own search, and Edax's selective search orders
 * equally promising moves by square number. A position and its mirror image are therefore searched
 * in a different order, prune differently, and can come back a disc or two apart, even though they
 * are the same position. At the app's analysis depth the four opening moves score D3 -1, C4 -1,
 * F5 0 and E6 0. Anything that compares moves goes through these functions so mirror-image moves
 * always agree.
 */

/**
 * Best first, with moves that lead to mirror images of the same position given the same score.
 * They share the better of their scores.
 */
fun List<RankedMove>.withSymmetricMovesEqual(position: Position): List<RankedMove> {
    val bestByKey = HashMap<Triple<Long, Long, *>, Int>()
    val keys = map { move -> position.play(move.square).symmetryKey() }
    forEachIndexed { index, move ->
        bestByKey.merge(keys[index], move.score, ::maxOf)
    }
    return mapIndexed { index, move -> move.copy(score = bestByKey.getValue(keys[index])) }
        .sortedByDescending { it.score }
}

/**
 * This review with [played] scored the same as the best move when the two lead to mirror images
 * of one position, so an equally good move is never marked down. The better of the two scores is
 * kept for both.
 */
fun MoveReview.withSymmetricMovesEqual(position: Position, played: Int): MoveReview {
    if (best == played || !position.isLegal(best) || !position.isLegal(played)) return this
    if (position.play(best).symmetryKey() != position.play(played).symmetryKey()) return this
    val score = maxOf(bestScore, playedScore)
    return copy(bestScore = score, playedScore = score)
}
