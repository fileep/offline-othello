package app.offlineothello.engine

internal object EdaxNative {
    init {
        System.loadLibrary("offline_othello_engine")
    }

    external fun nativeInit(evalPath: String): Boolean

    /**
     * Returns the best square 0..63, or -1 if there is none or the search was stopped. A [nodes]
     * budget above 0 stops the search on effort instead of [timeMs] in this and the calls below.
     */
    external fun nativeSearch(
        player: Long,
        opponent: Long,
        level: Int,
        timeMs: Long,
        nodes: Long,
        threads: Int,
        hashBits: Int,
    ): Int

    /** Fills [out] with square, score pairs, best first. Returns the pair count, or -1 if stopped. */
    external fun nativeRankMoves(
        player: Long,
        opponent: Long,
        level: Int,
        timeMs: Long,
        nodes: Long,
        threads: Int,
        hashBits: Int,
        maxLoss: Int,
        out: IntArray,
    ): Int

    /** Fills [out] with the best square, its score and the score of [square]. Returns -1 if stopped. */
    external fun nativeReviewMove(
        player: Long,
        opponent: Long,
        level: Int,
        timeMs: Long,
        nodes: Long,
        threads: Int,
        hashBits: Int,
        square: Int,
        out: IntArray,
    ): Int

    /** Fills [out] with what the running or latest search has found. Returns false if there is none yet. */
    external fun nativeReport(out: LongArray): Boolean

    external fun nativeStop()

    /** Ends the running search early, as a time-out would, so it still returns its best move so far. */
    external fun nativeMoveNow()

    external fun nativeRelease()
}
