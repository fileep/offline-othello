package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Difficulty
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import kotlin.coroutines.coroutineContext
import kotlin.random.Random
import kotlinx.coroutines.ensureActive

interface MoveEngine {
    /** Best square for the side to move, or null if stopped or unavailable. */
    suspend fun bestMove(position: Position, limits: SearchLimits): Int?

    /**
     * [bestMove] with the status of that same search. Engines that can should read the status
     * before another search can start, since the default here reads it afterwards.
     */
    suspend fun search(position: Position, limits: SearchLimits): SearchResult? =
        bestMove(position, limits)?.let { SearchResult(it, searchStatus()) }

    /** Moves scoring within [maxLoss] discs of the best, best first, or null if stopped or unavailable. */
    suspend fun nearBestMoves(position: Position, limits: SearchLimits, maxLoss: Int): List<RankedMove>?

    /** Every legal move that could be scored in the time allowed, best first, or null if stopped or unavailable. */
    suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>?

    /** How [square] compares with the best move in [position], or null if stopped or unavailable. */
    suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview?

    /** What the running or latest search has found, or null before the first. Safe to call from any thread. */
    fun searchStatus(): SearchStatus?

    /** Aborts any running search. Safe to call from any thread at any time. */
    fun stop()

    /**
     * Ends the running search early but keeps its best move so far, which that search then returns,
     * marked not [SearchResult.complete]. Safe to call from any thread at any time.
     */
    fun moveNow()

    /** Frees engine memory. The next search loads whatever it needs again. */
    fun release()

    /**
     * With battery saver on, searches use at most [DeviceLimits.BATTERY_SAVER_THREADS] threads. A
     * level's node budget, and so its strength, stays the same.
     */
    fun setBatterySaver(on: Boolean) {}
}

data class RankedMove(val square: Int, val score: Int)

data class MoveReview(val best: Int, val bestScore: Int, val playedScore: Int) {
    val discsLost: Int get() = bestScore - playedScore
}

/** [complete] is false for a search told to move before it finished, so its answer is not remembered. */
data class SearchResult(val move: Int, val status: SearchStatus?, val complete: Boolean = true)

/** How the engine chose its move, for anyone watching it think. */
enum class MoveSource {
    SEARCH,
    NEAR_BEST,
    RANDOM,
    FALLBACK,
    BOOK,

    /** A search finished on the player's turn. */
    PONDERED,

    /** A search started on the player's turn and finished on the engine's. */
    PONDER_CONTINUED,

    /** A later position on the line of an earlier exact solve. */
    SOLVED_EARLIER,

    /** The same position searched the same way before. */
    REPEATED,

    /** The player asked for the move before the search finished. */
    HURRIED,

    /** The only legal move, played without a search. */
    ONLY_MOVE,

    /** A clearly worse move played on purpose, the weakest levels' handicap. */
    SLIP,
}

/**
 * [status] is the search behind the move, when the picker knows it. [bookBest] is the book's
 * own first choice for a move from the opening book.
 */
data class Pick(
    val square: Int,
    val engineAvailable: Boolean,
    val source: MoveSource = MoveSource.SEARCH,
    val status: SearchStatus? = null,
    val bookBest: RankedMove? = null,
)

/**
 * The dice for one engine move, rolled ahead of time so a search on the player's turn can use
 * the limits the move itself will use. [slip] asks for a deliberate mistake. [symmetry] is the
 * rotation or reflection an opening search sees the board through, so equal moves vary.
 */
data class MovePlan(
    val random: Boolean,
    val nextLevel: Boolean,
    val variety: Boolean,
    val book: Boolean,
    val slip: Boolean = false,
    val symmetry: Int = 0,
)

/**
 * A snapshot of one search. [depth] is -1 until the first iteration has reported. [cutShort] marks
 * a finished search that ran out of budget part way through its deepest iteration, whose result
 * is then only the best found so far.
 */
data class SearchStatus(
    val running: Boolean,
    val depth: Int,
    val confidence: Int,
    val score: Int,
    val move: Int?,
    val nodes: Long,
    val timeMs: Long,
    val empties: Int,
    val threads: Int,
    val hashBits: Int,
    val targetDepth: Int,
    val targetConfidence: Int,
    val line: List<Int>,
    val cutShort: Boolean = false,
) {
    val reachesGameEnd: Boolean get() = depth >= empties

    /** Every remaining move was searched with nothing pruned, so [score] is the true result of perfect play. */
    val isExactSolve: Boolean get() = reachesGameEnd && confidence == FULL_CONFIDENCE && !cutShort

    val nodesPerSecond: Long get() = if (timeMs > 0L) nodes * MILLIS_PER_SECOND / timeMs else 0L

    companion object {
        const val FULL_CONFIDENCE = 100
        const val REPORT_VALUES = 73

        private const val MILLIS_PER_SECOND = 1_000L
        private const val STATE_RUNNING = 1L
        private const val STATE_CUT_SHORT = 3L
        private const val EDAX_PASS = 64L

        private const val DEPTH = 1
        private const val CONFIDENCE = 2
        private const val SCORE = 3
        private const val MOVE = 4
        private const val NODES = 5
        private const val TIME_MS = 6
        private const val EMPTIES = 7
        private const val THREADS = 8
        private const val HASH_BITS = 9
        private const val TARGET_DEPTH = 10
        private const val TARGET_CONFIDENCE = 11
        private const val LINE_LENGTH = 12
        private const val LINE = 13

        /** Reads the array filled by the native nativeReport; the indices match REPORT_* in offline_othello_engine.c. */
        fun fromReport(report: LongArray): SearchStatus = SearchStatus(
            running = report[0] == STATE_RUNNING,
            depth = report[DEPTH].toInt(),
            confidence = report[CONFIDENCE].toInt(),
            score = report[SCORE].toInt(),
            move = report[MOVE].toInt().takeIf { it in 0 until Squares.COUNT },
            nodes = report[NODES],
            timeMs = report[TIME_MS],
            empties = report[EMPTIES].toInt(),
            threads = report[THREADS].toInt(),
            hashBits = report[HASH_BITS].toInt(),
            targetDepth = report[TARGET_DEPTH].toInt(),
            targetConfidence = report[TARGET_CONFIDENCE].toInt(),
            line = List(report[LINE_LENGTH].toInt()) { index ->
                val move = report[LINE + index]
                if (move == EDAX_PASS) Squares.PASS else move.toInt()
            },
            cutShort = report[0] == STATE_CUT_SHORT,
        )
    }
}

class MovePicker(
    private val engine: MoveEngine,
    private val random: Random,
    private val book: OpeningBook? = null,
    private val cache: MoveCache = MoveCache(),
    /** Learns this phone's speed from the searches made here. */
    val speed: EngineSpeed = EngineSpeed(),
) {

    fun rollPlan(difficulty: Difficulty): MovePlan {
        // One roll for both handicaps, so their percentages are shares of all moves and never overlap.
        val handicap = random.nextInt(100)
        return MovePlan(
            random = handicap < difficulty.randomPercent,
            nextLevel = random.nextInt(100) < difficulty.nextLevelPercent,
            variety = random.nextInt(100) < difficulty.varietyPercent,
            book = random.nextInt(100) < difficulty.bookPercent,
            slip = handicap >= difficulty.randomPercent && handicap < difficulty.randomPercent + difficulty.slipPercent,
            symmetry = random.nextInt(Bitboards.SYMMETRIES),
        )
    }

    /** The search the picker turned most recently, so its report can be told in the real board's squares. */
    @Volatile
    private var turnedBy = 0

    /**
     * [MoveEngine.searchStatus] in the squares of the board the running or latest search was asked
     * about, when that search came through this picker.
     */
    fun searchStatus(): SearchStatus? = engine.searchStatus()?.let { BoardSymmetry.statusBack(it, turnedBy) }

    /**
     * [hurry] turns true once the player asks for the move now. The running search then answers
     * with its best move so far, after [MoveEngine.moveNow], and no further search is started.
     */
    suspend fun pick(
        position: Position,
        difficulty: Difficulty,
        plan: MovePlan = rollPlan(difficulty),
        hurry: () -> Boolean = { false },
    ): Pick {
        val legal = position.legalSquares()
        // A forced move needs no search, and on the deep levels one would still read it to full depth.
        if (legal.size == 1) return Pick(legal.single(), engineAvailable = true, source = MoveSource.ONLY_MOVE)
        if (plan.random) {
            val choices = if (difficulty.protectsCorners) cornerSafe(position, legal) else legal
            return Pick(choices[random.nextInt(choices.size)], engineAvailable = true, source = MoveSource.RANDOM)
        }
        if (plan.slip) slip(position, difficulty)?.let { return it }
        val variety = wantsVariety(position, difficulty, legal, plan)
        if (plan.book) fromBook(position, difficulty, variety)?.let { return it }
        val limits = moveLimits(position, difficulty, plan)
        if (variety && !hurry()) {
            val varied = nearBest(position, limits, difficulty)
            coroutineContext.ensureActive()
            if (varied != null) return Pick(varied, engineAvailable = true, source = MoveSource.NEAR_BEST)
        }
        cache.find(position, limits)?.let { return Pick(it.move, engineAvailable = true, source = it.source, status = it.status) }
        val answer = search(position, limits, hurry)
        if (answer != null) remember(position, limits, answer, pondered = false)
        return pickOf(position, answer, hurry())
    }

    /**
     * The limits [pick] will search [position] with under [plan], or null when that move will not
     * come from a search: a forced, random or deliberately bad move, a variety pick, a book move,
     * or no move at all.
     */
    fun searchLimits(position: Position, difficulty: Difficulty, plan: MovePlan): SearchLimits? {
        val legal = position.legalSquares()
        if (legal.size < 2 || plan.random || plan.slip || wantsVariety(position, difficulty, legal, plan)) return null
        if (plan.book && bookMoves(position) != null) return null
        return moveLimits(position, difficulty, plan)
    }

    /**
     * The level's limits under [plan]. Only an opening search sees the board turned: later on, the
     * deep levels gain from what their previous move left in the hash table, which a board turned
     * another way could not use, and positions seldom repeat anyway.
     */
    private fun moveLimits(position: Position, difficulty: Difficulty, plan: MovePlan): SearchLimits {
        val limits = difficulty.limits(plan.nextLevel)
        return if (empties(position) >= TURNED_OPENING_EMPTIES) limits.copy(symmetry = plan.symmetry) else limits
    }

    private fun empties(position: Position): Int = Squares.COUNT - position.blackCount - position.whiteCount

    fun isKnown(position: Position, limits: SearchLimits): Boolean = cache.find(position, limits) != null

    /**
     * Searches [position] ahead of the engine's turn, so a [pick] there with the same limits is
     * instant. Returns the answer, finished or cut short, for an engine move that takes it over.
     */
    suspend fun ponder(position: Position, limits: SearchLimits): SearchResult? {
        cache.find(position, limits)?.let { return SearchResult(it.move, it.status) }
        val answer = searchTurned(position, limits) ?: return null
        coroutineContext.ensureActive()
        remember(position, limits, answer, pondered = true)
        return answer
    }

    private fun wantsVariety(position: Position, difficulty: Difficulty, legal: List<Int>, plan: MovePlan): Boolean {
        val empties = Squares.COUNT - position.blackCount - position.whiteCount
        return plan.variety && legal.size > 1 && empties >= difficulty.varietyMinEmpties
    }

    private fun bookMoves(position: Position): List<RankedMove>? =
        book?.moves(position)?.filter { position.isLegal(it.square) }?.takeIf { it.isNotEmpty() }

    private fun fromBook(position: Position, difficulty: Difficulty, variety: Boolean): Pick? {
        val moves = bookMoves(position) ?: return null
        val bestScore = moves.maxOf { it.score }
        // Equal book moves, such as the four first moves, take turns rather than the lowest square always winning.
        val best = moves.filter { it.score == bestScore }.random(random)
        val choice = if (variety) moves.filter { bestScore - it.score <= difficulty.varietyDiscs }.random(random) else best
        return Pick(choice.square, engineAvailable = true, source = MoveSource.BOOK, bookBest = if (choice.score == bestScore) choice else best)
    }

    private suspend fun nearBest(position: Position, limits: SearchLimits, difficulty: Difficulty): Int? {
        // Ranking repeats the search, so strong levels rank at a depth that stays quick.
        val ranking = limits.copy(level = minOf(limits.level, MAX_RANKING_LEVEL), symmetry = 0)
        turnedBy = 0
        val moves = engine.nearBestMoves(position, ranking, difficulty.varietyDiscs)?.filter { position.isLegal(it.square) }
        val bestScore = moves?.maxOfOrNull { it.score } ?: return null
        if (!difficulty.protectsCorners) return moves.random(random).square
        val safe = cornerSafe(position, position.legalSquares())
        return moves.filter { it.score == bestScore || it.square in safe }.random(random).square
    }

    /**
     * A deliberate mistake, or null when there is none to make and the level plays as usual. It is
     * never a corner, which nobody would take for a slip.
     */
    private suspend fun slip(position: Position, difficulty: Difficulty): Pick? {
        val square = if (difficulty.protectsCorners) smallSlip(position, difficulty) else blunder(position, difficulty)
        return square?.let { Pick(it, engineAvailable = true, source = MoveSource.SLIP) }
    }

    /**
     * The weakest levels' slip: a move a quick look puts a mistake's worth of discs behind the best,
     * or one at least [CORNER_SLIP_MIN_LOSS] discs behind that hands the opponent a corner. It comes from the mildest
     * few such moves, so a slip is plainly bad without always being the worst move on the board.
     */
    private suspend fun blunder(position: Position, difficulty: Difficulty): Int? {
        val ranking = difficulty.limits().copy(level = SLIP_RANKING_LEVEL)
        turnedBy = 0
        val moves = engine.scoreMoves(position, ranking)?.filter { position.isLegal(it.square) }
        coroutineContext.ensureActive()
        val best = moves?.maxOfOrNull { it.score } ?: return null
        return moves
            .filter { move ->
                val lost = best - move.score
                Squares.bit(move.square) and CORNERS == 0L &&
                    (lost >= MoveQuality.MISTAKE_DISCS || (lost >= CORNER_SLIP_MIN_LOSS && handsOverCorner(position, move.square)))
            }
            // Shuffled first, so moves scoring alike share the last places in turn.
            .shuffled(random)
            .sortedByDescending { it.score }
            .take(SLIP_CHOICES)
            .randomOrNull(random)?.square
    }

    /**
     * A capped level's slip: any move from [SLIP_MIN_LOSS] discs to the level's [Difficulty.slipMaxLoss]
     * behind the best that puts no corner at risk, unless every move does. The moves are ranked deeper
     * than any capped level looks, since a shallower look misjudges some moves by many discs.
     */
    private suspend fun smallSlip(position: Position, difficulty: Difficulty): Int? {
        val ranking = difficulty.limits().copy(level = CAPPED_SLIP_RANKING_LEVEL)
        turnedBy = 0
        val moves = engine.nearBestMoves(position, ranking, difficulty.slipMaxLoss)?.filter { position.isLegal(it.square) }
        coroutineContext.ensureActive()
        val best = moves?.maxOfOrNull { it.score } ?: return null
        val safe = cornerSafe(position, position.legalSquares())
        return moves
            .filter { move ->
                best - move.score in SLIP_MIN_LOSS..difficulty.slipMaxLoss &&
                    Squares.bit(move.square) and CORNERS == 0L && move.square in safe
            }
            .randomOrNull(random)?.square
    }

    /**
     * The moves of [legal] that put no corner at risk. When every one does, those that at least do not
     * hand a corner over at once, and all of them only when none is left.
     */
    private fun cornerSafe(position: Position, legal: List<Int>): List<Int> =
        legal.filterNot { risksCorner(position, it) }
            .ifEmpty { legal.filterNot { handsOverCorner(position, it) } }
            .ifEmpty { legal }

    /**
     * Whether [square] is an X- or C-square beside an empty corner, which so often lets the opponent
     * in soon after, or lets the opponent take a corner at once.
     */
    private fun risksCorner(position: Position, square: Int): Boolean {
        val corner = BESIDE_CORNER[square]
        return (corner != null && position.discAt(corner) == null) || handsOverCorner(position, square)
    }

    /** Whether [square] is an X-square beside an empty corner, or lets the opponent take a corner it could not before. */
    private fun handsOverCorner(position: Position, square: Int): Boolean {
        val corner = X_SQUARE_CORNERS[square]
        if (corner != null && position.discAt(corner) == null) return true
        val before = Bitboards.legalMoves(position.opponent, position.player)
        return position.play(square).legalMoves() and before.inv() and CORNERS != 0L
    }

    /** A plain search, as for a hint. A forced move needs none. */
    suspend fun best(position: Position, limits: SearchLimits): Pick {
        position.legalSquares().singleOrNull()?.let { return Pick(it, engineAvailable = true, source = MoveSource.ONLY_MOVE) }
        return pickOf(position, search(position, limits) { false }, hurried = false)
    }

    private suspend fun search(position: Position, limits: SearchLimits, hurry: () -> Boolean): SearchResult? {
        if (hurry()) return null
        val first = searchTurned(position, limits)
        coroutineContext.ensureActive()
        // A stop aimed at an earlier search can land on this one, so a miss gets one retry.
        val answer = first ?: if (hurry()) null else searchTurned(position, limits)
        coroutineContext.ensureActive()
        if (answer != null && answer.complete) answer.status?.let { speed.record(limits, it) }
        return answer
    }

    /** Searches [position] as its image under [SearchLimits.symmetry], with the answer told in [position]'s squares. */
    private suspend fun searchTurned(position: Position, limits: SearchLimits): SearchResult? {
        val symmetry = limits.symmetry
        turnedBy = symmetry
        val answer = engine.search(BoardSymmetry.turn(position, symmetry), limits.copy(symmetry = 0)) ?: return null
        if (symmetry == 0) return answer
        return answer.copy(
            move = BoardSymmetry.squareBack(answer.move, symmetry),
            status = answer.status?.let { BoardSymmetry.statusBack(it, symmetry) },
        )
    }

    private fun remember(position: Position, limits: SearchLimits, answer: SearchResult, pondered: Boolean) {
        // A search cut short is weaker than the level, so a later request searches again.
        if (answer.complete) cache.store(position, limits, answer.move, answer.status, pondered)
        if (pondered && answer.complete) answer.status?.let { speed.record(limits, it) }
    }

    private fun pickOf(position: Position, answer: SearchResult?, hurried: Boolean): Pick = when {
        answer != null && position.isLegal(answer.move) -> Pick(
            answer.move,
            engineAvailable = true,
            source = if (answer.complete) MoveSource.SEARCH else MoveSource.HURRIED,
            status = answer.status,
        )
        // Asked to move before the engine had a move: not a failure, just no time to look.
        hurried -> Pick(fallbackMove(position), engineAvailable = true, source = MoveSource.HURRIED)
        else -> Pick(fallbackMove(position), engineAvailable = false, source = MoveSource.FALLBACK)
    }

    /** Simple positional choice so a game can never stall if the engine fails. */
    fun fallbackMove(position: Position): Int =
        position.legalSquares().maxBy { weight(it) + position.flips(it).countOneBits() }

    private fun weight(square: Int): Int {
        val fromEdgeX = minOf(Squares.file(square), 7 - Squares.file(square))
        val fromEdgeY = minOf(Squares.rank(square), 7 - Squares.rank(square))
        return when {
            fromEdgeX == 0 && fromEdgeY == 0 -> 100
            fromEdgeX == 1 && fromEdgeY == 1 -> -50
            fromEdgeX + fromEdgeY == 1 -> -20
            fromEdgeX == 0 || fromEdgeY == 0 -> 10
            else -> 0
        }
    }

    private companion object {
        const val MAX_RANKING_LEVEL = 16

        /** Deep enough to see a corner given away, and cheap enough to rank every move in a few milliseconds. */
        const val SLIP_RANKING_LEVEL = 3

        /**
         * A capped level's slips are ranked this deep, so a slip a few discs behind really is: judged much
         * deeper, only a few lose more than the cap. It takes a few hundred milliseconds on most moves.
         */
        const val CAPPED_SLIP_RANKING_LEVEL = 10

        /** A weak level's slip that hands over a corner is behind the best by at least this many discs. */
        const val CORNER_SLIP_MIN_LOSS = 3

        /** How many of the mildest clearly worse moves a weak level's slip picks from. */
        const val SLIP_CHOICES = 3

        /** A capped level's slip loses at least this many discs, or it would be no slip at all. */
        const val SLIP_MIN_LOSS = 2

        /** Opening searches see the board turned while at least this many squares are empty: the first sixteen moves. */
        const val TURNED_OPENING_EMPTIES = 44

        const val CORNERS = -0x7EFFFFFFFFFFFF7FL

        /** Each X-square, diagonally inside a corner, and that corner. */
        val X_SQUARE_CORNERS = mapOf(9 to 0, 14 to 7, 49 to 56, 54 to 63)

        /** Each X- and C-square, the three squares touching a corner, and that corner. */
        val BESIDE_CORNER = X_SQUARE_CORNERS + mapOf(1 to 0, 8 to 0, 6 to 7, 15 to 7, 48 to 56, 57 to 56, 55 to 63, 62 to 63)
    }
}
