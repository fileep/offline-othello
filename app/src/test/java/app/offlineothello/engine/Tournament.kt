package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Difficulty
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.runBlocking

/** One side of a game: the square it plays in a position where it has a legal move. */
fun interface Player {
    suspend fun move(position: Position): Int
}

/**
 * Someone to play games against. [create] makes a fresh player for one game from the engine given
 * to that side and the game's seed, so every game is a new game for it.
 */
class Contender(val name: String, val create: (MoveEngine, Int) -> Player)

/** The app's levels, and reference opponents written here so nothing is downloaded. */
object Contenders {

    fun level(stop: Int) = level(Difficulties.forStop(stop), "Level $stop")

    fun level(difficulty: Difficulty, name: String) = Contender(name) { engine, seed ->
        val picker = MovePicker(PhoneRanking(engine), Random(seed), book)
        Player { position -> picker.pick(position, difficulty).square }
    }

    /** The app's opening book, read once from its asset, which the strong levels open from as on the phone. */
    internal val book: OpeningBook? by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/${AssetOpeningBook.ASSET}") }
            .firstOrNull { it.exists() }
            ?.inputStream()?.use { AssetOpeningBook.read(it) }
    }

    /** Edax at a fixed level, with no handicaps: its full evaluation looking [level] moves ahead. */
    fun edax(level: Int) = Contender("Edax level $level") { engine, _ ->
        val limits = SearchLimits(level = level, threads = 1, hashBits = 16, timeMs = 600_000L)
        Player { position -> checkNotNull(engine.bestMove(position, limits)) }
    }

    val random = Contender("Random mover") { _, seed ->
        val random = Random(seed)
        Player { position -> position.legalSquares().random(random) }
    }

    /** Flips the most discs, the first thing a new player tries. */
    val greedy = Contender("Greedy") { _, seed -> bestBy(Random(seed)) { position, square -> position.flips(square).countOneBits() } }

    /** The classic table of square values: corners high, the squares beside them low, edges good. */
    val positional = Contender("Positional") { _, seed ->
        bestBy(Random(seed)) { position, square ->
            val after = position.play(square)
            val mine = if (position.sideToMove == Disc.BLACK) after.black else after.white
            val theirs = if (position.sideToMove == Disc.BLACK) after.white else after.black
            Squares.list(mine).sumOf { SQUARE_VALUES[it] } - Squares.list(theirs).sumOf { SQUARE_VALUES[it] }
        }
    }

    /** Keeps its own moves many and the opponent's few, and takes corners. */
    val mobility = Contender("Mobility") { _, seed ->
        bestBy(Random(seed)) { position, square ->
            val after = position.play(square)
            val mine = if (position.sideToMove == Disc.BLACK) after.black else after.white
            val theirs = if (position.sideToMove == Disc.BLACK) after.white else after.black
            val corners = (mine and CORNERS).countOneBits() - (theirs and CORNERS).countOneBits()
            CORNER_WORTH * corners + Bitboards.legalMoves(mine, theirs).countOneBits() - Bitboards.legalMoves(theirs, mine).countOneBits()
        }
    }

    val baselines: List<Contender> = listOf(random, greedy, positional, mobility, edax(1), edax(2), edax(3), edax(4), edax(6), edax(8), edax(10))

    private const val CORNER_WORTH = 10
    private val CORNERS = Squares.bit(0) or Squares.bit(7) or Squares.bit(56) or Squares.bit(63)

    /** A widely used weighting, as in many textbook programs. */
    private val SQUARE_VALUES = intArrayOf(
        100, -20, 10, 5, 5, 10, -20, 100,
        -20, -50, -2, -2, -2, -2, -50, -20,
        10, -2, -1, -1, -1, -1, -2, 10,
        5, -2, -1, -1, -1, -1, -2, 5,
        5, -2, -1, -1, -1, -1, -2, 5,
        10, -2, -1, -1, -1, -1, -2, 10,
        -20, -50, -2, -2, -2, -2, -50, -20,
        100, -20, 10, 5, 5, 10, -20, 100,
    )

    /** Plays a move [value] rates highest, a random one of them when several tie. */
    private fun bestBy(random: Random, value: (Position, Int) -> Int) = Player { position ->
        val rated = position.legalSquares().map { it to value(position, it) }
        val top = rated.maxOf { it.second }
        rated.filter { it.second == top }.random(random).first
    }
}

/**
 * Ranks moves the way the phone's engine does: at most five near-best moves come back, while the
 * WebAssembly bridge returns every one, which would make variety and slips choose differently.
 */
class PhoneRanking(private val engine: MoveEngine) : MoveEngine by engine {
    override suspend fun search(position: Position, limits: SearchLimits): SearchResult? = engine.search(position, limits)

    override suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>? =
        engine.nearBestMoves(position, limits, maxLoss)?.take(PHONE_RANKED_MOVES)

    private companion object {
        /** MAX_RANKED_MOVES in EdaxEngine. */
        const val PHONE_RANKED_MOVES = 5
    }
}

/** [margin] is Black's discs minus White's at the end. */
data class GameResult(val black: String, val white: String, val margin: Int, val opening: Int) {
    fun pointsFor(name: String): Double {
        val signed = if (name == black) margin else -margin
        return if (signed > 0) 1.0 else if (signed == 0) 0.5 else 0.0
    }
}

/**
 * Plays games on [workers] threads, each with its own pair of engines so the two sides never share a
 * hash table, as on the phone. Every pairing plays each opening twice, once with each color.
 */
class Tournament(
    private val workers: Int,
    private val newEngine: () -> MoveEngine,
    /** Empties each engine's hash table before a game, so games repeat exactly. Slower. */
    private val freshHash: Boolean = false,
) : Closeable {

    private val engines = mutableListOf<MoveEngine>()
    private val local = ThreadLocal<Pair<MoveEngine, MoveEngine>>()

    private fun enginesHere(): Pair<MoveEngine, MoveEngine> = local.get() ?: synchronized(engines) {
        (newEngine() to newEngine()).also {
            engines += it.first
            engines += it.second
            local.set(it)
        }
    }

    fun play(
        pairings: List<Pair<Contender, Contender>>,
        openings: List<List<Int>>,
        onResult: (GameResult) -> Unit = {},
    ): List<GameResult> {
        val pool = Executors.newFixedThreadPool(workers)
        val jobs = pairings.flatMapIndexed { pairIndex, (first, second) ->
            openings.indices.flatMap { opening ->
                val seed = pairIndex * 1_000 + opening * 2
                listOf(first to second, second to first).mapIndexed { swap, (black, white) ->
                    pool.submit<GameResult> {
                        val (blackEngine, whiteEngine) = enginesHere()
                        if (freshHash) {
                            blackEngine.release()
                            whiteEngine.release()
                        }
                        val margin = runBlocking {
                            playGame(
                                black.create(blackEngine, seed + swap),
                                white.create(whiteEngine, seed + swap + 500),
                                openings[opening],
                            )
                        }
                        GameResult(black.name, white.name, margin, opening).also { synchronized(this) { onResult(it) } }
                    }
                }
            }
        }
        val results = jobs.map { it.get() }
        pool.shutdown()
        pool.awaitTermination(1, TimeUnit.MINUTES)
        return results
    }

    override fun close() {
        engines.forEach { (it as? Closeable)?.close() }
    }

    companion object {
        /** Black's margin at the end of a game from [opening], with each side asked for its moves. */
        suspend fun playGame(black: Player, white: Player, opening: List<Int>): Int {
            var position = Position.START
            for (move in opening) position = position.play(move)
            while (!position.isGameOver) {
                if (position.mustPass) {
                    position = position.pass()
                    continue
                }
                val move = if (position.sideToMove == Disc.BLACK) black.move(position) else white.move(position)
                check(position.isLegal(move)) { "illegal ${Squares.name(move)} in $position" }
                position = position.play(move)
            }
            return position.blackCount - position.whiteCount
        }

        /** [count] different openings of [plies] random moves each. */
        fun openings(count: Int, plies: Int, seed: Int): List<List<Int>> {
            val random = Random(seed)
            val found = LinkedHashSet<List<Int>>()
            while (found.size < count) {
                var position = Position.START
                found += List(plies) { position.legalSquares().random(random).also { position = position.play(it) } }
            }
            return found.toList()
        }

        /** Points for [name] over the games between it and [other]. */
        fun score(results: List<GameResult>, name: String, other: String): Pair<Double, Int> {
            val games = results.filter { (it.black == name && it.white == other) || (it.black == other && it.white == name) }
            return games.sumOf { it.pointsFor(name) } to games.size
        }

        /**
         * Elo ratings that best explain [results], with [anchor] at 0. A weak pull toward the anchor
         * keeps a player that won or lost every game at a finite rating.
         */
        fun ratings(results: List<GameResult>, anchor: String): Map<String, Double> {
            val names = results.flatMap { listOf(it.black, it.white) }.distinct()
            val index = names.withIndex().associate { it.value to it.index }
            val rating = DoubleArray(names.size)
            val scale = ln(10.0) / ELO_DIVISOR
            val pull = 1.0 / PRIOR_SPREAD.pow(2)
            // Damped Newton steps, one rating at a time on the diagonal, from the log-likelihood.
            repeat(RATING_ROUNDS) {
                val slope = DoubleArray(names.size) { -rating[it] * pull }
                val bend = DoubleArray(names.size) { pull }
                for (game in results) {
                    val b = index.getValue(game.black)
                    val w = index.getValue(game.white)
                    val expected = 1.0 / (1.0 + exp((rating[w] - rating[b]) * scale))
                    val surprise = (game.pointsFor(game.black) - expected) * scale
                    val curvature = scale * scale * expected * (1.0 - expected)
                    slope[b] += surprise
                    slope[w] -= surprise
                    bend[b] += curvature
                    bend[w] += curvature
                }
                for (i in rating.indices) rating[i] += DAMPING * slope[i] / bend[i]
            }
            val zero = rating[index.getValue(anchor)]
            return names.associateWith { rating[index.getValue(it)] - zero }
        }

        private const val ELO_DIVISOR = 400.0
        private const val PRIOR_SPREAD = 800.0
        private const val RATING_ROUNDS = 2_000
        private const val DAMPING = 0.5
    }
}
