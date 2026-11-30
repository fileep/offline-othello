package app.offlineothello.engine

import app.offlineothello.game.Difficulties
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Checks the shipped bank's difficulties against players it was not graded by: the app's own levels,
 * each picking with its handicaps exactly as it plays a game, on the engine built to WebAssembly. A
 * level's rating comes from tools/level-calibration.md, so the share of each puzzle level that each
 * playing level solves says how hard the puzzles are for people of that rating. It only runs when
 * asked, and writes app/build/puzzlebank/audit.md:
 *
 * `gradlew :app:testDebugUnitTest --tests "*PuzzleBankAudit" -Pofflineothello.puzzlebank.audit=true`
 *
 * Settings (each `-Pofflineothello.puzzlebank.audit.<name>=`): puzzles per level (40), tries per puzzle and
 * playing level (5), and workers (4).
 */
class PuzzleBankAudit {

    private fun setting(name: String): String? = System.getProperty("offlineothello.puzzlebank.audit.$name")

    @Test
    fun auditPuzzleBank() {
        assumeTrue("Run with -Pofflineothello.puzzlebank.audit=true", System.getProperty("offlineothello.puzzlebank.audit") != null)
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", WasmEngine.startOrNull()?.also { it.close() } != null)
        val perLevel = setting("puzzles")?.toInt() ?: 40
        val tries = setting("tries")?.toInt() ?: 5
        val workers = setting("workers")?.toInt() ?: 4
        val project = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/wasm-engine").exists() }
        val bank = File(project, "app/src/main/assets/${PuzzleBank.ASSET}").inputStream().use(PuzzleBank::read)

        val groups = (PuzzleLevel.entries - PuzzleLevel.DAILY).associateWith { level ->
            (0 until bank.count(level)).mapNotNull { bank.puzzle(level, it) }
        } + (PuzzleLevel.DAILY to bank.dailyDays.mapNotNull(bank::daily))

        val engines = mutableListOf<WasmEngine>()
        val local = ThreadLocal<WasmEngine>()
        fun engineHere() = local.get() ?: synchronized(engines) { checkNotNull(WasmEngine.startOrNull()).also { engines += it; local.set(it) } }
        val executor = Executors.newFixedThreadPool(workers)

        val rows = groups.map { (level, puzzles) ->
            // An even spread over the level, so the sample covers all of it.
            val step = (puzzles.size / perLevel).coerceAtLeast(1)
            val sample = puzzles.filterIndexed { index, _ -> index % step == 0 }.take(perLevel)
            val solves = sample.mapIndexed { index, puzzle ->
                executor.submit<Map<Int, Int>> {
                    val engine = engineHere()
                    runBlocking {
                        STOPS.associateWith { stop ->
                            (0 until tries).count { attempt ->
                                val picker = MovePicker(PhoneRanking(engine), Random(index * 1_000 + stop * 10 + attempt))
                                puzzle.wins(picker.pick(puzzle.position, Difficulties.forStop(stop)).square)
                            }
                        }
                    }
                }
            }.map { it.get() }
            Row(level, puzzles, sample.size, STOPS.associateWith { stop -> solves.sumOf { it.getValue(stop) } * 100.0 / (sample.size * tries) })
        }
        executor.shutdown()
        executor.awaitTermination(1, TimeUnit.MINUTES)
        engines.forEach { it.close() }

        val report = buildString {
            appendLine("# Puzzle bank audit")
            appendLine()
            appendLine("Grading, as measured when the bank was built, and how often the app's levels solve each puzzle level.")
            appendLine("Depth is the shallowest engine level from which every deeper one finds the answer; a rule of thumb")
            appendLine("finds the answer when every move it likes wins, and leads astray when none does. Against beginners: a")
            appendLine("winning move sits beside an empty corner or hands one over. Odd board: early, lopsided or nearly wiped out")
            appendLine("(tools/puzzle-difficulty.md).")
            appendLine()
            appendLine(
                "| Level | Puzzles | Depth: mean (range) | Rating: mean | A rule of thumb finds it | One leads astray | " +
                    "Several winning moves | Exact | Against beginners | Odd board |",
            )
            appendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
            for (row in rows) {
                val grades = row.puzzles.mapNotNull { it.grade }
                fun share(test: (PuzzleGrade) -> Boolean) = "%.0f%%".format(grades.count(test) * 100.0 / grades.size.coerceAtLeast(1))
                fun count(test: (Puzzle) -> Boolean) = "%.0f%%".format(row.puzzles.count(test) * 100.0 / row.puzzles.size)
                appendLine(
                    "| ${row.name} | ${row.puzzles.size} | %.1f (%d-%d) | %.0f | %s | %s | %s | %s | %s | %s |".format(
                        grades.map { it.depth }.average(), grades.minOf { it.depth }, grades.maxOf { it.depth },
                        row.puzzles.map { it.rating }.average(),
                        share { it.instincts.isNotEmpty() }, share { it.traps.isNotEmpty() },
                        count { it.winning.size > 1 }, count { it.exact },
                        count { puzzle -> puzzle.winning.any { HumanScale.againstBeginners(puzzle.position, it.square) } },
                        count { HumanScale.oddBoard(it.position) },
                    ),
                )
            }
            appendLine()
            appendLine("Each rule of thumb: the share of puzzles it finds, and in brackets the share it leads astray.")
            appendLine()
            appendLine("| Level | " + Instinct.entries.joinToString(" | ") { it.label } + " |")
            appendLine("| --- | " + Instinct.entries.joinToString(" | ") { "---" } + " |")
            for (row in rows) {
                val grades = row.puzzles.mapNotNull { it.grade }
                appendLine(
                    "| ${row.name} | " + Instinct.entries.joinToString(" | ") { instinct ->
                        "%.0f%% (%.0f%%)".format(
                            grades.count { instinct in it.instincts } * 100.0 / grades.size,
                            grades.count { instinct in it.traps } * 100.0 / grades.size,
                        )
                    } + " |",
                )
            }
            appendLine()
            appendLine("Solved by the app's levels, $tries tries at each of up to $perLevel puzzles per level, with every handicap on.")
            appendLine("Level ratings from tools/level-calibration.md: " + STOPS.joinToString(", ") { "$it about ${STOP_RATINGS.getValue(it)}" } + ".")
            appendLine()
            appendLine("| Level | Sample | " + STOPS.joinToString(" | ") { "Level $it" } + " |")
            appendLine("| --- | --- | " + STOPS.joinToString(" | ") { "---" } + " |")
            for (row in rows) {
                appendLine("| ${row.name} | ${row.sample} | " + STOPS.joinToString(" | ") { "%.0f%%".format(row.solved.getValue(it)) } + " |")
            }
            appendLine()
            appendLine("Themes:")
            appendLine()
            for (row in rows) {
                val themes = row.puzzles.groupingBy { it.theme?.label ?: "none" }.eachCount().entries.sortedByDescending { it.value }
                appendLine("- ${row.name}: " + themes.joinToString(", ") { "${it.key} ${it.value}" })
            }
        }
        val out = File(project, "app/build/puzzlebank/audit.md")
        out.parentFile.mkdirs()
        out.writeText(report)
        println(report)
    }

    private class Row(val level: PuzzleLevel, val puzzles: List<Puzzle>, val sample: Int, val solved: Map<Int, Double>) {
        val name: String get() = if (level == PuzzleLevel.DAILY) "Daily" else "${level.kind.label} ${level.label}"
    }

    private companion object {
        /** Playing levels from beginner to grandmaster. */
        val STOPS = listOf(5, 10, 15, 20, 25)

        /** Their measured ratings, rounded (tools/level-calibration.md). */
        val STOP_RATINGS = mapOf(5 to 830, 10 to 1_380, 15 to 1_650, 20 to 2_010, 25 to 2_440)
    }
}
