package app.offlineothello.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EdaxEngine(private val context: Context) : MoveEngine {

    private val engineScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stopperScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val searchIds = AtomicLong(0L)
    private val activeSearch = AtomicLong(NO_SEARCH)

    /** The latest search told to move now, whose answer is then only its best so far. */
    private val cutShort = AtomicLong(NO_SEARCH)

    private val deviceLimits by lazy {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        DeviceLimits(Runtime.getRuntime().availableProcessors(), memory.totalMem, Process.is64Bit())
    }

    @Volatile
    private var batterySaver = false

    override fun setBatterySaver(on: Boolean) {
        batterySaver = on
    }

    override suspend fun bestMove(position: Position, limits: SearchLimits): Int? = onEngineThread(limits) {
        searchHere(position, limits)
    }

    override suspend fun search(position: Position, limits: SearchLimits): SearchResult? = onEngineThread(limits) { id ->
        // Read on the engine thread, before a queued search can replace the report.
        searchHere(position, limits)?.let { SearchResult(it, searchStatus(), complete = cutShort.get() != id) }
    }

    private fun searchHere(position: Position, limits: SearchLimits): Int? {
        val fitted = deviceLimits.applyTo(limits, batterySaver)
        val square = EdaxNative.nativeSearch(
            position.player,
            position.opponent,
            fitted.level,
            fitted.timeMs,
            fitted.nodes,
            fitted.threads,
            fitted.hashBits,
        )
        return square.takeIf { it in 0..63 }
    }

    override suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? =
        nearBestMoves(position, limits, maxLoss, MAX_RANKED_MOVES)

    private suspend fun nearBestMoves(
        position: Position,
        limits: SearchLimits,
        maxLoss: Int,
        capacity: Int,
    ): List<RankedMove>? =
        onEngineThread(limits) {
            val fitted = deviceLimits.applyTo(limits, batterySaver)
            val ranked = IntArray(2 * capacity)
            val count = EdaxNative.nativeRankMoves(
                position.player,
                position.opponent,
                fitted.level,
                fitted.timeMs,
                fitted.nodes,
                fitted.threads,
                fitted.hashBits,
                maxLoss,
                ranked,
            )
            if (count < 1) null else List(count) { RankedMove(ranked[2 * it], ranked[2 * it + 1]) }
        }

    override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? =
        nearBestMoves(position, limits, ALL_MOVES_LOSS, MAX_SCORED_MOVES)

    override suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview? =
        onEngineThread(limits) {
            val fitted = deviceLimits.applyTo(limits, batterySaver)
            val review = IntArray(REVIEW_VALUES)
            val count = EdaxNative.nativeReviewMove(
                position.player,
                position.opponent,
                fitted.level,
                fitted.timeMs,
                fitted.nodes,
                fitted.threads,
                fitted.hashBits,
                square,
                review,
            )
            if (count != REVIEW_VALUES) null else MoveReview(review[0], review[1], review[2])
        }

    /** Runs [search] on the engine thread, giving it its id. A node budget gets its time cap here. */
    private suspend fun <T> onEngineThread(limits: SearchLimits, search: (Long) -> T?): T? = withContext(dispatcher) {
        if (!ensureInitialized()) return@withContext null
        val id = searchIds.incrementAndGet()
        activeSearch.set(id)
        // With a node budget the native search no longer watches the clock, so the cap is kept here.
        val timer = if (limits.nodes > 0L) {
            stopperScope.launch {
                delay(limits.timeMs)
                moveNow(id)
            }
        } else {
            null
        }
        try {
            ensureActive()
            search(id)
        } catch (ignored: LinkageError) {
            null
        } finally {
            timer?.cancel()
            activeSearch.set(NO_SEARCH)
        }
    }

    override fun searchStatus(): SearchStatus? {
        val report = LongArray(SearchStatus.REPORT_VALUES)
        return try {
            if (EdaxNative.nativeReport(report)) SearchStatus.fromReport(report) else null
        } catch (ignored: LinkageError) {
            null
        }
    }

    override fun stop() {
        val id = activeSearch.get()
        if (id == NO_SEARCH) return
        // Repeats until that search returns, in case the stop lands before it has really begun.
        stopperScope.launch {
            while (activeSearch.get() == id) {
                try {
                    EdaxNative.nativeStop()
                } catch (ignored: LinkageError) {
                    return@launch
                }
                delay(STOP_RETRY_MS)
            }
        }
    }

    override fun moveNow() {
        val id = activeSearch.get()
        if (id != NO_SEARCH) moveNow(id)
    }

    private fun moveNow(id: Long) {
        cutShort.set(id)
        // Repeats until that search returns, in case the call lands before it has really begun.
        stopperScope.launch {
            while (activeSearch.get() == id) {
                try {
                    EdaxNative.nativeMoveNow()
                } catch (ignored: LinkageError) {
                    return@launch
                }
                delay(STOP_RETRY_MS)
            }
        }
    }

    override fun release() {
        engineScope.launch {
            if (!initialized) return@launch
            initialized = false
            try {
                EdaxNative.nativeRelease()
            } catch (ignored: LinkageError) {
                // Nothing was loaded, so there is nothing to free.
            }
        }
    }

    private fun ensureInitialized(): Boolean {
        if (initialized) return true
        initialized = try {
            EdaxNative.nativeInit(extractEval().absolutePath)
        } catch (ignored: IOException) {
            false
        } catch (ignored: LinkageError) {
            false
        }
        return initialized
    }

    private fun extractEval(): File {
        val target = File(context.filesDir, EVAL_ASSET)
        if (target.length() == assetLength()) return target
        val temp = File(context.filesDir, "$EVAL_ASSET.tmp")
        context.assets.open(EVAL_ASSET).use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        }
        target.delete()
        if (!temp.renameTo(target)) throw IOException("Could not store $EVAL_ASSET")
        return target
    }

    private fun assetLength(): Long = try {
        context.assets.openFd(EVAL_ASSET).use { it.length }
    } catch (ignored: IOException) {
        // openFd only works on assets stored uncompressed.
        context.assets.open(EVAL_ASSET).use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
            }
            total
        }
    }

    private companion object {
        const val EVAL_ASSET = "eval.dat"
        const val NO_SEARCH = 0L
        const val STOP_RETRY_MS = 10L
        const val STACK_BYTES = 8L * 1024L * 1024L
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_RANKED_MOVES = 5
        const val MAX_SCORED_MOVES = 60
        const val ALL_MOVES_LOSS = 128
        const val REVIEW_VALUES = 3

        // The native engine is one set of globals per process, so every instance shares this thread.
        val dispatcher = Executors.newSingleThreadExecutor { task ->
            Thread(null, task, "offline-othello-engine", STACK_BYTES).apply { isDaemon = true }
        }.asCoroutineDispatcher()

        // Only touched on the engine thread.
        var initialized = false
    }
}
