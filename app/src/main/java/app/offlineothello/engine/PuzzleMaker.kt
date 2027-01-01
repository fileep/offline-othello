package app.offlineothello.engine

import app.offlineothello.game.Bitboards
import app.offlineothello.game.Position
import app.offlineothello.game.ReferencePhone
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import kotlin.random.Random

/**
 * The stage of the game a puzzle comes from. Endgame puzzles are solved exactly, and unusual ones
 * too unless they come from earlier in the game, where only an estimate is possible.
 */
enum class PuzzleKind(val label: String, val exact: Boolean) {
    ENDGAME("Endgame", true),
    MIDGAME("Midgame", false),
    OPENING("Opening", false),
    UNUSUAL("Unusual", true),
}

/** The most winning moves an easy puzzle may have. */
internal const val EASY_WINNERS = 3

/**
 * Every puzzle can be won, by at most [maxWinning] moves, and at least [minFailing] moves do not
 * win, always more than win, so it stays a puzzle. Estimated scores must also stay out of the band
 * between [clearLoss] and [clearWin], so search noise cannot decide what wins, and [minGap] asks
 * for winning moves that stand out, every one at least that many discs ahead of every move that
 * does not win. An easy puzzle can have up to three winning moves, a medium one two, and a hard
 * one or the daily one only one.
 *
 * The difficulty is the [tier] of player who sees the answer (see [HumanScale] and
 * tools/puzzle-difficulty.md): easy for a beginner's instincts, medium for a club player's ideas,
 * hard for an expert's reading. The endgame, midgame and opening kinds hold typical positions of
 * normal play, so a theme only odd positions have keeps a puzzle out of them; those go to the
 * unusual kind, which holds nothing else. The daily puzzle is any tier but easy: no rule of thumb
 * finds it and one leads away from it.
 *
 * [empties] is where the phone looks for puzzles of the level; the shipped ones can come from a
 * wider range. Every kind comes in three difficulties, named by [label], and endgames also have the
 * daily puzzle.
 */
enum class PuzzleLevel(
    val label: String,
    val empties: IntRange,
    val kind: PuzzleKind = PuzzleKind.ENDGAME,
    val maxWinning: Int = 1,
    val minFailing: Int = 3,
    val clearWin: Int = 1,
    val clearLoss: Int = 0,
    val minGap: Int = 0,
    val tier: Tier? = null,
) {
    EASY("Easy", 8..12, maxWinning = EASY_WINNERS, minFailing = 2, minGap = 8, tier = Tier.EASY),
    MEDIUM("Medium", 10..14, maxWinning = 2, tier = Tier.MEDIUM),
    HARD("Hard", 12..16, minFailing = 4, tier = Tier.HARD),
    DAILY("Daily", 10..14),

    // An estimate wins with a clear lead, and the other moves must fall well behind it.
    MIDGAME_EASY(
        "Easy", 26..38, PuzzleKind.MIDGAME, maxWinning = EASY_WINNERS, minFailing = 2, clearWin = 4, clearLoss = -2, minGap = 8,
        tier = Tier.EASY,
    ),
    MIDGAME("Medium", 26..38, PuzzleKind.MIDGAME, maxWinning = 2, clearWin = 4, clearLoss = -2, tier = Tier.MEDIUM),
    MIDGAME_HARD("Hard", 26..38, PuzzleKind.MIDGAME, minFailing = 4, clearWin = 4, clearLoss = -2, tier = Tier.HARD),

    // Early scores run smaller, so the other moves need only give the lead away, still six discs short.
    OPENING_EASY(
        "Easy", 44..54, PuzzleKind.OPENING, maxWinning = EASY_WINNERS, minFailing = 2, clearWin = 5, clearLoss = -1, minGap = 8,
        tier = Tier.EASY,
    ),
    OPENING("Medium", 44..54, PuzzleKind.OPENING, maxWinning = 2, clearWin = 5, clearLoss = -1, tier = Tier.MEDIUM),
    OPENING_HARD("Hard", 44..54, PuzzleKind.OPENING, minFailing = 4, clearWin = 5, clearLoss = -1, tier = Tier.HARD),

    // Only odd positions with an idea that breaks a rule of thumb, at every tier.
    UNUSUAL_EASY("Easy", 8..12, PuzzleKind.UNUSUAL, maxWinning = EASY_WINNERS, minFailing = 2, minGap = 4, tier = Tier.EASY),
    UNUSUAL("Medium", 10..14, PuzzleKind.UNUSUAL, maxWinning = 2, tier = Tier.MEDIUM),
    UNUSUAL_HARD("Hard", 12..16, PuzzleKind.UNUSUAL, minFailing = 4, tier = Tier.HARD),
    ;

    /**
     * Whether a graded [puzzle] is as hard as this level asks, and no harder, and of the level's kind:
     * a typical position for the endgame, midgame and opening, a truly unusual one for the unusual kind.
     */
    fun accepts(puzzle: Puzzle): Boolean {
        val grade = puzzle.grade ?: return false
        if (this == DAILY) return grade.instincts.isEmpty() && grade.traps.isNotEmpty()
        if (HumanScale.tier(puzzle) != tier) return false
        return if (kind == PuzzleKind.UNUSUAL) HumanScale.isUnusual(puzzle) else HumanScale.isTypical(puzzle)
    }

    companion object {
        /** The level a kind starts at: Medium. */
        fun of(kind: PuzzleKind): PuzzleLevel = when (kind) {
            PuzzleKind.ENDGAME -> MEDIUM
            PuzzleKind.MIDGAME -> MIDGAME
            PuzzleKind.OPENING -> OPENING
            PuzzleKind.UNUSUAL -> UNUSUAL
        }
    }
}

/**
 * A tactic every winning move in a puzzle shares, named with its lesson once the puzzle is over so it
 * gives nothing away. Earlier entries are the more striking, and win when several fit. [breaksRule]
 * marks the ones where the winning move goes against a rule of thumb, which unusual puzzles look for,
 * and [special] the rare tactics they also take. [oddOnly] marks the ones normal play hardly ever
 * leads to, which keep a puzzle out of the endgame, midgame and opening kinds: a corner sacrifice,
 * a C-square, parity, a wedge or a quiet move is standard technique there, but a wipeout, a forced
 * pass, a corner kept out of reach or taken away, or an X-square is not.
 */
enum class PuzzleTheme(
    val label: String,
    val lesson: String,
    val breaksRule: Boolean = false,
    val special: Boolean = false,
    val oddOnly: Boolean = false,
) {
    WIPEOUT("Wipeout", "Perfect play from here leaves the opponent with no discs at all.", special = true, oddOnly = true),
    LOCKOUT("Lockout", "Leaving the opponent no move, again and again, lets you play on alone.", special = true, oddOnly = true),
    FORCED_PASS("Forced pass", "Leaving the opponent no move means you get to play twice in a row.", special = true, oddOnly = true),
    DENIAL(
        "Corner denied", "Taking away a corner the opponent could play into can matter more than what a move flips.",
        special = true, oddOnly = true,
    ),
    SAFE_CORNER(
        "Unreachable corner", "Playing next to an empty corner is safe while the opponent cannot reach it.",
        breaksRule = true, oddOnly = true,
    ),
    CORNER_GIFT("Corner sacrifice", "Giving up a corner can pay when what you get back is worth more.", breaksRule = true),
    WEDGE("Wedge", "A disc wedged between the opponent's discs on an edge cannot be flipped along it."),
    PARITY("Parity", "Filling a lone hole takes the last move there, so the opponent cannot answer it."),
    SQUEEZE("Squeeze", "Leaving the opponent a single move forces them to play where you want."),
    X_SQUARE("X-square", "The square next to an empty corner is usually a mistake, but here it wins.", breaksRule = true, oddOnly = true),
    C_SQUARE("C-square", "An edge square next to an empty corner is risky, but here it wins.", breaksRule = true),
    QUIET("Quiet move", "Flipping fewer discs leaves the opponent fewer good moves.", breaksRule = true),

    // Last, as it fits a great many endgames: a corner is often on offer and often not the answer.
    CORNER_REFUSED("Corner refused", "A corner is usually worth taking at once, but here taking it does not win.", breaksRule = true),
    ;

    /** Whether playing [square] in [position] has this theme. [score] is the move's exact score. */
    fun fits(position: Position, square: Int, score: Int): Boolean {
        val after = position.play(square)
        return when (this) {
            WIPEOUT -> score == Squares.COUNT
            LOCKOUT -> PuzzleTactics.passesInARow(position, square, LOCKOUT_PASSES) >= LOCKOUT_PASSES
            FORCED_PASS -> after.mustPass
            DENIAL -> deniedCorner(position, square) != null
            SAFE_CORNER -> cornerBeside(square)?.let { corner -> isKeptFrom(corner, position, after) } == true
            CORNER_GIFT -> after.legalMoves() and CORNERS and
                Bitboards.legalMoves(position.opponent, position.player).inv() != 0L
            // Every winning move has to fit, so a corner on offer here never wins.
            CORNER_REFUSED -> Squares.bit(square) and CORNERS == 0L && position.legalMoves() and CORNERS != 0L
            WEDGE -> isWedge(position, after, square)
            PARITY -> Bitboards.neighbours(Squares.bit(square)) and (position.black or position.white).inv() == 0L
            SQUEEZE -> after.legalMoves().countOneBits() == 1
            X_SQUARE -> Instinct.X_SQUARES[square]?.let { position.discAt(it) == null } == true
            C_SQUARE -> Instinct.C_SQUARES[square]?.let { position.discAt(it) == null } == true
            QUIET -> position.flips(square).countOneBits() == 1 &&
                position.legalSquares().all { it == square || position.flips(it).countOneBits() > 1 }
        }
    }

    /** Whether some legal move in [position] could have this theme, before anything is solved. */
    fun couldFit(position: Position): Boolean = when (this) {
        // Only an opponent with very few discs left can be wiped out this late.
        WIPEOUT -> position.opponent.countOneBits() <= WIPEOUT_DISCS
        else -> position.legalSquares().any { fits(position, it, 0) }
    }

    /** Whether an unusual puzzle can have this theme: one that breaks a rule of thumb, or a rare tactic. */
    val unusual: Boolean get() = breaksRule || special

    companion object {
        private const val CORNERS = -0x7EFFFFFFFFFFFF7FL
        private const val WIPEOUT_DISCS = 8
        private const val LOCKOUT_PASSES = 2

        /**
         * The theme every winning move in [moves] shares, preferring [wanted], then, with
         * [preferRuleBreakers], one that breaks a rule of thumb, then the most striking.
         */
        fun of(
            position: Position,
            moves: List<RankedMove>,
            wanted: PuzzleTheme? = null,
            preferRuleBreakers: Boolean = false,
        ): PuzzleTheme? {
            val shared = sharedBy(position, moves)
            if (shared.isEmpty()) return null
            return when {
                wanted != null && wanted in shared -> wanted
                preferRuleBreakers -> shared.firstOrNull { it.special } ?: shared.firstOrNull { it.breaksRule } ?: shared.firstOrNull()
                else -> shared.firstOrNull()
            }
        }

        /** Every theme all the winning moves in [moves] share, the most striking first. */
        fun sharedBy(position: Position, moves: List<RankedMove>): List<PuzzleTheme> {
            val winning = moves.filter { it.score > 0 }
            if (winning.isEmpty()) return emptyList()
            return entries.filter { theme -> winning.all { theme.fits(position, it.square, it.score) } }
        }

        private fun cornerBeside(square: Int): Int? = Instinct.cornerBeside(square)

        /**
         * A corner the opponent could play into now, or after every other move, that playing [square]
         * takes away from them while still leaving them a move, or null if there is none. A corner
         * beside [square] does not count: keeping the opponent out of that one is the unreachable corner.
         */
        fun deniedCorner(position: Position, square: Int): Int? {
            val left = position.play(square).legalMoves()
            if (left == 0L) return null
            val now = Bitboards.legalMoves(position.opponent, position.player)
            val others = position.legalSquares() - square
            val elsewhere = if (others.isEmpty()) 0L else others.fold(-1L) { open, other -> open and position.play(other).legalMoves() }
            val beside = cornerBeside(square)?.let(Squares::bit) ?: 0L
            val denied = (now or elsewhere) and left.inv() and Squares.bit(square).inv() and beside.inv() and CORNERS
            return if (denied == 0L) null else denied.countTrailingZeroBits()
        }

        /**
         * The corner is empty, the opponent cannot play there after this move, and whatever they reply,
         * the mover has an answer that still keeps them out of it.
         */
        private fun isKeptFrom(corner: Int, before: Position, after: Position): Boolean {
            val bit = Squares.bit(corner)
            if (before.discAt(corner) != null || after.legalMoves() and bit != 0L) return false
            return after.legalSquares().all { reply ->
                val mine = after.play(reply)
                when {
                    mine.isGameOver -> true
                    mine.mustPass -> mine.pass().legalMoves() and bit == 0L
                    else -> mine.legalSquares().any { answer -> mine.play(answer).legalMoves() and bit == 0L }
                }
            }
        }

        /** An edge square between two of the opponent's edge discs, which stay theirs. */
        private fun isWedge(before: Position, after: Position, square: Int): Boolean {
            val file = Squares.file(square)
            val rank = Squares.rank(square)
            val neighbours = when {
                (rank == 0 || rank == 7) && file in 1..6 -> listOf(square - 1, square + 1)
                (file == 0 || file == 7) && rank in 1..6 -> listOf(square - 8, square + 8)
                else -> return false
            }
            // After the move the opponent is to move, so their discs are the player's.
            return neighbours.all { Squares.bit(it) and before.opponent != 0L && Squares.bit(it) and after.player != 0L }
        }
    }
}

/**
 * A position the side to move can win. [moves] are every legal move's score, best first: the exact
 * final disc margin when [exact], otherwise the engine's estimate. Any move scoring above zero wins
 * and solves the puzzle, whatever its margin, and a draw does not. [grade] is how hard the answer
 * was measured to be, when it was, and [note] says in a sentence or two what makes this puzzle
 * special, for showing with its theme once it is over.
 */
data class Puzzle(
    val position: Position,
    val moves: List<RankedMove>,
    val exact: Boolean = true,
    val theme: PuzzleTheme? = null,
    val grade: PuzzleGrade? = null,
    val note: String? = null,
) {
    val best: RankedMove get() = moves.first()

    val winning: List<RankedMove> get() = moves.filter { it.score > 0 }

    fun wins(square: Int): Boolean = moves.any { it.square == square && it.score > 0 }

    val empties: Int get() = Squares.COUNT - position.blackCount - position.whiteCount

    /**
     * The measured rating when there is a [grade], less for each winning move past the first, which
     * makes the answer easier to find, and more when every winning move goes against what a beginner
     * is taught. Without a grade, an estimate: more empty squares means
     * more to read out, more moves that fail means more to rule out, and a theme goes against
     * instinct, while a second winning move makes the answer easier to find.
     */
    val rating: Int
        get() {
            grade?.let { grade ->
                val against = winning.isNotEmpty() && winning.all { HumanScale.againstBeginners(position, it.square) }
                return grade.rating - RATING_PER_SPARE * (winning.size - 1).coerceAtLeast(0) + if (against) AGAINST_BEGINNERS_POINTS else 0
            }
            val failing = (moves.size - winning.size).coerceAtMost(MAX_RATED_FAILING)
            val spare = (winning.size - 1).coerceAtLeast(0)
            val base = if (exact) BASE_RATING + RATING_PER_EMPTY * empties else ESTIMATE_RATING + empties
            return base + RATING_PER_FAILING * failing - RATING_PER_SPARE * spare + if (theme != null) THEME_BONUS else 0
        }

    private companion object {
        const val BASE_RATING = 600
        const val RATING_PER_EMPTY = 50
        const val ESTIMATE_RATING = 1_100
        const val RATING_PER_FAILING = 40
        const val MAX_RATED_FAILING = 8
        const val RATING_PER_SPARE = 100
        const val AGAINST_BEGINNERS_POINTS = 100
        const val THEME_BONUS = 100
    }
}

/** What building a puzzle is doing now, and how many positions it has tried so far. */
data class PuzzleProgress(val positions: Int, val step: PuzzleStep)

enum class PuzzleStep(val label: String) {
    PLAYING("Playing a game out"),
    SOLVING("Solving every move"),
    SCORING("Scoring every move"),
    CONFIRMING("Checking deeper"),
    GRADING("Measuring how hard it is"),
}

/**
 * Plays games out to the chosen stage and keeps the first position that makes a fair puzzle at the
 * level, measured to be as hard as the level asks. Once it holds a fair puzzle, a search settles
 * after half of [budgetMs] by [clock] for the closest fit found so far, one that misses only the
 * level's finer demands. Until then it keeps looking, reporting its progress, for up to
 * [CEILING_BUDGETS] times the budget: every search it makes is stopped by its node count, the same
 * work on every phone, so a phone several times slower than the reference one finds a puzzle all
 * the same, only later. With none by then, it gives up.
 *
 * Most puzzles come shipped with the app (see [PuzzleBank]); this builds the rest on the phone.
 */
class PuzzleMaker(
    private val engine: MoveEngine,
    private val random: Random,
    private val budgetMs: Long = BUDGET_MS,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MS },
) {
    private val grader = PuzzleGrader(engine)

    /** Whether the move just played in a game was a deliberate slip, which leaves the other side a move that punishes it. */
    private var slipped = false

    /** Returns null if stopped, unavailable or nothing suitable turned up in time. [avoid] is never the puzzle. */
    suspend fun make(
        level: PuzzleLevel,
        random: Random = this.random,
        avoid: Position? = null,
        onProgress: (PuzzleProgress) -> Unit = {},
    ): Puzzle? {
        val started = clock()
        val time = Budget(settleBy = started + budgetMs / 2, ceiling = started + budgetMs * CEILING_BUDGETS, avoid = avoid)
        return when {
            level == PuzzleLevel.DAILY || level.kind == PuzzleKind.UNUSUAL -> makeThemed(level, random, time, onProgress)
            level.kind == PuzzleKind.ENDGAME -> makeEndgame(level, random, time, onProgress)
            else -> makeEstimated(level, random, time, onProgress)
        }
    }

    /**
     * The daily puzzle for [day], counted in days from 1970-01-01, the same on every phone. Its games
     * are played by fixed rules from dice seeded by the date, never by the engine, and the engine is
     * only asked for exact solves, whose scores are the game's true outcome however fast the phone
     * is and whatever it searched before. Nothing depends on the clock, so a slow phone takes longer
     * but finds the same puzzle. Should a solve ever be cut short, the engine answers only some of
     * the moves and the build fails, so no other puzzle is ever chosen in its place, and trying again
     * builds the same one. Null if the engine is unavailable or stopped, or a solve was cut short.
     */
    suspend fun makeDaily(day: Long, onProgress: (PuzzleProgress) -> Unit = {}): Puzzle? {
        val dice = DailyDice(day)
        val level = PuzzleLevel.DAILY
        var kept: Puzzle? = null
        var keptRank = NO_RANK
        var solved = 0
        repeat(DAILY_GAMES) {
            onProgress(PuzzleProgress(solved, PuzzleStep.PLAYING))
            val from = level.empties.first + dice.nextInt(level.empties.last - level.empties.first + 1)
            var position = Position.START
            var plies = 0
            while (!position.isGameOver && empties(position) >= level.empties.first) {
                if (position.mustPass) {
                    position = position.pass()
                    continue
                }
                if (empties(position) <= from && position.legalMoves().countOneBits() > level.minFailing) {
                    onProgress(PuzzleProgress(++solved, PuzzleStep.SOLVING))
                    val moves = solveExactly(position, DAILY_SOLVE_LIMITS) ?: return null
                    if (isFair(level, position, moves)) {
                        val winning = moves.filter { it.score > 0 }.map { it.square }.toSet()
                        val (instincts, traps) = PuzzleGrade.instinctsOf(position, winning)
                        val theme = PuzzleTheme.of(position, moves)
                        val rank = when {
                            instincts.isNotEmpty() -> PLAIN_RANK
                            traps.isEmpty() -> COMMON_RANK
                            theme == null -> PREFERRED_RANK
                            else -> WANTED_RANK
                        }
                        if (rank < keptRank) {
                            kept = Puzzle(position, moves, theme = theme)
                            keptRank = rank
                        }
                    }
                    if (keptRank == WANTED_RANK || solved >= DAILY_MAX_SOLVES) return kept
                }
                position = position.play(dailyMove(position, plies++, dice))
            }
        }
        return kept
    }

    /** The exact score of every legal move, best first and squares in order among equals, or null if the engine did not answer them all. */
    private suspend fun solveExactly(position: Position, limits: SearchLimits): List<RankedMove>? {
        val moves = scoreAll(position, limits) ?: return null
        if (moves.isEmpty()) return null
        return moves.sortedWith(compareByDescending<RankedMove> { it.score }.thenBy { it.square })
    }

    /**
     * When a search with a puzzle to fall back on settles for it, and when one still without gives
     * up, by [clock]. [avoid] is the puzzle being replaced, which is passed over if it turns up again.
     */
    private class Budget(val settleBy: Long, val ceiling: Long, val avoid: Position?)

    /**
     * The closest fit a search has found so far: the first fair puzzle that [fitsLevel], whatever its
     * measured difficulty, or until one turns up, the first fair puzzle of any kind.
     */
    private class Fallback {
        var puzzle: Puzzle? = null
            private set
        private var fits = false

        fun offer(puzzle: Puzzle, fits: Boolean) {
            if (this.puzzle == null || (fits && !this.fits)) {
                this.puzzle = puzzle
                this.fits = fits
            }
        }
    }

    /**
     * Solves endgame positions exactly until one is as hard as the level asks, and of the typical kind.
     * Exact solves this late are quick, so it looks at many positions, until the budget settles for
     * the closest fit.
     */
    private suspend fun makeEndgame(level: PuzzleLevel, random: Random, time: Budget, onProgress: (PuzzleProgress) -> Unit): Puzzle? {
        var found: Puzzle? = null
        val fallback = Fallback()
        hunt(level, random, RANDOM_PERCENT, fromTop = false, MAX_ENDGAME_SOLVES, time, onProgress) { position, tried ->
            if (fallback.puzzle != null && clock() >= time.settleBy) return@hunt Look.DONE
            onProgress(PuzzleProgress(tried, PuzzleStep.SOLVING))
            val moves = scoreAll(position, SOLVE_LIMITS) ?: return@hunt Look.UNAVAILABLE
            if (!isFair(level, position, moves)) return@hunt Look.NEXT
            val puzzle = Puzzle(position, moves, theme = PuzzleTheme.of(position, moves))
            if (fitsLevel(level, position, moves)) {
                onProgress(PuzzleProgress(tried, PuzzleStep.GRADING))
                val graded = graded(puzzle, time)
                if (level.accepts(graded)) {
                    found = graded
                    return@hunt Look.DONE
                }
                fallback.offer(graded, fits = true)
            } else {
                fallback.offer(puzzle, fits = false)
            }
            Look.NEXT
        }
        return found ?: fallback.puzzle
    }

    /**
     * [puzzle] with its measured grade, or as it is if the engine did not answer or the build's time
     * ran out first: grading searches deep, and a slow phone should not wait on it past the ceiling.
     */
    private suspend fun graded(puzzle: Puzzle, time: Budget): Puzzle =
        grader.grade(puzzle) { clock() >= time.ceiling }?.let { puzzle.copy(grade = it) } ?: puzzle

    /**
     * Aims for one theme, picked at random so each comes up now and then, and solves only positions
     * that could give a better puzzle than the best kept so far. Unusual puzzles must have a theme,
     * aim for one that breaks a rule of thumb, and come from random games, which reach odd positions
     * sooner. A puzzle that fits the level is graded, and one as hard as the level asks is taken.
     * Odd boards with the idea a level asks for are rare and their endgames quick to solve, so an
     * unusual puzzle looks at many more positions, until the budget settles for the closest fit.
     */
    private suspend fun makeThemed(level: PuzzleLevel, random: Random, time: Budget, onProgress: (PuzzleProgress) -> Unit): Puzzle? {
        val unusual = level.kind == PuzzleKind.UNUSUAL
        val wanted = (if (unusual) UNUSUAL_THEMES else TARGET_THEMES).random(random)
        var kept: Puzzle? = null
        var keptRank = NO_RANK
        val settledRank = if (unusual) COMMON_RANK else PLAIN_RANK
        val randomPercent = if (unusual) ALL_RANDOM else RANDOM_PERCENT
        val looks = if (unusual) MAX_UNUSUAL_SOLVES else MAX_SOLVES
        hunt(level, random, randomPercent, fromTop = true, looks, time, onProgress) { position, tried ->
            if (kept != null && clock() >= time.settleBy) return@hunt Look.DONE
            if (possibleRank(position, wanted, unusual) >= keptRank) return@hunt Look.SKIP
            onProgress(PuzzleProgress(tried, PuzzleStep.SOLVING))
            val moves = scoreAll(position, SOLVE_LIMITS) ?: return@hunt Look.UNAVAILABLE
            if (isFair(level, position, moves)) {
                val theme = PuzzleTheme.of(position, moves, wanted, preferRuleBreakers = unusual)
                var puzzle = Puzzle(position, moves, theme = theme)
                var fits = fitsLevel(level, position, moves)
                if (fits && themedRank(theme, wanted, unusual, fits = true) < keptRank) {
                    onProgress(PuzzleProgress(tried, PuzzleStep.GRADING))
                    puzzle = graded(puzzle, time)
                    fits = level.accepts(puzzle)
                }
                val rank = themedRank(theme, wanted, unusual, fits)
                if (rank < keptRank) {
                    kept = puzzle
                    keptRank = rank
                }
            }
            when {
                keptRank == WANTED_RANK -> Look.DONE
                tried >= WANTED_THEME_SOLVES && keptRank <= settledRank -> Look.DONE
                else -> Look.NEXT
            }
        }
        return kept
    }

    /**
     * How well a fair themed puzzle fits, lower being better. For the daily: the wanted theme, any
     * theme, then none. For an unusual puzzle: the wanted theme, another rarely seen rule breaker or
     * rare tactic, a refused corner, which fits a great many endgames, then a theme that breaks no
     * rule; without a theme it will not do at all. A puzzle that misses the level's finer demands,
     * its measured difficulty among them, follows all of those.
     */
    private fun themedRank(theme: PuzzleTheme?, wanted: PuzzleTheme, unusual: Boolean, fits: Boolean): Int {
        val rank = when {
            theme == wanted -> WANTED_RANK
            !unusual -> if (theme != null) PREFERRED_RANK else PLAIN_RANK
            theme == null -> return NO_RANK
            theme == PuzzleTheme.CORNER_REFUSED -> COMMON_RANK
            theme.unusual -> PREFERRED_RANK
            else -> PLAIN_RANK
        }
        return if (fits) rank else rank + MISFIT_RANKS
    }

    /**
     * The best [themedRank] solving [position] could give, judged before solving it. For an unusual
     * puzzle, a board that is not odd and has no rare idea on offer can only give one that misses
     * the level, as it cannot be truly unusual.
     */
    private fun possibleRank(position: Position, wanted: PuzzleTheme, unusual: Boolean): Int {
        val rank = when {
            wanted.couldFit(position) -> WANTED_RANK
            !unusual -> if (PuzzleTheme.entries.any { it.couldFit(position) }) PREFERRED_RANK else PLAIN_RANK
            UNUSUAL_THEMES.any { it.couldFit(position) } -> PREFERRED_RANK
            PuzzleTheme.CORNER_REFUSED.couldFit(position) -> COMMON_RANK
            PuzzleTheme.entries.any { it.couldFit(position) } -> PLAIN_RANK
            else -> NO_RANK
        }
        val canBeUnusual = HumanScale.oddBoard(position) || PuzzleTheme.entries.any { it.oddOnly && it.couldFit(position) }
        return if (unusual && rank != NO_RANK && !canBeUnusual) rank + MISFIT_RANKS else rank
    }

    /**
     * Too early to solve, so two quick searches screen out positions whose runner-up is close behind,
     * a deep search scores every move, and a deeper search of the winning moves and the best of the
     * rest has to agree. Most positions cost only the quick look. The games are played mostly well,
     * so they stay close enough for a single move to decide them, with a slip now and then for the
     * other side to punish.
     */
    private suspend fun makeEstimated(level: PuzzleLevel, random: Random, time: Budget, onProgress: (PuzzleProgress) -> Unit): Puzzle? {
        var found: Puzzle? = null
        val fallback = Fallback()
        hunt(level, random, ESTIMATE_RANDOM_PERCENT, fromTop = true, MAX_ESTIMATES, time, onProgress, ESTIMATE_SLIP_PERCENT) { position, tried ->
            if (fallback.puzzle != null && clock() >= time.settleBy) return@hunt Look.DONE
            onProgress(PuzzleProgress(tried, PuzzleStep.SCORING))
            // Only winning moves can be within the gap of the best, so a longer list has too many of them.
            val gap = level.clearWin - level.clearLoss
            val glance = engine.nearBestMoves(position, GLANCE_LIMITS, gap - 1) ?: return@hunt Look.UNAVAILABLE
            if (glance.size > level.maxWinning || glance[0].score < GLANCE_WIN) return@hunt Look.NEXT
            val near = engine.nearBestMoves(position, ESTIMATE_LIMITS, gap - 1) ?: return@hunt Look.UNAVAILABLE
            if (near.size > level.maxWinning || near[0].score < level.clearWin) return@hunt Look.NEXT
            val moves = scoreAll(position, ESTIMATE_LIMITS) ?: return@hunt Look.UNAVAILABLE
            if (!isFair(level, position, moves)) return@hunt Look.NEXT
            onProgress(PuzzleProgress(tried, PuzzleStep.CONFIRMING))
            val puzzle = confirm(level, position, moves) ?: return@hunt Look.NEXT
            if (fitsLevel(level, position, puzzle.moves)) {
                onProgress(PuzzleProgress(tried, PuzzleStep.GRADING))
                val graded = graded(puzzle, time)
                if (level.accepts(graded)) {
                    found = graded
                    return@hunt Look.DONE
                }
                fallback.offer(graded, fits = true)
            } else {
                fallback.offer(puzzle, fits = false)
            }
            Look.NEXT
        }
        return found ?: fallback.puzzle
    }

    /**
     * Searches each winning move after the first, then the best of the rest, deeper. The deeper best
     * has to be one of the winning moves each time, and the puzzle is kept only if it is still fair
     * with the deeper scores.
     */
    private suspend fun confirm(level: PuzzleLevel, position: Position, moves: List<RankedMove>): Puzzle? {
        val winning = moves.filter { it.score > 0 }.map { it.square }
        val runnerUp = moves.first { it.score <= 0 }.square
        val deeper = mutableMapOf<Int, Int>()
        for (square in winning.drop(1) + runnerUp) {
            val check = engine.reviewMove(position, CONFIRM_LIMITS, square) ?: return null
            if (check.best !in winning) return null
            deeper[check.best] = check.bestScore
            deeper[square] = check.playedScore
        }
        val confirmed = moves.map { move -> deeper[move.square]?.let { move.copy(score = it) } ?: move }
            .withSymmetricMovesEqual(position)
        return if (isFair(level, position, confirmed)) Puzzle(position, confirmed, exact = false) else null
    }

    private enum class Look { SKIP, NEXT, DONE, UNAVAILABLE }

    /**
     * Plays games into [level]'s range, from its top or from a random point in it, and offers each
     * position with enough moves to [look] on the way down. Stops when [look] is done, the engine is
     * unavailable, [maxLooks] positions have been looked at without a skip, or [time] reaches its
     * ceiling. Settling for a puzzle already held is up to [look].
     */
    private suspend fun hunt(
        level: PuzzleLevel,
        random: Random,
        randomPercent: Int,
        fromTop: Boolean,
        maxLooks: Int,
        time: Budget,
        onProgress: (PuzzleProgress) -> Unit,
        slipPercent: Int = 0,
        look: suspend (position: Position, tried: Int) -> Look,
    ) {
        var tried = 0
        // Random games cost no searching, so many more of them can be played.
        val games = if (randomPercent == ALL_RANDOM) MAX_RANDOM_GAMES else MAX_GAMES
        repeat(games) {
            if (clock() >= time.ceiling) return
            onProgress(PuzzleProgress(tried, PuzzleStep.PLAYING))
            val from = if (fromTop) level.empties.last else level.empties.random(random)
            var position = Position.START
            var plies = 0
            while (!position.isGameOver && empties(position) >= level.empties.first) {
                if (position.mustPass) {
                    position = position.pass()
                    continue
                }
                // With slips in the games, a puzzle mostly turns up just after one, where a single move punishes it,
                // so only some of the other positions are looked at: a slow phone gets through more games.
                val likely = slipPercent == 0 || slipped || random.nextInt(100) < LOOK_PERCENT
                if (likely && empties(position) <= from && position.legalMoves().countOneBits() > level.minFailing && position != time.avoid) {
                    if (clock() >= time.ceiling) return
                    when (look(position, tried + 1)) {
                        Look.SKIP -> Unit
                        Look.NEXT -> if (++tried >= maxLooks) return
                        Look.DONE, Look.UNAVAILABLE -> return
                    }
                }
                position = position.play(nextMove(position, plies++, random, randomPercent, slipPercent) ?: return)
            }
        }
    }

    /** Every legal move scored, best first, an empty list if the engine missed some, or null if it is unavailable. */
    private suspend fun scoreAll(position: Position, limits: SearchLimits): List<RankedMove>? {
        val scored = engine.scoreMoves(position, limits) ?: return null
        val legal = position.legalSquares()
        val isComplete = scored.size == legal.size && scored.map { it.square }.toSet() == legal.toSet()
        // Each move is scored by its own search, so mirror-image moves are given the same score.
        return if (isComplete) scored.withSymmetricMovesEqual(position) else emptyList()
    }

    private fun empties(position: Position): Int = Squares.COUNT - position.blackCount - position.whiteCount

    /**
     * A random move early on and now and then, a slip [slipPercent] of the time, otherwise a quick
     * engine move. Null if the engine is unavailable.
     */
    private suspend fun nextMove(position: Position, plies: Int, random: Random, randomPercent: Int, slipPercent: Int): Int? {
        slipped = false
        val legal = position.legalSquares()
        if (plies < RANDOM_OPENING_PLIES || random.nextInt(100) < randomPercent) return legal.random(random)
        if (slipPercent > 0 && random.nextInt(100) < slipPercent) {
            slip(position, random)?.let { move ->
                slipped = true
                return move
            }
        }
        val answer = engine.bestMove(position, PLAYOUT_LIMITS) ?: return null
        return if (position.isLegal(answer)) answer else legal.random(random)
    }

    /**
     * A move a quick look puts clearly, but not hopelessly, behind the best: the kind of mistake a
     * single good reply punishes. Null if there is none, or the engine did not answer.
     */
    private suspend fun slip(position: Position, random: Random): Int? {
        val moves = engine.scoreMoves(position, GLANCE_LIMITS)?.filter { position.isLegal(it.square) } ?: return null
        val best = moves.maxOfOrNull { it.score } ?: return null
        return moves.filter { best - it.score in SLIP_LOSS }.randomOrNull(random)?.square
    }

    /**
     * A move of the daily puzzle's games, chosen without the engine: at random early on and now and
     * then, otherwise by [dailyValue], the highest valued with the dice settling ties.
     */
    private fun dailyMove(position: Position, plies: Int, dice: DailyDice): Int {
        val legal = position.legalSquares()
        if (plies < RANDOM_OPENING_PLIES || dice.nextInt(100) < DAILY_RANDOM_PERCENT) return legal[dice.nextInt(legal.size)]
        val values = legal.map { dailyValue(position, it) }
        val best = values.max()
        val top = legal.filterIndexed { index, _ -> values[index] == best }
        return top[dice.nextInt(top.size)]
    }

    companion object {
        /** Whether every legal move in [position], scored in [moves], makes a puzzle at [level]: fair, and as the level asks. */
        fun suits(level: PuzzleLevel, position: Position, moves: List<RankedMove>): Boolean =
            isFair(level, position, moves) && fitsLevel(level, position, moves)

        /**
         * What every puzzle needs: every legal move scored, a win, but only by a few of the moves,
         * at least two that do not win, and nothing left for search noise to decide.
         */
        fun isFair(level: PuzzleLevel, position: Position, moves: List<RankedMove>): Boolean {
            if (moves.size != position.legalMoves().countOneBits()) return false
            val winning = moves.filter { it.score > 0 }
            val failing = moves.filter { it.score <= 0 }
            if (winning.size !in 1..level.maxWinning || failing.size < MIN_FAILING) return false
            return winning.none { it.score < level.clearWin } && failing.none { it.score > level.clearLoss }
        }

        /**
         * What the level asks for on top of a fair puzzle, before its difficulty is measured: enough
         * moves that fail, more than win, and winning moves that stand out from the rest when the
         * level wants that.
         */
        fun fitsLevel(level: PuzzleLevel, position: Position, moves: List<RankedMove>): Boolean {
            val winning = moves.filter { it.score > 0 }
            val failing = moves.filter { it.score <= 0 }
            if (failing.size < maxOf(level.minFailing, winning.size + 1)) return false
            val worstWin = winning.minOfOrNull { it.score } ?: return false
            val bestLoss = failing.maxOfOrNull { it.score } ?: return true
            return worstWin - bestLoss >= level.minGap
        }

        /**
         * How a move of the daily puzzle's games is valued: corners won, the opponent's moves taken
         * away and the squares held, as a player who never reads ahead might weigh them.
         */
        private fun dailyValue(position: Position, square: Int): Int {
            val after = position.play(square)
            val corner = if (Squares.bit(square) and CORNER_BITS != 0L) DAILY_CORNER_WORTH else 0
            val cornersGiven = (after.legalMoves() and CORNER_BITS).countOneBits() * DAILY_CORNER_WORTH
            return corner - cornersGiven - DAILY_MOBILITY_WORTH * after.legalMoves().countOneBits() +
                if (Instinct.isSafe(position, square)) DAILY_SAFE_WORTH else 0
        }

        /** How long a puzzle may take to find. Half of it is spent looking for a better fit than one already found. */
        const val BUDGET_MS = 20_000L

        /**
         * How many budgets a search keeps looking while it has found nothing at all: enough for a phone
         * eight times slower than the reference one to do the work the budget allows there.
         */
        const val CEILING_BUDGETS = 10L

        private const val NANOS_PER_MS = 1_000_000L
        private const val CORNER_BITS = -0x7EFFFFFFFFFFFF7FL
        private const val MIN_FAILING = 2
        private const val MAX_GAMES = 150
        private const val MAX_RANDOM_GAMES = 2_000
        private const val MAX_SOLVES = 100
        private const val MAX_UNUSUAL_SOLVES = 1_000
        private const val MAX_ENDGAME_SOLVES = 400
        private const val WANTED_THEME_SOLVES = 30
        private const val MAX_ESTIMATES = 1_000
        private const val GLANCE_WIN = 2
        private const val RANDOM_OPENING_PLIES = 8

        // Mostly good play keeps games close, and close positions are where a single move decides.
        private const val RANDOM_PERCENT = 8
        private const val ESTIMATE_RANDOM_PERCENT = 5
        private const val ESTIMATE_SLIP_PERCENT = 25

        /** How often a position not just after a slip is looked at in a game with slips. */
        private const val LOOK_PERCENT = 30

        /** How many discs behind the best a slip is: a real mistake, short of throwing the game away. */
        private val SLIP_LOSS = 6..16
        private const val ALL_RANDOM = 100

        // How well a themed puzzle fits, best first. See themedRank.
        private const val WANTED_RANK = 0
        private const val PREFERRED_RANK = 1
        private const val COMMON_RANK = 2
        private const val PLAIN_RANK = 3
        private const val MISFIT_RANKS = 4
        private const val NO_RANK = Int.MAX_VALUE

        /** Wipeouts are too rare to aim for, so they only turn up by luck. */
        private val TARGET_THEMES = PuzzleTheme.entries - PuzzleTheme.WIPEOUT

        /**
         * What an unusual puzzle aims for: a theme that breaks a rule of thumb or a rare tactic, but for
         * a refused corner, which turns up all the time, and a wipeout, which is too rare to aim for.
         */
        private val UNUSUAL_THEMES = PuzzleTheme.entries.filter { it.unusual } - PuzzleTheme.CORNER_REFUSED - PuzzleTheme.WIPEOUT

        // The daily puzzle's games: how many, how many positions may be solved, and how they are played.
        private const val DAILY_GAMES = 200
        private const val DAILY_MAX_SOLVES = 150
        private const val DAILY_RANDOM_PERCENT = 15
        private const val DAILY_CORNER_WORTH = 20
        private const val DAILY_MOBILITY_WORTH = 2
        private const val DAILY_SAFE_WORTH = 6

        /**
         * One thread and a node budget far beyond what a daily's empty squares need, so every solve
         * finishes: a few million positions at most, a second or two on a phone six times slower than
         * the reference one. The time limit is only a safety net, and one it stops fails the build.
         */
        private val DAILY_SOLVE_LIMITS = SearchLimits(level = 60, threads = 1, hashBits = 20, timeMs = 120_000L, nodes = 4_000_000_000L)

        private val PLAYOUT_LIMITS = referenceSearch(level = 4, ms = 500L)
        private val SOLVE_LIMITS = referenceSearch(level = 60, ms = 4_000L)
        private val GLANCE_LIMITS = referenceSearch(level = 8, ms = 1_000L)
        private val ESTIMATE_LIMITS = referenceSearch(level = 12, ms = 4_000L)
        private val CONFIRM_LIMITS = referenceSearch(level = 16, ms = 4_000L)

        /** How many times longer than on the reference phone a search may take before its safety net stops it. */
        private const val SAFETY_TIMES = 30L

        /**
         * A single-threaded search at [level] doing at most what [ms] buys on the reference phone, as
         * a node count, so every phone does the same work and finds the same moves, a slow one later.
         * The time limit is only a safety net, far beyond what a phone eight times slower needs.
         */
        private fun referenceSearch(level: Int, ms: Long): SearchLimits =
            SearchLimits(level = level, threads = 1, hashBits = 20, timeMs = ms * SAFETY_TIMES, nodes = ms * ReferencePhone.nodesPerMs(1))
    }
}

/**
 * The dice the daily puzzle is built from: SplitMix64, written out here so the same date rolls the
 * same numbers on every phone and with every version of the Kotlin library.
 */
internal class DailyDice(seed: Long) {
    private var state = seed

    fun nextLong(): Long {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr 30)) * MIX_1
        z = (z xor (z ushr 27)) * MIX_2
        return z xor (z ushr 31)
    }

    /** A number from 0 until [bound]. The slight lean toward small numbers does not matter here. */
    fun nextInt(bound: Int): Int = ((nextLong() ushr 1) % bound).toInt()

    private companion object {
        const val GOLDEN_GAMMA = -0x61c8864680b583ebL
        const val MIX_1 = -0x40a7b892e31b1a47L
        const val MIX_2 = -0x6b2fb644ecceee15L
    }
}
