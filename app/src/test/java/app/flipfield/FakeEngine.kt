package app.flipfield

import app.flipfield.engine.MoveEngine
import app.flipfield.engine.MoveReview
import app.flipfield.engine.RankedMove
import app.flipfield.engine.SearchResult
import app.flipfield.engine.SearchStatus
import app.flipfield.game.Position
import app.flipfield.game.SearchLimits
import kotlinx.coroutines.CompletableDeferred

/** Plays the lowest legal square, optionally holding each search open on [gate]. */
class FakeEngine : MoveEngine {
    val requests = mutableListOf<Pair<Position, SearchLimits>>()
    var gate: CompletableDeferred<Unit>? = null
    var answer: ((Position) -> Int?) = { position -> position.legalSquares().firstOrNull() }
    var nearBest: ((Position) -> List<RankedMove>?) = { position -> answer(position)?.let { listOf(RankedMove(it, 0)) } }
    var nearBestCalls = 0
    var review: ((Position, Int) -> MoveReview?) = { _, square -> MoveReview(square, 0, 0) }
    val reviewRequests = mutableListOf<SearchLimits>()
    var scores: ((Position) -> List<RankedMove>?) = { position ->
        position.legalSquares().mapIndexed { index, square -> RankedMove(square, 8 - 4 * index) }
    }
    val scoreRequests = mutableListOf<SearchLimits>()
    var status: SearchStatus? = null
    var stopCalls = 0
    var batterySaverOn = false
    var moveNowCalls = 0
    var releaseCalls = 0

    override suspend fun bestMove(position: Position, limits: SearchLimits): Int? {
        requests += position to limits
        gate?.await()
        return answer(position)
    }

    /** A search told to move now while it waited on the gate comes back marked not complete. */
    override suspend fun search(position: Position, limits: SearchLimits): SearchResult? {
        val hurriedBefore = moveNowCalls
        val move = bestMove(position, limits) ?: return null
        return SearchResult(move, status, complete = moveNowCalls == hurriedBefore)
    }

    override suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? {
        requests += position to limits
        nearBestCalls++
        gate?.await()
        return nearBest(position)
    }

    override suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview? {
        reviewRequests += limits
        gate?.await()
        return review(position, square)
    }

    override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? {
        scoreRequests += limits
        gate?.await()
        return scores(position)
    }

    override fun searchStatus(): SearchStatus? = status

    override fun stop() {
        stopCalls++
    }

    /** Lets the waiting searches answer at once, as the real engine answers with its best move so far. */
    override fun moveNow() {
        moveNowCalls++
        gate?.complete(Unit)
    }

    override fun setBatterySaver(on: Boolean) {
        batterySaverOn = on
    }

    override fun release() {
        releaseCalls++
    }
}
