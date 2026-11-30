package app.offlineothello.engine

import app.offlineothello.game.ReferencePhone
import app.offlineothello.game.SearchLimits
import kotlin.math.abs

/**
 * How fast this phone searches, learnt from its recent finished searches, so the time a node
 * budget will take here can be told. Before it has seen one it assumes half the speed of
 * [ReferencePhone], so a slow phone is not mistaken for a fast one.
 */
class EngineSpeed {
    // Per thread count, decaying sums so recent searches count most.
    private val nodes = DoubleArray(MAX_THREADS + 1)
    private val millis = DoubleArray(MAX_THREADS + 1)

    /** Learns from a finished search run with [limits]. Short ones say more about setup than speed and are skipped. */
    fun record(limits: SearchLimits, status: SearchStatus) {
        if (status.running || status.timeMs < MIN_SAMPLE_MS || status.nodes <= 0L) return
        val threads = threadsOf(limits.threads)
        nodes[threads] = nodes[threads] * KEEP + status.nodes
        millis[threads] = millis[threads] * KEEP + status.timeMs
    }

    /** Positions per millisecond with [threads], measured, scaled from another thread count, or assumed. */
    fun nodesPerMs(threads: Int): Double {
        val wanted = threadsOf(threads)
        val known = (1..MAX_THREADS).filter { millis[it] > 0.0 }.minByOrNull { abs(it - wanted) }
            ?: return ReferencePhone.nodesPerMs(wanted) * UNMEASURED_SHARE
        val measured = nodes[known] / millis[known]
        // Threads help this phone about as much as they help the reference phone.
        return measured * ReferencePhone.nodesPerMs(wanted) / ReferencePhone.nodesPerMs(known)
    }

    /** The longest a search with [limits] should take here: its budget at this phone's speed, or its time limit. */
    fun expectedMs(limits: SearchLimits, worstNodes: Long = limits.nodes): Long =
        if (limits.nodes > 0L) (minOf(worstNodes, limits.nodes) / nodesPerMs(limits.threads)).toLong() else limits.timeMs

    private fun threadsOf(threads: Int): Int = threads.coerceIn(1, MAX_THREADS)

    private companion object {
        const val MAX_THREADS = 6
        const val MIN_SAMPLE_MS = 300L
        const val KEEP = 0.7
        const val UNMEASURED_SHARE = 0.5
    }
}
