package app.offlineothello.engine

import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Builds the shipped puzzle bank, app/src/main/assets/puzzles.txt (see [PuzzleBank]), on the engine
 * built to WebAssembly. It only runs when asked, in two steps that can be repeated:
 *
 * `gradlew :app:testDebugUnitTest --tests "*PuzzleBankBuilder" -Pofflineothello.puzzlebank=true
 *  -Pofflineothello.puzzlebank.minutes=60 -Pofflineothello.puzzlebank.seed=1`
 *
 * hunts for candidates and adds every fair one, graded, to app/build/puzzlebank/fair-<seed>.txt;
 * runs with other seeds add more. Then, and with `-Pofflineothello.puzzlebank.assemble=true` on its own,
 * the bank is assembled from every candidate found so far: each goes to the level of its tier and
 * kind, or to the daily puzzles, until the quotas are met. Other settings (each
 * `-Pofflineothello.puzzlebank.<name>=`): workers, each with its own engine (4 by default); out, the bank
 * to write; and quotas as `EASY=150,HARD=150,DAILY=1096`.
 *
 * Games are played out from the start by the engine at shallow levels, at random, or by a player
 * that keeps its own discs few, which reaches the odd positions unusual puzzles come from. Endgames
 * up to [EXACT_EMPTIES] empty squares are solved exactly, and earlier positions are scored, then
 * checked deeper. A puzzle has at most [MAX_WINNERS] winning moves and is graded by [PuzzleGrader]:
 * its tier on the human scale (tools/puzzle-difficulty.md) decides its level. The endgame, midgame
 * and opening kinds take only typical positions from well-played games, and the unusual kind only
 * truly unusual ones, odd boards above all, which come with a note on what makes them special.
 * Each fair candidate's measurements also go to app/build/puzzlebank/candidates.csv, for checking
 * the grading.
 */
class PuzzleBankBuilder {

    private fun setting(name: String): String? = System.getProperty("offlineothello.puzzlebank.$name")

    private enum class Source { ENDGAME, MIDGAME, OPENING, UNUSUAL }

    /** A fair candidate: its puzzle, and the kind of game it came from. */
    private class Candidate(val puzzle: Puzzle, val source: Source)

    /** The puzzles chosen for each pool so far. Shared by the workers, so every call holds its lock. */
    private class Pools(val quotas: Map<String, Int>) {
        val kept = quotas.keys.associateWith { mutableListOf<Candidate>() }

        /** How many of the daily puzzles, the first ones, were already shipped and keep their days. */
        var shippedDailies = 0
        private val seen = HashSet<Triple<Long, Long, *>>()
        var candidates = 0
        var fair = 0
        private val spentMs = mutableMapOf<Source, Long>()

        @Synchronized
        fun wants(pool: String): Boolean = (kept[pool]?.size ?: 0) < (quotas[pool] ?: 0)

        @Synchronized
        fun isNew(position: Position): Boolean = position.symmetryKey() !in seen

        @Synchronized
        fun see(position: Position) {
            seen += position.symmetryKey()
        }

        /**
         * Puts [candidate] in an unusual level if it can go in one, as those are the hardest to fill,
         * and otherwise in whichever of [places] is least full for its quota, so long as the pool
         * still has room for its theme. Unless [relaxed], an easy level keeps room for puzzles with
         * several winning moves. Returns the pool, or null if none took it.
         */
        @Synchronized
        fun place(candidate: Candidate, places: List<String>, relaxed: Boolean = false): String? {
            val theme = candidate.puzzle.theme
            val single = candidate.puzzle.winning.size == 1
            val open = places.filter { pool ->
                wants(pool) && (theme == null || pool == DAILY_POOL ||
                    kept.getValue(pool).count { it.puzzle.theme == theme } < themeLimit(pool, theme)) &&
                    (relaxed || !single || !pool.endsWith("EASY") ||
                        kept.getValue(pool).count { it.puzzle.winning.size == 1 } < quotas.getValue(pool) * EASY_SINGLE_SHARE)
            }
            val pool = open.firstOrNull { it.startsWith(UNUSUAL_PREFIX) }
                ?: open.minByOrNull { kept.getValue(it).size.toDouble() / quotas.getValue(it) } ?: return null
            kept.getValue(pool) += candidate
            return pool
        }

        /**
         * No one theme may take more than its share of a level, so each level stays varied. The
         * unusual levels mix their ideas most, though the easy one has fewer ideas to mix: few odd
         * ones are found by a beginner's rule of thumb.
         */
        private fun themeLimit(pool: String, theme: PuzzleTheme): Int {
            val share = when {
                pool.startsWith(UNUSUAL_PREFIX) && theme == PuzzleTheme.CORNER_REFUSED -> 0.1
                pool == PuzzleLevel.UNUSUAL_EASY.name -> 0.3
                pool.startsWith(UNUSUAL_PREFIX) -> 0.2
                theme == PuzzleTheme.CORNER_REFUSED -> 0.25
                else -> 0.3
            }
            return (quotas.getValue(pool) * share).toInt().coerceAtLeast(1)
        }

        @Synchronized
        fun spent(source: Source, since: Long) {
            spentMs.merge(source, (System.nanoTime() - since) / 1_000_000, Long::plus)
        }

        @Synchronized
        fun done(): Boolean = quotas.keys.none { wants(it) }

        @Synchronized
        fun summary(): String = kept.entries.joinToString(" ") { (pool, list) -> "$pool=${list.size}/${quotas[pool]}" } +
            " | ms " + spentMs.entries.joinToString(" ") { "${it.key}=${it.value}" }

        @Synchronized
        fun wantsUnusual(): Boolean = POOLS_OF.getValue(Source.UNUSUAL).any { wants(it) }

        /** Which kinds of game still have pools to fill. */
        @Synchronized
        fun neededSources(): List<Source> = Source.entries.filter { source -> POOLS_OF.getValue(source).any { wants(it) } }
    }

    @Test
    fun buildPuzzleBank() {
        assumeTrue("Run with -Pofflineothello.puzzlebank=true", System.getProperty("offlineothello.puzzlebank") != null)
        val project = projectDir()
        val work = File(project, "app/build/puzzlebank").apply { mkdirs() }
        val out = setting("out")?.let { path -> File(path).takeIf { it.isAbsolute } ?: File(project, path) }
            ?: File(project, "app/src/main/assets/${PuzzleBank.ASSET}")
        val quotas = DEFAULT_QUOTAS.toMutableMap()
        setting("quotas")?.split(',')?.forEach { part ->
            val (name, count) = part.split('=')
            quotas[name.trim()] = count.trim().toInt()
        }
        if (setting("assemble") == null) hunt(work, quotas, out)
        val pools = assemble(work, quotas, out)
        rewriteNotes(pools)
        writeBank(pools, out)
        println("PUZZLEBANK assembled ${out.name}: ${pools.summary()}")
    }

    /** Hunts for candidates until every quota could be met or time is up, steering by what is still wanted. */
    private fun hunt(work: File, quotas: Map<String, Int>, shipped: File) {
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", WasmEngine.startOrNull()?.also { it.close() } != null)
        val workers = setting("workers")?.toInt() ?: DEFAULT_WORKERS
        val minutes = setting("minutes")?.toLong() ?: DEFAULT_MINUTES
        val seed = setting("seed")?.toInt() ?: 1
        val found = File(work, "fair-$seed.txt")
        val features = File(work, "candidates.csv")
        if (!features.exists()) features.writeText(FEATURE_HEADER + "\n")
        // Candidates found by earlier runs count toward the quotas, so a new run looks for what is missing.
        val pools = assemble(work, quotas, shipped)
        println("PUZZLEBANK starting from ${pools.summary()}")

        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(minutes)
        val started = System.nanoTime()
        val executor = Executors.newFixedThreadPool(workers)
        val jobs = (0 until workers).map { worker ->
            executor.submit {
                val engine = checkNotNull(WasmEngine.startOrNull())
                try {
                    val hunter = Hunter(engine, Random(seed * 1_000 + worker), pools, found, features, deadline)
                    var lastReport = System.nanoTime()
                    var round = 0
                    runBlocking {
                        while (System.nanoTime() < deadline && !pools.done()) {
                            val needed = pools.neededSources()
                            if (needed.isEmpty()) break
                            // Each worker keeps to its own kinds of game while they are wanted, so the slow ones get time too.
                            val preferred = PREFERRED[worker % PREFERRED.size].filter { it in needed }
                            val source = (preferred.ifEmpty { needed })[round++ % preferred.ifEmpty { needed }.size]
                            hunter.play(source)
                            if (worker == 0 && System.nanoTime() - lastReport > TimeUnit.MINUTES.toNanos(REPORT_MINUTES)) {
                                lastReport = System.nanoTime()
                                val elapsed = (System.nanoTime() - started) / NANOS_PER_MINUTE
                                println("PUZZLEBANK %.1f min, %d candidates, %d fair: %s".format(elapsed, pools.candidates, pools.fair, pools.summary()))
                            }
                        }
                    }
                } finally {
                    engine.close()
                }
            }
        }
        jobs.forEach { it.get() }
        executor.shutdown()
        executor.awaitTermination(1, TimeUnit.MINUTES)
        println("PUZZLEBANK hunt done: ${pools.candidates} candidates, ${pools.fair} fair: ${pools.summary()}")
    }

    /** Looks for puzzles in games of one kind, keeping every fair one and placing it in a pool. */
    private inner class Hunter(
        private val engine: WasmEngine,
        private val random: Random,
        private val pools: Pools,
        private val found: File,
        private val features: File,
        private val deadline: Long,
    ) {
        private val grader = PuzzleGrader(engine)

        /** Whether the last move played was a deliberate slip, which leaves the other side a move that punishes it. */
        private var slipped = false

        suspend fun play(source: Source) {
            // Unusual puzzles come mostly from well-played games, as endgames do, and the rest from odd ones.
            val style = when {
                source == Source.UNUSUAL && random.nextInt(100) < ODD_GAME_PERCENT -> ODD_STYLES.random(random)
                random.nextInt(100) < RANDOM_GAME_PERCENT -> Style.RANDOM
                else -> Style.ENGINE
            }
            val range = when {
                source == Source.ENDGAME -> ENDGAME_EMPTIES
                source == Source.MIDGAME -> PuzzleLevel.MIDGAME.empties
                source == Source.OPENING -> PuzzleLevel.OPENING.empties
                style == Style.ENGINE -> UNUSUAL_ENDGAME_EMPTIES
                else -> UNUSUAL_EMPTIES
            }
            var position = Position.START
            var plies = 0
            while (!position.isGameOver && empties(position) >= range.first && System.nanoTime() < deadline) {
                if (position.mustPass) {
                    position = position.pass()
                    continue
                }
                val playable = position.legalMoves().countOneBits() >= MIN_MOVES && pools.isNew(position)
                // Any game can reach an early wipeout, a puzzle rare enough to look for everywhere.
                val wipeouts = if (playable && empties(position) > EXACT_EMPTIES && pools.wantsUnusual()) earlyWipeouts(position) else emptySet()
                if (wipeouts.size == 1) {
                    consider(position, Source.UNUSUAL, wipeouts)
                } else if (playable && empties(position) <= range.last) {
                    // Estimated stages cost more to score, so only some of their positions are looked at, but
                    // always the one just after a slip, where a single move is most likely to stand out.
                    val look = when (source) {
                        Source.MIDGAME, Source.OPENING -> slipped || random.nextInt(100) < ESTIMATE_LOOK_PERCENT
                        else -> true
                    }
                    if (look) consider(position, source)
                }
                position = position.play(move(position, plies++, style, source))
            }
        }

        private suspend fun move(position: Position, plies: Int, style: Style, source: Source): Int {
            slipped = false
            val legal = position.legalSquares()
            if (plies < OPENING_RANDOM_PLIES) return legal.random(random)
            return when (style) {
                Style.RANDOM -> legal.random(random)
                // Flipping few keeps one's own discs few, the way to reach a position where they can all be lost.
                Style.FEW_DISCS -> if (random.nextInt(100) < FEW_DISCS_RANDOM_PERCENT) {
                    legal.random(random)
                } else {
                    legal.minBy { position.flips(it).countOneBits() * 10 + random.nextInt(10) }
                }
                Style.MIXED -> if (random.nextInt(100) < 50) legal.random(random) else engineMove(position, 2)
                Style.ENGINE -> {
                    val slip = source == Source.MIDGAME || source == Source.OPENING
                    when {
                        random.nextInt(100) < ENGINE_RANDOM_PERCENT -> legal.random(random)
                        slip && random.nextInt(100) < SLIP_PERCENT -> slip(position)?.also { slipped = true } ?: engineMove(position, PLAYOUT_LEVELS.last())
                        else -> engineMove(position, PLAYOUT_LEVELS.random(random))
                    }
                }
            }
        }

        private suspend fun engineMove(position: Position, level: Int): Int =
            engine.bestMove(position, playLimits(level))?.takeIf { position.isLegal(it) } ?: position.legalSquares().random(random)

        /** A move a quick look puts clearly behind the best, the kind of slip a good reply punishes. */
        private suspend fun slip(position: Position): Int? {
            val moves = engine.scoreMoves(position, playLimits(SLIP_LEVEL)) ?: return null
            val best = moves.maxOfOrNull { it.score } ?: return null
            return moves.filter { best - it.score in SLIP_LOSS && position.isLegal(it.square) }.randomOrNull(random)?.square
        }

        /** The moves that force a wipeout within a few moves, looked for only while the opponent has few discs. */
        private fun earlyWipeouts(position: Position): Set<Int> =
            if (position.opponent.countOneBits() <= WIPEOUT_DISCS) PuzzleTactics.wipeoutMoves(position, WIPEOUT_MOVES) else emptySet()

        private suspend fun consider(position: Position, source: Source, known: Set<Int>? = null) {
            val exact = empties(position) <= EXACT_EMPTIES
            // An unusual puzzle needs something unusual on offer before anything is searched.
            val wipeouts = known ?: if (source == Source.UNUSUAL) earlyWipeouts(position) else emptySet()
            if (source == Source.UNUSUAL && !exact) {
                // Early, the rare ideas are worth a deep look every time: a forced pass, a corner kept out of
                // reach or taken away; a corner gift or an X-square only now and then, as they are common.
                val rare = wipeouts.size == 1 || EARLY_THEMES.any { it.couldFit(position) }
                if (!rare && random.nextInt(100) >= EARLY_RULE_BREAKER_PERCENT) return
            }
            if (source == Source.UNUSUAL && exact && wipeouts.isEmpty() && UNUSUAL_THEMES.none { it.couldFit(position) }) return
            pools.see(position)
            synchronized(pools) { pools.candidates++ }
            val started = System.nanoTime()
            try {
                val puzzle = (if (exact) solved(position) else estimated(position, wipeouts)) ?: return
                if (puzzle.winning.size !in 1..MAX_WINNERS || puzzle.moves.size - puzzle.winning.size < MIN_FAILING) return
                val theme = PuzzleTheme.of(position, puzzle.moves, preferRuleBreakers = source == Source.UNUSUAL || !puzzle.exact)
                val grade = grader.grade(puzzle) ?: return
                var graded = puzzle.copy(theme = theme, grade = grade)
                if (theme?.unusual == true) graded = graded.copy(note = PuzzleNotes.write(graded, line(engine, graded)))
                synchronized(pools) { pools.fair++ }
                val candidate = Candidate(graded, source)
                synchronized(found) { found.appendText(PuzzleBank.encode(source.name, graded) + "\n") }
                val pool = pools.place(candidate, places(candidate))
                record(graded, source, pool)
            } finally {
                pools.spent(source, started)
            }
        }

        /**
         * Every move's exact score, best first, or null if the engine missed one. One search for the
         * best score and one for the moves that win screen out most positions before every move is
         * solved: none may win, or more than an easy puzzle allows.
         */
        private suspend fun solved(position: Position): Puzzle? {
            val status = engine.search(position, SOLVE_LIMITS)?.status ?: return null
            if (!status.isExactSolve || status.score <= 0) return null
            val winning = engine.nearBestMoves(position, SOLVE_LIMITS, status.score - 1) ?: return null
            if (winning.size > MAX_WINNERS) return null
            val moves = engine.scoreMoves(position, SOLVE_LIMITS) ?: return null
            if (moves.size != position.legalMoves().countOneBits()) return null
            return Puzzle(position, canonical(moves.withSymmetricMovesEqual(position)), exact = true)
        }

        /**
         * Every move scored, kept only with a few clear winners: a quick look at every move, then a
         * deeper one, must each see the same winners clear of the rest, and a deeper search still of
         * the other winners and the closest rivals must agree. A wipeout that can be forced scores
         * its full 64.
         */
        private suspend fun estimated(position: Position, wipeouts: Set<Int>): Puzzle? {
            val bands = bandsFor(position)
            val easy = if (bands == PuzzleLevel.OPENING) PuzzleLevel.OPENING_EASY else PuzzleLevel.MIDGAME_EASY
            if (wipeouts.isEmpty()) {
                val glance = engine.scoreMoves(position, GLANCE_LIMITS) ?: return null
                val leaders = glance.filter { it.score >= bands.clearWin - 1 }.map { it.square }.toSet()
                if (leaders.size !in 1..MAX_WINNERS || glance.any { it.square !in leaders && it.score > bands.clearLoss + 1 }) return null
                // Once the easy level is full, three winners, or one a rule of thumb finds and a shallow look sees, is not worth checking further.
                if (!pools.wants(easy.name)) {
                    if (leaders.size == MAX_WINNERS) return null
                    val winner = leaders.singleOrNull()
                    if (winner != null && PuzzleGrade.instinctsOf(position, leaders).first.isNotEmpty() &&
                        engine.bestMove(position, playLimits(SHALLOW_LEVEL)) == winner
                    ) {
                        return null
                    }
                }
            }
            val scored = engine.scoreMoves(position, SCORE_LIMITS) ?: return null
            if (scored.size != position.legalMoves().countOneBits()) return null
            var moves = canonical(scored.map { if (it.square in wipeouts) it.copy(score = Squares.COUNT) else it }.withSymmetricMovesEqual(position))
            val winners = moves.filter { it.score >= bands.clearWin }.map { it.square }.toSet()
            if (winners.size !in 1..MAX_WINNERS) return null
            val deeper = moves.associate { it.square to it.score }.toMutableMap()
            val rivals = moves.filter { it.square !in winners }.take(CONFIRMED_RIVALS)
            for (move in moves.filter { it.square in winners && it.square !in wipeouts }.drop(1) + rivals) {
                val review = engine.reviewMove(position, CONFIRM_LIMITS, move.square) ?: return null
                if (review.best !in winners && review.best !in wipeouts) return null
                deeper[move.square] = review.playedScore
                if (review.best !in wipeouts) deeper[review.best] = minOf(deeper.getValue(review.best), review.bestScore)
            }
            moves = canonical(moves.map { it.copy(score = deeper.getValue(it.square)) })
            val clear = moves.all { (it.square in winners && it.score >= bands.clearWin) || (it.square !in winners && it.score <= bands.clearLoss) }
            return if (clear) Puzzle(position, moves, exact = false) else null
        }

        private fun record(puzzle: Puzzle, source: Source, pool: String?) {
            val grade = checkNotNull(puzzle.grade)
            val scores = puzzle.moves.map { it.score }
            val row = listOf(
                source.name,
                pool.orEmpty(),
                puzzle.empties,
                if (puzzle.exact) 1 else 0,
                puzzle.moves.size,
                scores[0],
                scores[0] - scores[1],
                puzzle.theme?.name.orEmpty(),
                grade.depth,
                grade.instincts.joinToString("+"),
                grade.traps.joinToString("+"),
                grade.rating,
            ).joinToString(",")
            synchronized(features) { features.appendText(row + "\n") }
        }
    }

    private enum class Style { ENGINE, RANDOM, FEW_DISCS, MIXED }

    /** The best play after the answer, the opponent's turn first, with a pass where they have no move. */
    private suspend fun line(engine: MoveEngine, puzzle: Puzzle): List<Int> {
        val after = puzzle.position.play(puzzle.best.square)
        if (after.isGameOver) return emptyList()
        val limits = if (puzzle.exact) SOLVE_LIMITS else CONFIRM_LIMITS
        return if (after.mustPass) {
            listOf(Squares.PASS) + (engine.search(after.pass(), limits)?.status?.line ?: emptyList())
        } else {
            engine.search(after, limits)?.status?.line ?: emptyList()
        }
    }

    /**
     * Writes the notes of the chosen puzzles afresh, for every one with an unusual theme, so a better
     * wording or a theme found since reaches them without another hunt. The others have none.
     */
    private fun rewriteNotes(pools: Pools) {
        val engine = checkNotNull(WasmEngine.startOrNull()) { "Notes need the engine built to WebAssembly" }
        try {
            runBlocking {
                for (list in pools.kept.values) {
                    for (index in list.indices) {
                        val puzzle = list[index].puzzle
                        val note = if (puzzle.theme?.unusual == true) PuzzleNotes.write(puzzle, line(engine, puzzle)) else null
                        list[index] = Candidate(puzzle.copy(note = note), list[index].source)
                    }
                }
            }
        } finally {
            engine.close()
        }
    }

    /**
     * Places every candidate found so far into pools as the levels now ask, with themes worked out
     * afresh so a theme added since is found. The daily puzzles already in [shipped] keep their days,
     * so a day's puzzle never changes from one version of the bank to the next, and the new ones
     * follow them. The unusual levels are filled first, from odd boards and rare tactics, the rarest
     * themes first, so they get the weirdest positions. Then the other levels are filled from what is
     * left, ordinary boards first and otherwise in the order found, so they hold typical positions.
     * Each time a second pass fills what an easy level kept for puzzles with several winning moves
     * but did not get.
     */
    private fun assemble(work: File, quotas: Map<String, Int>, shipped: File): Pools {
        val pools = Pools(quotas)
        if (shipped.exists()) {
            val bank = shipped.inputStream().use(PuzzleBank::read)
            for (day in bank.dailyDays) {
                val puzzle = checkNotNull(bank.daily(day)).let { it.copy(theme = PuzzleTheme.of(it.position, it.moves)) }
                pools.see(puzzle.position)
                pools.kept.getValue(DAILY_POOL) += Candidate(puzzle, Source.ENDGAME)
            }
            pools.shippedDailies = bank.dailyDays.size
        }
        val files = work.listFiles { file -> file.name.startsWith("fair-") && file.name.endsWith(".txt") }.orEmpty().sortedBy { it.name }
        val candidates = files.flatMap { file ->
            file.readLines().mapNotNull { line ->
                val source = Source.entries.firstOrNull { it.name == line.substringBefore('|') } ?: return@mapNotNull null
                PuzzleBank.decode(line)?.let { puzzle ->
                    val ruleBreaking = source == Source.UNUSUAL || !puzzle.exact || HumanScale.isUnusual(puzzle)
                    val theme = PuzzleTheme.of(puzzle.position, puzzle.moves, preferRuleBreakers = ruleBreaking)
                    Candidate(puzzle.copy(theme = theme), source)
                }
            }
        }
        val fresh = candidates.filter { candidate ->
            pools.isNew(candidate.puzzle.position).also { new -> if (new) pools.see(candidate.puzzle.position) }
        }
        val weirdFirst = compareBy<Candidate> { if (weird(it.puzzle)) 0 else 1 }
            .thenBy { RARITY.indexOf(it.puzzle.theme).let { rank -> if (rank < 0) RARITY.size else rank } }
        val left = fill(pools, fresh.sortedWith(weirdFirst)) { pool -> pool.startsWith(UNUSUAL_PREFIX) }
        fill(pools, left.sortedBy { if (HumanScale.oddBoard(it.puzzle.position)) 1 else 0 }) { pool -> !pool.startsWith(UNUSUAL_PREFIX) }
        return pools
    }

    /**
     * Places each of [candidates], in order, in one of its pools that [allowed] lets it go in, then
     * makes a relaxed pass for the ones that could have gone in one but did not. Returns the ones
     * still not placed.
     */
    private fun fill(pools: Pools, candidates: List<Candidate>, allowed: (String) -> Boolean): List<Candidate> {
        val left = mutableListOf<Candidate>()
        val missed = mutableListOf<Candidate>()
        for (candidate in candidates) {
            val open = places(candidate).filter(allowed)
            if (open.isEmpty()) left += candidate else if (pools.place(candidate, open) == null) missed += candidate
        }
        for (candidate in missed) {
            if (pools.place(candidate, places(candidate).filter(allowed), relaxed = true) == null) left += candidate
        }
        return left
    }

    /** An odd board, or a rare tactic such as a forced pass, which is weird on any board. */
    private fun weird(puzzle: Puzzle): Boolean = HumanScale.oddBoard(puzzle.position) || puzzle.theme?.special == true

    /**
     * The pools a candidate could go in: the level of the unusual kind that takes it, the level of
     * its own kind that takes it, and the daily puzzles. A level takes a puzzle of its tier, and the
     * unusual kind only a truly unusual one, the others only a typical one; a game played oddly gives
     * no typical puzzles at all. A daily puzzle is solved exactly, and no rule of thumb finds it.
     */
    private fun places(candidate: Candidate): List<String> {
        val puzzle = candidate.puzzle
        val unusual = HumanScale.isUnusual(puzzle)
        val kinds = buildList {
            if (unusual) add(UNUSUAL_LEVELS)
            if (candidate.source != Source.UNUSUAL) add(kindLevels(candidate.source))
        }
        val levels = kinds.mapNotNull { levels -> levels.firstOrNull { level -> level.accepts(puzzle) && fits(level, puzzle) } }
        val daily = puzzle.exact && puzzle.empties in DAILY_EMPTIES && PuzzleLevel.DAILY.accepts(puzzle) &&
            fits(PuzzleLevel.DAILY, puzzle) && (candidate.source == Source.ENDGAME || unusual)
        return levels.map { it.name } + listOfNotNull(DAILY_POOL.takeIf { daily })
    }

    private fun kindLevels(source: Source): List<PuzzleLevel> = when (source) {
        Source.ENDGAME -> ENDGAME_LEVELS
        Source.MIDGAME -> MIDGAME_LEVELS
        Source.OPENING -> OPENING_LEVELS
        Source.UNUSUAL -> UNUSUAL_LEVELS
    }

    /**
     * What the level asks of a puzzle's scores, as [PuzzleMaker.fitsLevel] does on the phone: no
     * more winning moves than it allows, more moves that fail, winners that stand out, and estimates
     * clear of the band where search noise could decide.
     */
    private fun fits(level: PuzzleLevel, puzzle: Puzzle): Boolean {
        val bands = if (puzzle.exact) level else bandsFor(puzzle.position)
        val clear = puzzle.winning.all { it.score >= bands.clearWin } && puzzle.moves.filter { it.score <= 0 }.all { it.score <= bands.clearLoss }
        return puzzle.winning.size <= level.maxWinning && clear && PuzzleMaker.fitsLevel(level, puzzle.position, puzzle.moves)
    }

    /**
     * Writes the bank: each level's puzzles in a fixed shuffled order, then a daily puzzle for each
     * day from [FIRST_DAILY], the days already shipped as they were and the new ones in an order that
     * keeps the same theme off two days running.
     */
    private fun writeBank(pools: Pools, out: File) {
        val random = Random(BANK_SEED)
        val lines = mutableListOf(
            "# Offline Othello puzzle bank, built by PuzzleBankBuilder on ${LocalDate.now()}.",
            "# key|black|white|side|moves|exact|theme|depth|instincts|traps|note",
        )
        for (level in PuzzleLevel.entries) {
            if (level == PuzzleLevel.DAILY) continue
            lines += pools.kept[level.name].orEmpty().shuffled(random).map { PuzzleBank.encode(level.name, it.puzzle) }
        }
        val chosen = pools.kept[DAILY_POOL].orEmpty().map { it.puzzle }
        val dailies = chosen.take(pools.shippedDailies) + spreadThemes(chosen.drop(pools.shippedDailies).shuffled(random))
        val first = FIRST_DAILY.toEpochDay()
        lines += dailies.mapIndexed { index, puzzle -> PuzzleBank.encode(PuzzleBank.dailyKey(first + index), puzzle) }
        out.parentFile?.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /** Reorders [puzzles] so that, where it can, no theme comes up on two days running. */
    private fun spreadThemes(puzzles: List<Puzzle>): List<Puzzle> {
        val rest = puzzles.toMutableList()
        val ordered = mutableListOf<Puzzle>()
        while (rest.isNotEmpty()) {
            val last = ordered.lastOrNull()?.theme
            val index = rest.indexOfFirst { it.theme == null || it.theme != last }.takeIf { it >= 0 } ?: 0
            ordered += rest.removeAt(index)
        }
        return ordered
    }

    private fun projectDir(): File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "tools/wasm-engine").exists() }

    private companion object {
        const val DEFAULT_WORKERS = 4
        const val DEFAULT_MINUTES = 60L
        const val REPORT_MINUTES = 3L
        const val NANOS_PER_MINUTE = 60_000_000_000.0
        const val DAILY_POOL = "DAILY"

        /** How the names of the unusual levels' pools begin. */
        const val UNUSUAL_PREFIX = "UNUSUAL"
        const val BANK_SEED = 2026

        /** The first day with a shipped daily puzzle. Days on from it follow one a day. */
        val FIRST_DAILY: LocalDate = LocalDate.of(2026, 1, 1)

        /** Every day from the start of 2026 to the end of 2032. */
        const val DAILIES = 2_557

        /** The most winning moves a puzzle in the bank may have: as many as an easy level allows. */
        const val MAX_WINNERS = EASY_WINNERS

        /** The share of an easy level kept, at first, for puzzles with a single winning move. */
        const val EASY_SINGLE_SHARE = 0.5

        val DEFAULT_QUOTAS = linkedMapOf(
            "EASY" to 150, "MEDIUM" to 150, "HARD" to 150,
            "MIDGAME_EASY" to 40, "MIDGAME" to 40, "MIDGAME_HARD" to 40,
            "OPENING_EASY" to 40, "OPENING" to 40, "OPENING_HARD" to 40,
            "UNUSUAL_EASY" to 80, "UNUSUAL" to 80, "UNUSUAL_HARD" to 80,
            DAILY_POOL to DAILIES,
        )

        val POOLS_OF = mapOf(
            Source.ENDGAME to listOf("EASY", "MEDIUM", "HARD", DAILY_POOL),
            Source.MIDGAME to listOf("MIDGAME_EASY", "MIDGAME", "MIDGAME_HARD"),
            Source.OPENING to listOf("OPENING_EASY", "OPENING", "OPENING_HARD"),
            Source.UNUSUAL to listOf("UNUSUAL_EASY", "UNUSUAL", "UNUSUAL_HARD"),
        )

        /** The kinds of game each worker keeps to while they are wanted. */
        val PREFERRED = listOf(
            listOf(Source.ENDGAME),
            listOf(Source.ENDGAME),
            listOf(Source.UNUSUAL, Source.ENDGAME),
            listOf(Source.MIDGAME, Source.OPENING),
        )

        val ENDGAME_LEVELS = listOf(PuzzleLevel.EASY, PuzzleLevel.MEDIUM, PuzzleLevel.HARD)
        val MIDGAME_LEVELS = listOf(PuzzleLevel.MIDGAME_EASY, PuzzleLevel.MIDGAME, PuzzleLevel.MIDGAME_HARD)
        val OPENING_LEVELS = listOf(PuzzleLevel.OPENING_EASY, PuzzleLevel.OPENING, PuzzleLevel.OPENING_HARD)
        val UNUSUAL_LEVELS = listOf(PuzzleLevel.UNUSUAL_EASY, PuzzleLevel.UNUSUAL, PuzzleLevel.UNUSUAL_HARD)

        /** Exact solving is quick up to here on the WebAssembly engine, a fifth of a second at 18 empty squares. */
        const val EXACT_EMPTIES = 18
        val ENDGAME_EMPTIES = 8..16
        val UNUSUAL_EMPTIES = 8..56
        val UNUSUAL_ENDGAME_EMPTIES = 8..18
        val UNUSUAL_THEMES = PuzzleTheme.entries.filter { it.unusual }

        /** Unusual themes from the rarest to the most common, as the hunts found them. */
        val RARITY = listOf(
            PuzzleTheme.WIPEOUT, PuzzleTheme.LOCKOUT, PuzzleTheme.FORCED_PASS, PuzzleTheme.DENIAL, PuzzleTheme.X_SQUARE, PuzzleTheme.C_SQUARE,
            PuzzleTheme.QUIET, PuzzleTheme.CORNER_GIFT, PuzzleTheme.SAFE_CORNER, PuzzleTheme.CORNER_REFUSED,
        )
        val DAILY_EMPTIES = 10..16
        const val MIN_MOVES = 3
        const val MIN_FAILING = 2
        const val WIPEOUT_DISCS = 12
        const val WIPEOUT_MOVES = 4

        /** How often an early position with no wipeout or forced pass on offer is still checked for an unusual answer. */
        const val EARLY_RULE_BREAKER_PERCENT = 20

        /** The rare ideas an early position is always checked for. */
        val EARLY_THEMES = listOf(PuzzleTheme.FORCED_PASS, PuzzleTheme.SAFE_CORNER, PuzzleTheme.DENIAL)
        const val ESTIMATE_LOOK_PERCENT = 30
        const val OPENING_RANDOM_PLIES = 6
        const val RANDOM_GAME_PERCENT = 15
        const val ENGINE_RANDOM_PERCENT = 8
        const val FEW_DISCS_RANDOM_PERCENT = 30
        const val SLIP_PERCENT = 30
        val SLIP_LOSS = 6..16
        const val CONFIRMED_RIVALS = 3
        val PLAYOUT_LEVELS = listOf(1, 2, 3, 4)
        const val SLIP_LEVEL = 4
        const val SHALLOW_LEVEL = 2
        val ODD_STYLES = listOf(Style.RANDOM, Style.FEW_DISCS, Style.MIXED)
        const val ODD_GAME_PERCENT = 75

        // Every search has a node budget, about ten seconds at most, so no one position holds a worker up.
        val SOLVE_LIMITS = SearchLimits(level = 60, threads = 1, hashBits = 20, timeMs = 600_000L, nodes = 300_000_000L)
        val GLANCE_LIMITS = SearchLimits(level = 8, threads = 1, hashBits = 20, timeMs = 600_000L, nodes = 20_000_000L)
        val SCORE_LIMITS = SearchLimits(level = 10, threads = 1, hashBits = 20, timeMs = 600_000L, nodes = 100_000_000L)
        val CONFIRM_LIMITS = SearchLimits(level = 16, threads = 1, hashBits = 20, timeMs = 600_000L, nodes = 100_000_000L)

        /** Games are played with a small table of a size no other search uses, so each probe still starts afresh. */
        fun playLimits(level: Int) = SearchLimits(level = level, threads = 1, hashBits = 14, timeMs = 600_000L, nodes = 20_000_000L)

        const val FEATURE_HEADER = "source,pool,empties,exact,moves,best,gap,theme,depth,instincts,traps,rating"

        fun empties(position: Position): Int = Squares.COUNT - position.blackCount - position.whiteCount

        /** The bands an estimate has to clear at this stage of the game. */
        fun bandsFor(position: Position): PuzzleLevel =
            if (empties(position) >= PuzzleLevel.OPENING.empties.first) PuzzleLevel.OPENING else PuzzleLevel.MIDGAME

        /** Best first, and squares in order among equal scores, so a puzzle comes out the same however it was searched. */
        fun canonical(moves: List<RankedMove>): List<RankedMove> =
            moves.sortedWith(compareByDescending<RankedMove> { it.score }.thenBy { it.square })
    }
}
