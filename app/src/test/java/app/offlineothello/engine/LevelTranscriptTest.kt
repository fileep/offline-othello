package app.offlineothello.engine

import app.offlineothello.game.Difficulties
import app.offlineothello.game.Squares
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Writes self-play games of the levels, each level against itself with different seeds, for rating
 * the levels against human tournament games (tools/level-calibration.md). Each side is the app's real
 * move picker on the engine built to WebAssembly, exactly as [Contenders.level] plays it in the ladder:
 * the level's handicaps, the opening book, and at most five ranked moves. It only runs when asked:
 *
 * `gradlew :app:testDebugUnitTest --tests "*LevelTranscriptTest" -Pofflineothello.transcripts=true
 *  -Pofflineothello.transcripts.levels=1-18 -Pofflineothello.transcripts.games=20`
 *
 * Settings: levels (as `1-18` or `19,20,22`), games per level, workers (each with two engines), seed,
 * and out, the CSV to append to (build/calibration/levels.csv by default). Games are played game by
 * game across all the levels, so a run cut short still covers every level.
 */
class LevelTranscriptTest {

    private fun setting(name: String): String? = System.getProperty("offlineothello.transcripts.$name")

    @Test
    fun writeSelfPlayTranscripts() {
        assumeTrue("Run with -Pofflineothello.transcripts=true", System.getProperty("offlineothello.transcripts") != null)
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", WasmEngine.startOrNull()?.also { it.close() } != null)
        val levels = levelsOf(setting("levels") ?: "1-18")
        val games = setting("games")?.toInt() ?: 10
        val workers = setting("workers")?.toInt() ?: 2
        val seed = setting("seed")?.toInt() ?: 1
        val out = File(setting("out") ?: "build/calibration/levels.csv").absoluteFile
        out.parentFile?.mkdirs()
        if (!out.exists()) out.writeText("level,game,seed,margin,ms,moves,sources\n")

        val engines = mutableListOf<WasmEngine>()
        val local = ThreadLocal<Pair<WasmEngine, WasmEngine>>()
        fun enginesHere() = local.get() ?: synchronized(engines) {
            (checkNotNull(WasmEngine.startOrNull()) to checkNotNull(WasmEngine.startOrNull())).also {
                engines += it.first
                engines += it.second
                local.set(it)
            }
        }

        val pool = Executors.newFixedThreadPool(workers)
        val jobs = (0 until games).flatMap { game ->
            levels.map { stop ->
                pool.submit {
                    val difficulty = Difficulties.forStop(stop)
                    val gameSeed = seed * 1_000_000 + stop * 1_000 + game * 2
                    val moves = StringBuilder()
                    val sources = StringBuilder()
                    fun side(engine: MoveEngine, sideSeed: Int): Player {
                        val picker = MovePicker(PhoneRanking(engine), Random(sideSeed), Contenders.book)
                        return Player { position ->
                            val pick = picker.pick(position, difficulty)
                            moves.append(Squares.name(pick.square))
                            sources.append(SOURCE_CODES[pick.source] ?: 'X')
                            pick.square
                        }
                    }
                    val (black, white) = enginesHere()
                    val started = System.nanoTime()
                    val margin = runBlocking { Tournament.playGame(side(black, gameSeed), side(white, gameSeed + 1), emptyList()) }
                    val ms = (System.nanoTime() - started) / 1_000_000
                    synchronized(out) { out.appendText("$stop,$game,$gameSeed,$margin,$ms,$moves,$sources\n") }
                }
            }
        }
        jobs.forEach { it.get() }
        pool.shutdown()
        pool.awaitTermination(1, TimeUnit.MINUTES)
        engines.forEach { it.close() }
    }

    private fun levelsOf(text: String): List<Int> = text.split(',').flatMap { part ->
        val ends = part.trim().split('-').map(String::toInt)
        (ends.first()..ends.last()).toList()
    }

    private companion object {
        /** One letter per move for where it came from, so the transcripts show the handicaps at work. */
        val SOURCE_CODES = mapOf(
            MoveSource.SEARCH to 'S',
            MoveSource.NEAR_BEST to 'V',
            MoveSource.RANDOM to 'R',
            MoveSource.FALLBACK to 'F',
            MoveSource.BOOK to 'B',
            MoveSource.SLIP to 'L',
            MoveSource.ONLY_MOVE to 'O',
            MoveSource.REPEATED to 'P',
            MoveSource.SOLVED_EARLIER to 'E',
        )
    }
}
