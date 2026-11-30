package app.offlineothello.engine

import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import java.io.File
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * How the phone does once every shipped puzzle at a level has been seen: builds puzzles at each level
 * with the app's own [PuzzleMaker] and its usual time budget, on the engine built to WebAssembly,
 * which searches at about the reference phone's speed on one thread, and again on a phone [SlowPhone]
 * times slower. It reports how many builds found a puzzle, how many of those are as hard as the
 * level asks rather than the closest fit, and how long they took. It only runs when asked, and writes
 * app/build/puzzlebank/phone.md:
 *
 * `gradlew :app:testDebugUnitTest --tests "*PhonePuzzleSurvey" -Pofflineothello.puzzlebank.phone=true`
 *
 * Settings: `-Pofflineothello.puzzlebank.phone.tries=` builds per level and speed (2 by default),
 * `-Pofflineothello.puzzlebank.phone.slowdowns=1,6`, how many times slower than the engine here each run is,
 * and `-Pofflineothello.puzzlebank.phone.levels=MIDGAME,OPENING_HARD` for only some levels.
 */
class PhonePuzzleSurvey {

    /**
     * A phone [factor] times slower: every search gets that much less time, and so does as much as
     * the slow phone would in its full time, and the answer then comes that much later. A node
     * budget is the same work on every phone, so a search with one keeps its limits and only waits.
     */
    private class SlowPhone(private val inner: MoveEngine, private val factor: Int) : MoveEngine by inner {
        private fun SearchLimits.slowed(): SearchLimits = if (nodes > 0L) this else copy(timeMs = (timeMs / factor).coerceAtLeast(1L))

        private suspend fun <T> slowly(work: suspend () -> T): T {
            val started = System.nanoTime()
            val result = work()
            delay((System.nanoTime() - started) / NANOS_PER_MS * (factor - 1))
            return result
        }

        override suspend fun bestMove(position: Position, limits: SearchLimits): Int? = slowly { inner.bestMove(position, limits.slowed()) }

        override suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? =
            slowly { inner.nearBestMoves(position, limits.slowed(), maxLoss) }

        override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? =
            slowly { inner.scoreMoves(position, limits.slowed()) }

        override suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview? =
            slowly { inner.reviewMove(position, limits.slowed(), square) }
    }

    @Test
    fun surveyPuzzlesBuiltOnThePhone() {
        assumeTrue("Run with -Pofflineothello.puzzlebank.phone=true", System.getProperty("offlineothello.puzzlebank.phone") != null)
        val engine = WasmEngine.startOrNull()
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        engine!!
        val tries = System.getProperty("offlineothello.puzzlebank.phone.tries")?.toInt() ?: DEFAULT_TRIES
        val slowdowns = System.getProperty("offlineothello.puzzlebank.phone.slowdowns")?.split(',')?.map { it.trim().toInt() } ?: DEFAULT_SLOWDOWNS
        val levels = System.getProperty("offlineothello.puzzlebank.phone.levels")?.split(',')?.map { PuzzleLevel.valueOf(it.trim()) }
            ?: (PuzzleLevel.entries - PuzzleLevel.DAILY)
        val report = StringBuilder("# Puzzles built on the phone\n\n")
        report.append("Builds per level: $tries, each with the app's budget of ${PuzzleMaker.BUDGET_MS / MS_PER_SECOND} seconds. ")
        report.append("The fastest speed is the engine here, about the reference phone's on one thread.\n")
        try {
            runBlocking {
                for (slowdown in slowdowns) {
                    val phone = if (slowdown == 1) engine else SlowPhone(engine, slowdown)
                    report.append("\n## ${if (slowdown == 1) "Full speed" else "$slowdown times slower"}\n\n")
                    report.append("| Level | Built | As hard as the level asks | Several winning moves | Mean seconds | Longest |\n")
                    report.append("| --- | --- | --- | --- | --- | --- |\n")
                    for (level in levels) {
                        var built = 0
                        var fitting = 0
                        var several = 0
                        val times = mutableListOf<Long>()
                        repeat(tries) { attempt ->
                            val started = System.nanoTime()
                            val puzzle = PuzzleMaker(phone, Random(attempt + 1)).make(level)
                            times += (System.nanoTime() - started) / NANOS_PER_MS
                            if (puzzle != null && PuzzleMaker.isFair(level, puzzle.position, puzzle.moves)) {
                                built++
                                if (level.accepts(puzzle) && PuzzleMaker.fitsLevel(level, puzzle.position, puzzle.moves)) fitting++
                                if (puzzle.winning.size > 1) several++
                            }
                        }
                        report.append(
                            "| ${level.kind.label} ${level.label} | $built/$tries | $fitting | $several | %.1f | %.1f |\n".format(
                                times.average() / MS_PER_SECOND, times.max() / MS_PER_SECOND.toDouble(),
                            ),
                        )
                    }
                    // The daily puzzle past the shipped ones, which has no time budget at all.
                    report.append("\nDaily puzzles past the bank, built from their dates alone:\n\n")
                    for (date in DAILY_DATES) {
                        val started = System.nanoTime()
                        val puzzle = PuzzleMaker(phone, Random(1)).makeDaily(date.toEpochDay())
                        val seconds = (System.nanoTime() - started) / NANOS_PER_MS / MS_PER_SECOND.toDouble()
                        report.append("- $date: %s in %.1f seconds\n".format(if (puzzle != null) "built, theme ${puzzle.theme}" else "none", seconds))
                    }
                }
            }
        } finally {
            engine.close()
        }
        val project = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/wasm-engine").exists() }
        File(project, "app/build/puzzlebank/phone.md").apply { parentFile.mkdirs() }.writeText(report.toString())
        println(report)
    }

    private companion object {
        const val DEFAULT_TRIES = 2
        val DEFAULT_SLOWDOWNS = listOf(1, 6)
        val DAILY_DATES = listOf(LocalDate.of(2033, 1, 1), LocalDate.of(2034, 6, 15), LocalDate.of(2040, 2, 29))
        const val NANOS_PER_MS = 1_000_000L
        const val MS_PER_SECOND = 1_000L
    }
}
