package app.offlineothello.game

import kotlin.math.roundToInt

/**
 * [nodes] above 0 is a node budget: the search stops once it has searched that many positions,
 * which is the same work on every phone, and [timeMs] is then only a safety net. With no budget
 * the search stops on [timeMs]. [symmetry] is the rotation or reflection a move search sees the
 * board through (see MovePicker), so equal moves are not always told apart the same way. The
 * engines never see it: the board is turned before it reaches them.
 */
data class SearchLimits(
    val level: Int,
    val threads: Int,
    val hashBits: Int,
    val timeMs: Long,
    val nodes: Long = 0L,
    val symmetry: Int = 0,
)

/**
 * The phone the levels are timed on, a Pixel 10 Pro (Tensor G5, eight cores). A level's budget is
 * written as milliseconds on this phone and turned into a node count with these speeds, so a level
 * plays the same on every phone and only the time it takes differs. EngineCalibrationTest measures
 * them on a device: put its numbers here and every level keeps its listed time on that phone.
 */
object ReferencePhone {
    /**
     * Positions searched per millisecond with 1 to 6 threads, all threads counted, as
     * EngineCalibrationTest measured them on a Pixel 10 Pro on 2026-11-10. Past two threads the
     * extra cores add almost nothing on that phone.
     */
    private val NODES_PER_MS = longArrayOf(24_504L, 32_951L, 33_612L, 32_727L, 33_796L, 32_221L)

    fun nodesPerMs(threads: Int): Long = NODES_PER_MS[threads.coerceIn(1, NODES_PER_MS.size) - 1]
}

data class Difficulty(
    val stop: Int,
    val name: String,
    val level: Int,
    val nextLevelPercent: Int,
    val randomPercent: Int,
    /** How often a move is a deliberate slip, chosen from the clearly worse moves. Never on a move that is random. */
    val slipPercent: Int,
    /**
     * The most discs a slip may give away, as a search ten moves deep sees it, or [Difficulties.UNCAPPED]
     * on the weakest levels, which may still blunder badly. A capped level also never hands the
     * opponent a corner on purpose: see [protectsCorners].
     */
    val slipMaxLoss: Int,
    val varietyPercent: Int,
    val varietyDiscs: Int,
    val varietyMinEmpties: Int,
    val threads: Int,
    val hashBits: Int,
    /** The most positions one move may search. The same on every phone, so the level's strength is too. */
    val nodes: Long,
    /** How often a move comes from the opening book, when the book knows the position. */
    val bookPercent: Int,
) {
    val label: String get() = "$stop · $name"

    /**
     * Whether the level's slips, random moves and variety picks keep away from X- and C-squares beside
     * an empty corner and from moves that let the opponent take a corner next, unless every other move
     * is as bad. Its own best move is never held back.
     */
    val protectsCorners: Boolean get() = slipMaxLoss != Difficulties.UNCAPPED

    /** The longest a move takes on [ReferencePhone]. Most moves reach their depth well before. */
    val referenceMs: Long get() = nodes / ReferencePhone.nodesPerMs(threads)

    /**
     * The most positions a move can need: the budget, or less where the level's own depth always
     * stops it sooner, as it does on the easy levels.
     */
    val worstNodes: Long get() = minOf(nodes, Difficulties.worstNodesAtLevel(if (nextLevelPercent > 0) level + 1 else level))

    /** A level's depth with its node budget. Only the generous time cap depends on the phone. */
    fun limits(useNextLevel: Boolean = false): SearchLimits = SearchLimits(
        level = if (useNextLevel) level + 1 else level,
        threads = threads,
        hashBits = hashBits,
        timeMs = Difficulties.SAFETY_TIME_MS,
        nodes = nodes,
    )
}

object Difficulties {
    const val MIN_STOP = 1
    const val MAX_STOP = 30
    const val DEFAULT_STOP = 10

    /** A [Difficulty.slipMaxLoss] that lets a slip lose any number of discs. */
    const val UNCAPPED = Int.MAX_VALUE

    /** Moves expected to take this long or less are quick enough that thinking on the player's turn is not worth it. */
    const val PONDER_ABOVE_MS = 3_000L

    /**
     * Stops a search that is still running after this long, keeping its best move. Only a phone
     * many times slower than [ReferencePhone] gets near it; "Move now" is there before that.
     */
    const val SAFETY_TIME_MS = 600_000L

    private const val SCORE_DEEP_ABOVE_EMPTIES = 24
    private const val ANY = UNCAPPED

    private class Tier(
        val stop: Int,
        val name: String,
        /** The search level. A fraction is the share of moves searched one level deeper. */
        val level: Double,
        val randomPercent: Int,
        val slipPercent: Int,
        val slipMaxLoss: Int,
        val varietyPercent: Int,
        val varietyDiscs: Int,
        val varietyMinEmpties: Int,
        val threads: Int,
        val hashBits: Int,
        val referenceMs: Int,
        val bookPercent: Int,
    )

    /**
     * The first column is the stop that plays exactly like its row. The stops between blend their two
     * neighbours. After the search level come the handicaps: how often a move is random, how often it
     * is a deliberate slip, and the most discs a slip may lose ([ANY] for no limit, which only the
     * weakest few levels have). The variety columns are how often a move is picked from those near
     * the best, how far behind the best it may be, and how many squares must still be empty for that
     * to happen. Then come threads, hash size, and the budget as milliseconds on [ReferencePhone].
     * The last column is how often a move comes from the opening book when the book knows the position.
     *
     * The rows are placed so the stops climb evenly through human tournament ratings, as measured in
     * tools/level-calibration.md: below 800 up to stop 4, then about 1,300 at 10, 2,000 at 20, 2,400 at
     * 25 and 2,600 at 27. From 28 on they are stronger than any human.
     */
    private val tiers = listOf(
        Tier(1, "Drowsy", 0.0, 75, 25, ANY, 0, 10, 0, 1, 10, 100, 0),
        Tier(3, "Novice", 1.0, 30, 20, ANY, 0, 10, 0, 1, 12, 500, 0),
        Tier(5, "Apprentice", 1.0, 12, 13, ANY, 0, 10, 0, 1, 12, 500, 0),
        // A second Apprentice row, so no stop blends a slip of any size with a capped one.
        Tier(7, "Apprentice", 1.0, 8, 12, ANY, 0, 10, 0, 1, 12, 500, 0),
        // From here on slips are small and never give a corner away.
        Tier(8, "Casual", 1.0, 0, 40, 6, 50, 8, 0, 1, 12, 500, 0),
        Tier(14, "Intermediate", 2.7, 0, 28, 5, 40, 6, 0, 1, 14, 1_000, 0),
        Tier(17, "Skilled", 3.4, 0, 28, 5, 37, 5, 0, 1, 15, 1_000, 0),
        Tier(20, "Advanced", 4.1, 0, 27, 4, 29, 4, 0, 1, 16, 1_200, 0),
        Tier(23, "Expert", 5.4, 0, 24, 3, 26, 3, 0, 1, 17, 1_700, 0),
        Tier(25, "Master", 7.1, 0, 18, 3, 30, 3, 9, 1, 18, 2_200, 11),
        Tier(27, "Grandmaster", 8.2, 0, 13, 3, 38, 2, 20, 1, 19, 2_500, 25),
        // Humans cannot tell these apart, and neither can the judge in tools/level-calibration.md.
        Tier(28, "Superhuman", 11.0, 0, 0, 3, 50, 2, 40, 1, 20, 3_000, 50),
        Tier(29, "Superhuman", 18.0, 0, 0, 3, 50, 1, 46, 2, 22, 6_000, 90),
        // Far longer than the rest: up to two minutes a move, perfect from 30 empties when the budget allows.
        Tier(30, "Insane", 30.0, 0, 0, 3, 50, 1, 50, 6, 23, 120_000, 100),
    )

    val all: List<Difficulty> = (MIN_STOP..MAX_STOP).map(::build)

    fun forStop(stop: Int): Difficulty = all[stop.coerceIn(MIN_STOP, MAX_STOP) - 1]

    /**
     * The most positions a search at [level] needs, so the easy levels are not mistaken for slow
     * ones. Levels above ten always meet their budgets somewhere in the endgame, so they have none.
     */
    fun worstNodesAtLevel(level: Int): Long = WORST_NODES.getOrElse(level) { Long.MAX_VALUE }

    // Three times the most measured over 18 positions from 46 to 12 empties, one thread and an
    // empty hash (tools/wasm-engine): 77 nodes at level 1, 1.2 M at 8, 24 M at 10 solving 20 empties.
    private val WORST_NODES = longArrayOf(
        1_000L, 1_000L, 3_000L, 10_000L, 50_000L, 100_000L, 500_000L, 1_000_000L, 4_000_000L, 7_000_000L, 75_000_000L,
    )

    fun hintLimits(): SearchLimits = SearchLimits(level = 12, threads = 2, hashBits = 20, timeMs = 2_500L)

    /**
     * For scoring every legal move. A deep solve repeated per move would take too long in the
     * squeeze between midgame and endgame, so those positions get a shallower look.
     */
    fun scoreLimits(empties: Int): SearchLimits = SearchLimits(
        level = if (empties > SCORE_DEEP_ABOVE_EMPTIES) 12 else 9,
        threads = 2,
        hashBits = 20,
        timeMs = 3_000L,
    )

    /** For reviewing one move of a finished game, so a whole game stays under about a minute. */
    fun analysisLimits(): SearchLimits = SearchLimits(level = 12, threads = 2, hashBits = 20, timeMs = 1_200L)

    private fun build(stop: Int): Difficulty {
        val from = tiers.last { it.stop <= stop }
        val to = tiers.firstOrNull { it.stop > stop } ?: from
        // How far along from one tier to the next, 0 at the first and 1 at the second.
        val share = if (to === from) 0f else (stop - from.stop) / (to.stop - from.stop).toFloat()
        val nearest = if (share < 0.5f) from else to
        fun blend(of: (Tier) -> Int): Int = (of(from) + (of(to) - of(from)) * share).roundToInt()
        val levelHundredths = blend { (it.level * 100).roundToInt() }
        val threads = blend { it.threads }

        return Difficulty(
            stop = stop,
            name = nearest.name,
            level = levelHundredths / 100,
            nextLevelPercent = levelHundredths % 100,
            randomPercent = blend { it.randomPercent },
            slipPercent = blend { it.slipPercent },
            // A level is capped or not like the tier it starts from, so no stop blends with "no limit".
            slipMaxLoss = if (from.slipMaxLoss == UNCAPPED || to.slipMaxLoss == UNCAPPED) from.slipMaxLoss else blend { it.slipMaxLoss },
            varietyPercent = blend { it.varietyPercent },
            varietyDiscs = blend { it.varietyDiscs },
            varietyMinEmpties = blend { it.varietyMinEmpties },
            threads = threads,
            hashBits = blend { it.hashBits },
            nodes = blend { it.referenceMs } * ReferencePhone.nodesPerMs(threads),
            bookPercent = blend { it.bookPercent },
        )
    }
}
