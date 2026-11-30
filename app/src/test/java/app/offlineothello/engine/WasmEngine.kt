package app.offlineothello.engine

import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The app's real engine source, built to WebAssembly by `tools/wasm-engine/build.ps1` and run by Node,
 * so JVM tests can play against it. It runs on one thread and a search cannot be stopped part way,
 * so [stop] and [moveNow] do nothing and every search simply runs to its node budget or time limit.
 */
class WasmEngine private constructor(private val process: Process) : MoveEngine, Closeable {

    private val input = process.outputStream.bufferedWriter()
    private val output = process.inputStream.bufferedReader()

    /** How many requests of each kind (search, rank, review, report, release) have been sent. */
    val requestCounts: MutableMap<String, Int> = java.util.concurrent.ConcurrentHashMap()

    /** Every position the engine was asked to search, in order. */
    val searched: MutableList<Position> = java.util.concurrent.CopyOnWriteArrayList()

    @Synchronized
    private fun call(request: String): String {
        requestCounts.merge(request.substringBefore(' '), 1, Int::plus)
        input.write(request)
        input.newLine()
        input.flush()
        return output.readLine() ?: error("The engine bridge exited: ${process.errorStream.bufferedReader().readText()}")
    }

    /**
     * Sends a search request unless the coroutine asking was cancelled while it waited for the engine,
     * as the app's engine thread skips one, so a stopped search cannot run after a later one.
     */
    private fun CoroutineScope.request(text: String, searching: Position? = null): String = synchronized(this@WasmEngine) {
        ensureActive()
        if (searching != null) searched += searching
        call(text)
    }

    private fun Position.args(): String =
        "${java.lang.Long.toHexString(player)} ${java.lang.Long.toHexString(opponent)}"

    private fun SearchLimits.args(): String = "$level $timeMs $hashBits"

    override suspend fun bestMove(position: Position, limits: SearchLimits): Int? = withContext(Dispatchers.IO) {
        request("search ${position.args()} ${limits.args()} ${limits.nodes}", position).toInt().takeIf { it in 0..63 }
    }

    override suspend fun search(position: Position, limits: SearchLimits): SearchResult? = withContext(Dispatchers.IO) {
        // Held together so no other request can slip in between the search and its report.
        synchronized(this@WasmEngine) {
            request("search ${position.args()} ${limits.args()} ${limits.nodes}", position).toInt().takeIf { it in 0..63 }
                ?.let { SearchResult(it, searchStatus()) }
        }
    }

    override suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? =
        rank(position, limits, maxLoss)

    override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? =
        rank(position, limits, ALL_MOVES_LOSS)

    private suspend fun rank(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? =
        withContext(Dispatchers.IO) {
            val values = request("rank ${position.args()} ${limits.args()} $maxLoss ${limits.nodes}").split(' ').map(String::toInt)
            if (values[0] < 1) null else List(values[0]) { RankedMove(values[1 + 2 * it], values[2 + 2 * it]) }
        }

    override suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview? =
        withContext(Dispatchers.IO) {
            val values = request("review ${position.args()} ${limits.args()} $square ${limits.nodes}").split(' ').map(String::toInt)
            if (values.size != 3) null else MoveReview(values[0], values[1], values[2])
        }

    override fun searchStatus(): SearchStatus? {
        val answer = call("report")
        if (answer == "none") return null
        return SearchStatus.fromReport(answer.split(' ').map { it.toDouble().toLong() }.toLongArray())
    }

    override fun stop() = Unit

    override fun moveNow() = Unit

    override fun release() {
        call("release")
    }

    override fun close() {
        input.close()
        process.waitFor(5, TimeUnit.SECONDS)
        process.destroy()
    }

    companion object {
        private const val ALL_MOVES_LOSS = 128

        /** Starts the engine, or returns null when engine.wasm has not been built or Node is missing. */
        fun startOrNull(): WasmEngine? {
            val project = generateSequence(File("").absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "tools/wasm-engine/engine.wasm").exists() } ?: return null
            val bridge = File(project, "tools/wasm-engine/bridge.mjs")
            val weights = File(project, "app/src/main/assets/eval.dat")
            return try {
                WasmEngine(ProcessBuilder("node", bridge.path, weights.path).start())
            } catch (ignored: java.io.IOException) {
                null
            }
        }
    }
}
