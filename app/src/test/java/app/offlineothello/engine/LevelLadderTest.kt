package app.offlineothello.engine

import app.offlineothello.game.Difficulties
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Places every level on a ladder with the reference opponents in [Contenders], by playing them with
 * the real engine built to WebAssembly (tools/wasm-engine). It takes from minutes to hours, so it only
 * runs when asked, for example with
 * `gradlew :app:testDebugUnitTest --tests "*LevelLadderTest" -Pofflineothello.ladder=true -Pofflineothello.ladder.top=22`.
 * The games and the table go to app/build/ladder; tools/level-ladder.md keeps the last full table.
 *
 * Each level meets the two levels below it and the reference opponents, and the reference opponents
 * meet each other, each pairing playing every opening once with each color. Levels from
 * offlineothello.ladder.costly up meet only the strongest reference opponents, and over fewer openings,
 * since a WebAssembly search is many times slower than the phone's. With offlineothello.ladder.old=1 the
 * middle tiers of the old scale of 100 play the reference opponents too, for comparison.
 */
class LevelLadderTest {

    private fun setting(name: String, default: Int): Int = System.getProperty("offlineothello.ladder.$name")?.toInt() ?: default

    /** A middle tier of the old scale of 100 as it played: uncapped slips, and the search and variety it had. */
    private fun oldTier(oldStop: Int, newStop: Int, level: Int, slip: Int, variety: Int, discs: Int): Contender {
        val now = Difficulties.forStop(newStop)
        val old = now.copy(
            level = level, nextLevelPercent = 0, randomPercent = 0, slipPercent = slip, slipMaxLoss = Difficulties.UNCAPPED,
            varietyPercent = variety, varietyDiscs = discs,
        )
        return Contenders.level(old, "Old $oldStop ${now.name}")
    }

    @Test
    fun placeEveryLevelOnTheLadder() {
        assumeTrue("Run with -Pofflineothello.ladder=true", System.getProperty("offlineothello.ladder") != null)
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", WasmEngine.startOrNull()?.also { it.close() } != null)
        val bottom = setting("bottom", 1)
        val top = setting("top", 22)
        val costly = setting("costly", 19)
        val openings = Tournament.openings(setting("openings", 8), plies = 4, seed = 42)
        val costlyOpenings = openings.take(setting("costlyOpenings", 4))
        val output = File("build/ladder").apply { mkdirs() }
        val log = File(output, "games.csv").apply { writeText("black,white,margin,opening\n") }

        val thinking = ConcurrentHashMap<String, AtomicLong>()
        val moves = ConcurrentHashMap<String, AtomicInteger>()
        fun timed(contender: Contender) = Contender(contender.name) { engine, seed ->
            val player = contender.create(engine, seed)
            Player { position ->
                val started = System.nanoTime()
                player.move(position).also {
                    thinking.getOrPut(contender.name) { AtomicLong() }.addAndGet(System.nanoTime() - started)
                    moves.getOrPut(contender.name) { AtomicInteger() }.incrementAndGet()
                }
            }
        }
        val baselines = Contenders.baselines.map(::timed)
        // Edax level 10 is only for placing the costly levels.
        val everyday = baselines.dropLast(1)
        val strongest = baselines.takeLast(STRONG_BASELINES)
        val levels = (maxOf(1, bottom - 2)..top).associateWith { timed(Contenders.level(it)) }
        val old = if (setting("old", 0) == 1) {
            listOf(oldTier(28, 6, 2, 6, 50, 8), oldTier(37, 10, 3, 2, 40, 6), oldTier(46, 13, 5, 0, 30, 3), oldTier(55, 16, 8, 0, 25, 2)).map(::timed)
        } else {
            emptyList()
        }

        val cheap = mutableListOf<Pair<Contender, Contender>>()
        val dear = mutableListOf<Pair<Contender, Contender>>()
        if (setting("baselines", 1) == 1) {
            for ((i, first) in baselines.withIndex()) for (second in baselines.drop(i + 1)) cheap += first to second
        }
        for (stop in bottom..top) {
            val level = levels.getValue(stop)
            val pairings = (if (stop >= costly) dear else cheap)
            for (below in listOf(stop - 1, stop - 2)) levels[below]?.let { pairings += level to it }
            for (baseline in if (stop >= costly) strongest else everyday) pairings += level to baseline
        }
        for (tier in old) for (baseline in everyday) cheap += tier to baseline

        val results = Tournament(setting("workers", 6), { checkNotNull(WasmEngine.startOrNull()) }).use { tournament ->
            val record = { game: GameResult -> log.appendText("${game.black},${game.white},${game.margin},${game.opening}\n") }
            tournament.play(cheap, openings, record) + tournament.play(dear, costlyOpenings, record)
        }

        val names = baselines.map { it.name } + (bottom..top).map { "Level $it" } + old.map { it.name }
        val table = ladderTable(results, baselines.map { it.name }, names) { name ->
            val count = moves[name]?.get() ?: 0
            if (count == 0) 0.0 else thinking.getValue(name).get() / 1_000_000.0 / count
        }
        File(output, "ladder.md").writeText(table)
        println(table)
    }

    private fun ladderTable(results: List<GameResult>, baselines: List<String>, names: List<String>, msPerMove: (String) -> Double): String {
        val ratings = Tournament.ratings(results, anchor = Contenders.random.name)
        fun percent(name: String, other: String): String {
            val (points, games) = Tournament.score(results, name, other)
            return if (games == 0) "" else "%d".format(Locale.US, Math.round(100 * points / games))
        }
        val short = baselines.map { name -> name.removePrefix("Edax level ").let { if (it.length <= 2) "E$it" else it } }
        val header = listOf("Player", "Elo", "Games", "WASM ms/move") + short + "vs 1 below"
        val rows = names.filter { it in ratings }.map { name ->
            val games = results.count { it.black == name || it.white == name }
            val below = name.removePrefix("Level ").toIntOrNull()?.let { percent(name, "Level ${it - 1}") }.orEmpty()
            listOf(name, "%.0f".format(Locale.US, ratings.getValue(name)), "$games", "%.0f".format(Locale.US, msPerMove(name))) +
                baselines.map { percent(name, it) } + below
        }
        return (listOf(header, header.map { "---" }) + rows).joinToString("\n") { "| " + it.joinToString(" | ") + " |" } +
            "\n\nScores are the row player's points per hundred games against each column, draws counting half.\n"
    }

    private companion object {
        /** Edax levels 6, 8 and 10. */
        const val STRONG_BASELINES = 3
    }
}
