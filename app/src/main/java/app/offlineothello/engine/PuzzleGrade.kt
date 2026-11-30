package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares

/**
 * A rule of thumb a player might follow without reading ahead. [choices] are the moves it likes
 * best, which can be several when they tie, or none when it has no opinion.
 */
enum class Instinct(val label: String) {
    /** Take a corner whenever one is on offer. */
    CORNER("Take a corner"),

    /** Flip as many discs as possible. */
    MOST_FLIPS("Flip the most"),

    /** Leave the opponent as few moves as possible. */
    FEWEST_REPLIES("Leave the fewest replies"),

    /** The textbook table of square values: corners high, the squares beside an empty corner low, edges good. */
    SQUARE_VALUES("Best square"),

    /** Never hand the opponent a corner or sit beside an empty one. Only an opinion when few moves are that safe. */
    SAFE("Play safe"),
    ;

    fun choices(position: Position): Set<Int> {
        val legal = position.legalSquares()
        return when (this) {
            CORNER -> legal.filter { it in CORNERS }.toSet()
            MOST_FLIPS -> topBy(legal) { position.flips(it).countOneBits() }
            FEWEST_REPLIES -> topBy(legal) { -position.play(it).legalMoves().countOneBits() }
            SQUARE_VALUES -> topBy(legal) { squareValue(position, it) }
            SAFE -> legal.filter { isSafe(position, it) }.toSet().takeIf { it.size < legal.size }.orEmpty()
        }
    }

    companion object {
        internal val CORNERS = setOf(0, 7, 56, 63)

        private fun topBy(squares: List<Int>, value: (Int) -> Int): Set<Int> {
            val best = squares.maxOfOrNull(value) ?: return emptySet()
            return squares.filter { value(it) == best }.toSet()
        }

        /** The textbook value of [square], with the squares beside a corner valued as ordinary ones once it is taken. */
        private fun squareValue(position: Position, square: Int): Int {
            val corner = cornerBeside(square)
            if (corner != null && position.discAt(corner) != null) return if (X_SQUARES.containsKey(square)) INNER_VALUE else EDGE_VALUE
            return SQUARE_VALUES[square]
        }

        /** Neither lets the opponent take a corner they could not take before, nor sits on an X-square beside an empty corner. */
        fun isSafe(position: Position, square: Int): Boolean {
            val cornersBefore = Bitboards.legalMoves(position.opponent, position.player) and CORNER_BITS
            val after = position.play(square)
            val cornersAfter = Bitboards.legalMoves(after.player, after.opponent) and CORNER_BITS
            if (cornersAfter and cornersBefore.inv() != 0L) return false
            val corner = X_SQUARES[square] ?: return true
            return position.discAt(corner) != null
        }

        /** X-squares and the corner each one touches. */
        internal val X_SQUARES = mapOf(9 to 0, 14 to 7, 49 to 56, 54 to 63)

        /** C-squares and the corner each one touches. */
        internal val C_SQUARES = mapOf(1 to 0, 8 to 0, 6 to 7, 15 to 7, 48 to 56, 57 to 56, 55 to 63, 62 to 63)

        internal fun cornerBeside(square: Int): Int? = X_SQUARES[square] ?: C_SQUARES[square]

        private const val CORNER_BITS = -0x7EFFFFFFFFFFFF7FL
        private const val INNER_VALUE = -1
        private const val EDGE_VALUE = 5

        /** The widely used table from textbook programs. */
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
    }
}

/**
 * How hard a puzzle's answer is to find, measured rather than guessed. [depth] is the shallowest
 * search, in the engine's levels, from which every deeper one picks a winning move: 1 means a
 * glance one move ahead finds it. [instincts] are the rules of thumb whose every choice wins, so
 * a player following one finds the answer without reading ahead, and [traps] those whose every
 * choice fails, so following one leads the player astray.
 */
data class PuzzleGrade(
    val depth: Int,
    val instincts: Set<Instinct> = emptySet(),
    val traps: Set<Instinct> = emptySet(),
) {
    /**
     * The puzzle's rating, set by the depth on the scale of the app's own levels: the weakest level
     * whose search reaches that depth plays at about this rating (tools/level-calibration.md). A
     * rule of thumb that finds the answer makes it easier, and one that leads astray harder.
     */
    val rating: Int
        get() {
            val base = RATING_BY_DEPTH[depth.coerceIn(1, RATING_BY_DEPTH.size - 1)]
            val adjusted = base + TRAP_POINTS * traps.size.coerceAtMost(MAX_TRAPS_COUNTED) -
                INSTINCT_POINTS * instincts.size.coerceAtMost(MAX_INSTINCTS_COUNTED)
            return adjusted.coerceIn(MIN_RATING, MAX_RATING)
        }

    companion object {
        /** The depth of an answer no probe found, which only a full search does. */
        const val UNFOUND = PuzzleGrader.MAX_PROBE + 1

        /** Indexed by depth: about the rating of the weakest level that searches that deep. */
        private val RATING_BY_DEPTH = intArrayOf(0, 1_000, 1_300, 1_550, 1_800, 2_000, 2_150, 2_300, 2_400)
        private const val TRAP_POINTS = 75
        private const val INSTINCT_POINTS = 100
        private const val MAX_TRAPS_COUNTED = 3
        private const val MAX_INSTINCTS_COUNTED = 2
        private const val MIN_RATING = 800
        private const val MAX_RATING = 2_600

        /** The rules of thumb that find a winning move in [position], and those that miss every one. */
        fun instinctsOf(position: Position, winning: Set<Int>): Pair<Set<Instinct>, Set<Instinct>> {
            val found = mutableSetOf<Instinct>()
            val misled = mutableSetOf<Instinct>()
            for (instinct in Instinct.entries) {
                val choices = instinct.choices(position)
                if (choices.isEmpty()) continue
                if (choices.all { it in winning }) found += instinct
                if (choices.none { it in winning }) misled += instinct
            }
            return found to misled
        }
    }
}

/** How hard a puzzle is for people, from the player who first sees its answer (see [HumanScale]). */
enum class Tier { EASY, MEDIUM, HARD }

/**
 * Difficulty as players learn the game (tools/puzzle-difficulty.md). A beginner takes corners, flips
 * a lot, prefers the good squares and keeps away from a corner's neighbours; a club player adds
 * mobility and quiet moves; an expert reads ahead, counts parity and gives up a corner when it pays.
 * The engine's depth and the rules of thumb are the evidence for who sees an answer, not the
 * definition of difficulty.
 */
object HumanScale {
    /** The rules of thumb a beginner plays by. Fewest replies, mobility, is a club player's idea. */
    val BEGINNER = setOf(Instinct.CORNER, Instinct.MOST_FLIPS, Instinct.SQUARE_VALUES, Instinct.SAFE)

    /** What a beginner believes most firmly: when a corner or the best square loses, a puzzle is anything but easy. */
    val FIRM = setOf(Instinct.CORNER, Instinct.SQUARE_VALUES)

    /** How deep an answer has to be for an expert's eye alone. */
    const val HARD_DEPTH = 4

    /** Before the endgame a clear winner is seldom deep, so as many rules of thumb leading astray makes it hard. */
    const val ESTIMATED_HARD_TRAPS = 3

    // A board unlike an ordinary late endgame: early, lopsided or nearly wiped out.
    private const val ODD_EMPTIES = 20
    private const val LOPSIDED_TENTHS = 3
    private const val NEAR_WIPEOUT = 6

    /**
     * Easy: a glance finds it, a beginner's rule of thumb finds it, nothing a beginner firmly believes
     * points away from it, and no winning move sits beside an empty corner or hands over a corner.
     * Hard: no rule of thumb finds it, one leads away from it, and only a deep look does, or, before
     * the endgame, three or more rules lead away. Medium: everything between, which a club player sees
     * through mobility, quiet moves or a short look ahead. Null for a puzzle never graded.
     */
    fun tier(puzzle: Puzzle): Tier? {
        val grade = puzzle.grade ?: return null
        val odd = puzzle.winning.any { againstBeginners(puzzle.position, it.square) }
        return when {
            grade.depth <= 1 && grade.instincts.any { it in BEGINNER } && grade.traps.none { it in FIRM } && !odd -> Tier.EASY
            grade.instincts.isEmpty() && grade.traps.isNotEmpty() &&
                (grade.depth >= HARD_DEPTH || (!puzzle.exact && grade.traps.size >= ESTIMATED_HARD_TRAPS)) -> Tier.HARD
            else -> Tier.MEDIUM
        }
    }

    /** Whether playing [square] goes against what a beginner is taught: next to an empty corner, or handing over a corner. */
    fun againstBeginners(position: Position, square: Int): Boolean {
        val corner = Instinct.cornerBeside(square)
        return (corner != null && position.discAt(corner) == null) || !Instinct.isSafe(position, square)
    }

    /** Early in the game, or with one side far behind on discs or nearly wiped out: no ordinary late endgame. */
    fun oddBoard(position: Position): Boolean {
        val discs = position.blackCount + position.whiteCount
        val fewer = minOf(position.blackCount, position.whiteCount)
        return Squares.COUNT - discs >= ODD_EMPTIES || fewer * 10 <= discs * LOPSIDED_TENTHS || fewer <= NEAR_WIPEOUT
    }

    /**
     * Whether a puzzle is truly unusual: its winning moves share a theme that breaks a rule of thumb or
     * is a rare tactic, on an odd board; or, on an ordinary one, they share a theme normal play hardly
     * ever leads to and every one goes against what a beginner is taught, like a forced pass from a
     * C-square. An ordinary endgame with a corner sacrifice, a C-square or a quiet move is standard
     * technique, which the endgame kind keeps. When the answer is simply to take a corner, only a rare
     * tactic on top, such as a corner that also takes another away, makes it unusual.
     */
    fun isUnusual(puzzle: Puzzle): Boolean {
        val cornerGrab = puzzle.winning.all { it.square in Instinct.CORNERS }
        val ideas = PuzzleTheme.sharedBy(puzzle.position, puzzle.moves).filter { it.unusual && (it.special || !cornerGrab) }
        if (ideas.isEmpty()) return false
        return oddBoard(puzzle.position) ||
            (ideas.any { it.oddOnly } && puzzle.winning.all { againstBeginners(puzzle.position, it.square) })
    }

    /** Whether a puzzle belongs among the typical ones of normal play: no theme only odd positions have fits it. */
    fun isTypical(puzzle: Puzzle): Boolean = PuzzleTheme.sharedBy(puzzle.position, puzzle.moves).none { it.oddOnly }
}

/**
 * Measures a puzzle's [PuzzleGrade]: searches it at each shallow engine level, deepest first, and
 * keeps the rules of thumb that find or miss it. The engine starts a fresh table whenever its size
 * changes, so neighbouring levels use tables of different sizes, both smaller than any a solve
 * uses: no search can reuse a deeper one's answers for the same position.
 */
class PuzzleGrader(private val engine: MoveEngine) {

    /**
     * The grade of [puzzle], or null if the engine is unavailable or stopped, or [outOfTime] says so
     * before a search: a build on the phone stops grading when its time is up.
     */
    suspend fun grade(puzzle: Puzzle, outOfTime: () -> Boolean = { false }): PuzzleGrade? {
        val position = puzzle.position
        val winning = puzzle.winning.map { it.square }.toSet()
        val (instincts, traps) = PuzzleGrade.instinctsOf(position, winning)
        // An exact puzzle is solved outright at half its empty squares, which always finds the answer.
        val deepest = if (puzzle.exact) minOf((puzzle.empties + 1) / 2 - 1, MAX_PROBE) else MAX_PROBE
        var depth = deepest + 1
        for (level in deepest downTo 1) {
            if (outOfTime()) return null
            val move = engine.bestMove(position, probeLimits(level)) ?: return null
            if (move !in winning) break
            depth = level
        }
        return PuzzleGrade(depth, instincts, traps)
    }

    companion object {
        /** The deepest level probed: past it a puzzle counts as needing a full search. */
        const val MAX_PROBE = 12

        /** One table size for odd levels and another for even ones, so each probe starts afresh. */
        private const val ODD_HASH_BITS = 15
        private const val EVEN_HASH_BITS = 16

        /** A single-threaded search at [level], stopped by a node budget so it does the same on every phone. */
        fun probeLimits(level: Int): SearchLimits = SearchLimits(
            level = level,
            threads = 1,
            hashBits = if (level % 2 == 0) EVEN_HASH_BITS else ODD_HASH_BITS,
            timeMs = PROBE_TIME_MS,
            nodes = PROBE_NODES,
        )

        // About two seconds at most on the reference phone, more than the shallow levels ever need.
        private const val PROBE_TIME_MS = 60_000L
        private const val PROBE_NODES = 50_000_000L
    }
}
