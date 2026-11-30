package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.ExactSolver
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.MoveEngine
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.PuzzleMaker
import app.offlineothello.engine.PuzzleTheme
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.WasmEngine
import app.offlineothello.game.Disc
import app.offlineothello.game.GameMode
import app.offlineothello.game.GameReview
import app.offlineothello.game.Difficulties
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Every feature driven through the real view model against the real engine source, built to
 * WebAssembly (see tools/wasm-engine). Wherever a position is small enough, the engine's answers are
 * checked against [ExactSolver], which shares no code with it. Skipped if the engine is not built.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealEngineTest {

    companion object {
        private var shared: WasmEngine? = null

        @JvmStatic
        @BeforeClass
        fun startEngine() {
            shared = WasmEngine.startOrNull()
        }

        @JvmStatic
        @AfterClass
        fun stopEngine() {
            shared?.close()
        }

        /** Positions this small are solved by [ExactSolver] in well under a second. */
        const val CHECKABLE_EMPTIES = 12
        const val TIMEOUT_MS = 180_000L
        const val PUZZLE_BUDGET_MS = 150_000L
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: WasmEngine
    private lateinit var viewModel: AppViewModel
    private var day = 20_500L

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review
    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    @Before
    fun setUp() {
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run these", shared != null)
        engine = shared!!
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("real-engine-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    /** A game left thinking on the player's turn would otherwise keep using the shared engine in the next test. */
    @After
    fun tearDown() {
        if (::viewModel.isInitialized) viewModel.onAppBackground()
    }

    private fun createViewModel(settings: Settings, moveEngine: MoveEngine = engine) {
        SettingsStore(prefs).save(settings)
        viewModel = AppViewModel(
            engine = moveEngine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(11),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            today = { day },
            // The engine runs several times slower here than on the phone the puzzles' time limit is set for.
            puzzleBudgetMs = PUZZLE_BUDGET_MS,
        )
    }

    /** Runs the main thread until [condition] holds, while the engine works on its own thread. */
    private fun settle(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        val looper = shadowOf(Looper.getMainLooper())
        while (true) {
            looper.idleFor(Duration.ofMillis(20))
            if (condition()) return
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            Thread.sleep(2)
        }
    }

    private fun settleGame() = settle("the human's turn or the end") {
        val s = session
        s.phase == Phase.GAME_OVER || s.blunder != null || (s.phase == Phase.HUMAN_TURN && !s.scoringMoves)
    }

    @Test
    fun learningModeLetsAMoveKeepAnEasyForcedWinButFlagsOneThatThrowsItAway() {
        // From a real game: with perfect play A1 still wins 54-10 and C8 57-7, but B7 loses.
        val rows = listOf(".XXXXX..", "OOOOOOOX", "XOOXOOOX", "XOOXOOOX", "OOOOOOOX", ".OOXXO.X", "..OOOO..", ".....O..")
        var black = 0L
        var white = 0L
        rows.forEachIndexed { rank, row ->
            row.forEachIndexed { file, square ->
                if (square == 'X') black = black or Squares.bit(Squares.of(file, rank))
                if (square == 'O') white = white or Squares.bit(Squares.of(file, rank))
            }
        }
        val beforeA1 = Position(black, white, Disc.BLACK)
        // Judged on discs alone, as learning mode's own check sees it, A1 would be a mistake.
        val a1 = runBlocking { engine.reviewMove(beforeA1, Difficulties.hintLimits(), Squares.of(0, 0)) }
        assertTrue("A1 loses ${a1?.discsLost}", a1 != null && a1.discsLost >= MoveQuality.MISTAKE_DISCS)
        assertTrue("the check solves it to the end", engine.searchStatus()?.isExactSolve == true)
        for ((square, flagged) in listOf(Squares.of(0, 0) to false, Squares.of(1, 6) to true)) {
            createViewModel(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, learningMode = true))
            viewModel.startFromPosition(beforeA1, Disc.BLACK)
            viewModel.onCellTapped(square)
            settleGame()
            assertEquals(Squares.name(square), flagged, session.blunder != null)
            viewModel.exitToMenu()
        }
    }

    /** A legal position reached by random play, with [side] to move and at least two choices. */
    private fun randomPosition(seed: Int, targetEmpties: Int, side: Disc): Position {
        val random = Random(seed)
        while (true) {
            var position = Position.START
            while (empties(position) > targetEmpties && !position.isGameOver) {
                position = if (position.mustPass) position.pass() else position.play(position.legalSquares().random(random))
            }
            if (position.sideToMove == side && position.legalSquares().size >= 2) return position
        }
    }

    private fun assertExactScores(position: Position, scores: Map<Int, Int>, label: String) {
        assertEquals("$label: scores for ${position.legalSquares().map(Squares::name)}", ExactSolver.moveScores(position), scores)
    }

    @Test
    fun aWholeGameWithEveryTrainingToolOnThenItsReview() {
        createViewModel(
            Settings(playAs = PlayAs.BLACK, 
                tutorialSeen = true,
                animationSpeed = AnimationSpeed.INSTANT,
                difficultyStop = 8,
                learningMode = true,
                showMoveScores = true,
                showEvalBar = true,
                showDiagnostics = true,
            ),
        )
        val random = Random(5)
        viewModel.startNewGame()
        var humanTurns = 0
        var completeScoring = 0
        var exactChecks = 0
        var blunders = 0
        var reports = 0
        while (true) {
            settleGame()
            val s = session
            if (s.phase == Phase.GAME_OVER) break
            val blunder = s.blunder
            if (blunder != null) {
                blunders++
                val before = s.game.history.last { it.mover == s.human && !it.isPass }.before
                assertTrue(before.isLegal(blunder.played) && before.isLegal(blunder.better))
                assertTrue(blunder.discsLost >= MoveQuality.MISTAKE_DISCS)
                if (empties(before) <= CHECKABLE_EMPTIES) {
                    val exact = ExactSolver.moveScores(before)
                    assertEquals(exact.values.max() - exact.getValue(blunder.played), blunder.discsLost)
                    exactChecks++
                }
                viewModel.keepBlunderedMove()
                continue
            }

            humanTurns++
            val position = s.game.position
            val scores = s.moveScores
            assertNotNull("move scores on turn $humanTurns", scores)
            scores!!
            assertTrue(scores.isNotEmpty() && scores.all { position.isLegal(it.square) })
            assertEquals(scores.size, scores.map { it.square }.toSet().size)
            assertEquals(scores.sortedByDescending { it.score }.map { it.score }, scores.map { it.score })
            if (scores.size == position.legalSquares().size) completeScoring++
            val best = scores.first().score
            assertEquals(if (position.sideToMove == Disc.BLACK) best else -best, s.evaluation)
            if (empties(position) <= CHECKABLE_EMPTIES) {
                assertTrue("level 9 solves exactly at ${empties(position)} empties", s.scoresExact)
                assertExactScores(position, scores.associate { it.square to it.score }, "move scores")
                exactChecks++
            }

            val engineMove = s.game.history.lastOrNull { it.mover != s.human && !it.isPass }
            val report = s.engineReport
            if (engineMove != null && report != null) {
                reports++
                assertEquals(engineMove.square, report.played)
                val status = report.status
                if (report.source in setOf(MoveSource.RANDOM, MoveSource.SLIP, MoveSource.ONLY_MOVE)) {
                    assertEquals(null, status)
                } else {
                    assertNotNull(status)
                    status!!
                    assertEquals(empties(engineMove.before), status.empties)
                    assertEquals(1, status.threads)
                    if (status.depth >= 0) {
                        assertTrue(status.move == null || engineMove.before.isLegal(status.move!!))
                        if (report.source == MoveSource.SEARCH) assertEquals(engineMove.square, status.move)
                    }
                    if (status.isExactSolve && empties(engineMove.before) <= CHECKABLE_EMPTIES) {
                        assertEquals(ExactSolver.score(engineMove.before), status.score)
                        exactChecks++
                    }
                }
            }
            viewModel.onCellTapped(position.legalSquares().random(random))
        }

        val result = session.result!!
        assertEquals(session.game.position.blackCount, result.black)
        assertEquals(1, viewModel.archive.value.size)
        assertTrue("checked $humanTurns turns", humanTurns >= 15)
        assertTrue("complete scoring on $completeScoring of $humanTurns turns", completeScoring * 10 >= humanTurns * 8)
        assertTrue("engine reports on $reports turns", reports >= humanTurns - 1)
        assertTrue("exact checks: $exactChecks", exactChecks >= 3)
        println("Game: $humanTurns turns, $completeScoring fully scored, $blunders mistakes flagged, $exactChecks exact checks")

        checkReview()
    }

    private fun checkReview() {
        viewModel.reviewFinishedGame()
        settle("the review to finish") { !review.analysing }
        assertFalse(review.failed)
        assertEquals(review.realPlies.toSet(), review.assessments.keys)
        var exact = 0
        for ((index, assessment) in review.assessments) {
            val ply = review.game.history[index]
            assertTrue(ply.before.isLegal(assessment.best))
            if (empties(ply.before) <= CHECKABLE_EMPTIES) {
                val scores = ExactSolver.moveScores(ply.before)
                assertEquals("best score at ply $index", scores.values.max(), assessment.bestScore)
                assertEquals("played score at ply $index", scores.getValue(ply.square), assessment.playedScore)
                exact++
            }
        }
        val you = review.summaryFor(review.human)
        assertTrue(you.accuracy in 0..100)
        println("Review: ${review.assessments.size} moves, $exact checked exactly, your accuracy ${you.accuracy}%")

        viewModel.reviewSeek(review.plyCount / 2)
        val cursor = review.cursor
        val explored = review.position
        viewModel.exploreFromReview()
        settle("analysis scores") { session.phase == Phase.HUMAN_TURN && !session.scoringMoves }
        assertEquals(GameMode.ANALYSIS, session.mode)
        assertEquals(explored, session.game.position)
        assertTrue(session.moveScores!!.all { explored.isLegal(it.square) })
        viewModel.exitToMenu()
        assertEquals(cursor, review.cursor)
    }

    @Test
    fun aStrongerEngineVariesItsOpeningsAndSaysWhenItDoes() {
        createViewModel(
            Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 28, showDiagnostics = true),
        )
        val random = Random(8)
        val sources = mutableListOf<MoveSource>()
        viewModel.startNewGame()
        while (true) {
            settleGame()
            val s = session
            if (s.phase == Phase.GAME_OVER) break
            val engineMove = s.game.history.lastOrNull { it.mover != s.human && !it.isPass }
            val report = s.engineReport
            // A forced move is played without a search, so there is nothing to show for it.
            if (engineMove != null && report != null && report.source != MoveSource.ONLY_MOVE) {
                val status = report.status!!
                sources += report.source!!
                assertTrue(engineMove.before.isLegal(engineMove.square))
                if (status.depth >= 0) assertTrue(engineMove.before.isLegal(status.move!!))
                val best = diagnosticRows(report).toMap()["Best"]!!
                if (report.source == MoveSource.NEAR_BEST && status.move != engineMove.square) {
                    assertTrue(best, best.endsWith("played ${Squares.name(engineMove.square).uppercase()} for variety"))
                }
                if (report.source == MoveSource.SEARCH) assertEquals(engineMove.square, status.move)
            }
            viewModel.onCellTapped(s.game.position.legalSquares().random(random))
        }
        assertTrue("near-best picks: $sources", MoveSource.NEAR_BEST in sources)
        assertTrue("searched moves: $sources", MoveSource.SEARCH in sources)
        assertFalse(MoveSource.RANDOM in sources || MoveSource.FALLBACK in sources)
        println("Game: stronger engine moved ${sources.size} times, ${sources.count { it == MoveSource.NEAR_BEST }} near-best picks")
    }

    /** Passes everything to the real engine, keeping what each deeper check said and how deep each scoring went. */
    private class Recording(private val inner: MoveEngine) : MoveEngine by inner {
        val reviews = mutableListOf<Triple<Position, SearchLimits, MoveReview?>>()
        val scoreLevels = mutableListOf<Pair<Position, Int>>()

        override suspend fun scoreMoves(position: Position, limits: SearchLimits): List<RankedMove>? =
            inner.scoreMoves(position, limits).also { scoreLevels += position to limits.level }

        override suspend fun reviewMove(position: Position, limits: SearchLimits, square: Int): MoveReview? =
            inner.reviewMove(position, limits, square).also { reviews += Triple(position, limits, it) }
    }

    /** Each theme checked again here from its definition, against the exact scores. */
    private fun hasTheme(theme: PuzzleTheme, position: Position, square: Int, score: Int): Boolean {
        val after = position.play(square)
        val corners = listOf(0, 7, 56, 63)
        val beside = mapOf(9 to 0, 1 to 0, 8 to 0, 14 to 7, 6 to 7, 15 to 7, 49 to 56, 48 to 56, 57 to 56, 54 to 63, 55 to 63, 62 to 63)
        val opponentCouldMove = Position(position.black, position.white, position.sideToMove.opposite).legalSquares()
        return when (theme) {
            PuzzleTheme.WIPEOUT -> score == 64
            PuzzleTheme.FORCED_PASS -> after.legalSquares().isEmpty() && after.pass().legalSquares().isNotEmpty()
            PuzzleTheme.DENIAL -> {
                // A corner open to the opponent now, or after every other move, that this move closes.
                val left = after.legalSquares()
                val elsewhere = (position.legalSquares() - square).map { position.play(it).legalSquares().toSet() }.reduceOrNull { a, b -> a intersect b }.orEmpty()
                left.isNotEmpty() && corners.any { corner ->
                    corner != square && corner != beside[square] && corner !in left && (corner in opponentCouldMove || corner in elsewhere)
                }
            }
            PuzzleTheme.LOCKOUT -> after.legalSquares().isEmpty() && after.pass().legalSquares().any { again ->
                val next = after.pass().play(again)
                next.legalSquares().isEmpty() && next.pass().legalSquares().isNotEmpty()
            }
            PuzzleTheme.SAFE_CORNER -> {
                val corner = beside[square] ?: return false
                position.discAt(corner) == null && !after.isLegal(corner) && after.legalSquares().all { reply ->
                    val back = after.play(reply)
                    when {
                        back.legalSquares().isNotEmpty() -> back.legalSquares().any { !back.play(it).isLegal(corner) }
                        else -> !back.pass().isLegal(corner)
                    }
                }
            }
            PuzzleTheme.CORNER_GIFT -> corners.any { after.isLegal(it) && it !in opponentCouldMove }
            PuzzleTheme.CORNER_REFUSED -> square !in corners && corners.any { position.isLegal(it) }
            PuzzleTheme.WEDGE -> {
                val file = Squares.file(square)
                val rank = Squares.rank(square)
                val sides = when {
                    (rank == 0 || rank == 7) && file in 1..6 -> listOf(square - 1, square + 1)
                    (file == 0 || file == 7) && rank in 1..6 -> listOf(square - 8, square + 8)
                    else -> return false
                }
                val them = position.sideToMove.opposite
                sides.all { position.discAt(it) == them && after.discAt(it) == them }
            }
            PuzzleTheme.PARITY -> (-1..1).all { df ->
                (-1..1).all { dr ->
                    val f = Squares.file(square) + df
                    val r = Squares.rank(square) + dr
                    (df == 0 && dr == 0) || f !in 0..7 || r !in 0..7 || position.discAt(Squares.of(f, r)) != null
                }
            }
            PuzzleTheme.SQUEEZE -> after.legalSquares().size == 1
            PuzzleTheme.X_SQUARE -> square in listOf(9, 14, 49, 54) && position.discAt(beside.getValue(square)) == null
            PuzzleTheme.C_SQUARE -> square in listOf(1, 8, 6, 15, 48, 57, 55, 62) && position.discAt(beside.getValue(square)) == null
            PuzzleTheme.QUIET -> position.flips(square).countOneBits() == 1 &&
                position.legalSquares().all { it == square || position.flips(it).countOneBits() > 1 }
        }
    }

    @Test
    fun endgamePuzzlesCanBeWonAndAcceptExactlyTheWinningMoves() {
        createViewModel(Settings(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, playAs = PlayAs.BLACK))
        viewModel.openPuzzles()
        settle("the first puzzle") { !puzzles.loading }
        val levels = listOf(PuzzleLevel.EASY, PuzzleLevel.MEDIUM, PuzzleLevel.HARD, PuzzleLevel.DAILY, PuzzleLevel.UNUSUAL, PuzzleLevel.UNUSUAL_HARD)
        for (level in levels) {
            val started = System.nanoTime()
            viewModel.setPuzzleLevel(level)
            settle("a ${level.name} puzzle") { !puzzles.loading }
            val tookMs = (System.nanoTime() - started) / 1_000_000
            val puzzle = puzzles.puzzle
            assertNotNull("${level.label} puzzle", puzzle)
            puzzle!!
            val position = puzzle.position
            assertTrue(puzzle.exact)
            assertTrue(empties(position) in level.empties)
            val exact = ExactSolver.moveScores(position)
            assertExactScores(position, puzzle.moves.associate { it.square to it.score }, level.label)
            val winning = exact.filterValues { it > 0 }.keys
            val failing = exact.keys - winning
            assertTrue("${level.label} can be won", winning.isNotEmpty())
            assertTrue("${level.label}: ${winning.size} winning moves", winning.size <= level.maxWinning)
            assertTrue("${level.label}: ${failing.size} failing moves", failing.size >= level.minFailing)
            if (level.kind == PuzzleKind.UNUSUAL) assertNotNull("an unusual puzzle has a theme", puzzle.theme)
            assertTrue(PuzzleMaker.isFair(level, position, puzzle.moves))
            puzzle.theme?.let { theme ->
                for (square in winning) assertTrue("$theme at ${Squares.name(square)}", hasTheme(theme, position, square, exact.getValue(square)))
            }

            // Every winning move solves it, whatever its margin, and every other move does not.
            for (square in position.legalSquares()) {
                viewModel.retryPuzzle()
                viewModel.onPuzzleTapped(square)
                assertEquals("${level.label} ${Squares.name(square)} scores ${exact[square]}", square in winning, puzzles.solved)
            }
            println(
                "${level.name}: built in $tookMs ms, ${empties(position)} empties, ${position.legalSquares().size} moves, " +
                    "winning ${winning.map(Squares::name)}, theme ${puzzle.theme}, rating ${puzzle.rating}, " +
                    "fits the level ${PuzzleMaker.fitsLevel(level, position, puzzle.moves)}, grade ${puzzle.grade}, " +
                    "as hard as the level asks ${level.accepts(puzzle)}",
            )
        }

        // The last puzzle played on against perfect play, from its start with the player to move:
        // the engine's reply to the winning move is one of its best.
        viewModel.retryPuzzle()
        val unusual = puzzles.puzzle!!
        viewModel.onPuzzleTapped(unusual.winning.first().square)
        val solved = puzzles
        viewModel.playOutPuzzle()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertTrue(session.game.history.isEmpty())
        viewModel.onCellTapped(unusual.winning.first().square)
        settle("the engine's reply") { session.phase == Phase.HUMAN_TURN || session.phase == Phase.GAME_OVER }
        val reply = session.game.history.getOrNull(1)
        if (reply != null && !reply.isPass) {
            val replies = ExactSolver.moveScores(reply.before)
            assertEquals("the engine plays perfectly", replies.values.max(), replies.getValue(reply.square))
        }
        viewModel.exitToMenu()
        assertEquals(solved, puzzles)

        // The daily puzzle is kept, so going back to it, or opening the puzzles again, needs no search.
        val ranks = engine.requestCounts["rank"]
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
        val daily = puzzles.puzzle
        assertNotNull(daily)
        viewModel.exitPuzzles()
        viewModel.openPuzzles()
        settle("the daily puzzle") { !puzzles.loading }
        assertEquals(PuzzleLevel.DAILY, puzzles.level)
        assertEquals(daily, puzzles.puzzle)
        assertEquals(ranks, engine.requestCounts["rank"])
    }

    @Test
    fun openingAndMidgamePuzzlesHaveClearWinsThatADeeperSearchConfirms() {
        val recording = Recording(engine)
        createViewModel(Settings(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, playAs = PlayAs.BLACK), recording)
        viewModel.openPuzzles()
        settle("the first puzzle") { !puzzles.loading }
        for (kind in listOf(PuzzleKind.MIDGAME, PuzzleKind.OPENING)) {
            val level = PuzzleLevel.of(kind)
            val started = System.nanoTime()
            viewModel.setPuzzleKind(kind)
            settle("a ${kind.label} puzzle") { !puzzles.loading }
            val tookMs = (System.nanoTime() - started) / 1_000_000
            val puzzle = puzzles.puzzle
            assertNotNull("${kind.label} puzzle", puzzle)
            puzzle!!
            val position = puzzle.position
            assertFalse(puzzle.exact)
            assertTrue(empties(position) in level.empties)
            assertEquals(position.legalSquares().toSet(), puzzle.moves.map { it.square }.toSet())
            assertTrue(puzzle.winning.size in 1..level.maxWinning)
            assertTrue(puzzle.winning.all { it.score >= level.clearWin })
            assertTrue(puzzle.moves.filter { it.score <= 0 }.all { it.score <= level.clearLoss })

            // The deeper search of the runner-up, the last one, agreed, and its scores are the ones shown.
            val (_, limits, check) = recording.reviews.last { it.first == position }
            check!!
            val scoredAt = recording.scoreLevels.filter { it.first == position }.maxOf { it.second }
            assertTrue("re-searched at ${limits.level}, scored at $scoredAt", limits.level > scoredAt)
            assertTrue(puzzle.winning.any { it.square == check.best })
            assertTrue(check.bestScore >= level.clearWin && check.playedScore <= level.clearLoss)
            assertTrue(puzzle.moves.any { it.score == check.playedScore && it.score <= level.clearLoss })

            // Any move that keeps the clear lead solves it.
            for (move in puzzle.winning) {
                viewModel.retryPuzzle()
                viewModel.onPuzzleTapped(move.square)
                assertTrue(puzzles.solved)
            }
            println(
                "${kind.label}: built in $tookMs ms, ${empties(position)} empties, best ${Squares.name(puzzle.best.square)} " +
                    "${puzzle.best.score}, runner-up ${puzzle.moves[1].score}, rating ${puzzle.rating}",
            )
        }
    }

    @Test
    fun theAnalysisBoardScoresAnEndgameExactlyAndItsLinePlaysOut() {
        createViewModel(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        val position = randomPosition(seed = 3, targetEmpties = 11, side = Disc.WHITE)
        viewModel.editorSetBrush(Brush.EMPTY); for (square in listOf(27, 28, 35, 36)) viewModel.editorPaint(square)
        for (square in 0 until Squares.COUNT) {
            val disc = position.discAt(square) ?: continue
            viewModel.editorSetBrush(if (disc == Disc.BLACK) Brush.BLACK else Brush.WHITE)
            viewModel.editorPaint(square)
        }
        viewModel.editorSetSide(Disc.WHITE)
        viewModel.editorStart()
        settle("analysis scores") { session.phase == Phase.HUMAN_TURN && !session.scoringMoves }
        assertEquals(position, session.game.position)
        assertTrue(session.scoresExact)
        val scores = session.moveScores!!
        assertExactScores(position, scores.associate { it.square to it.score }, "analysis")
        assertEquals(-scores.first().score, session.evaluation)

        var walk = position
        for (move in session.bestLine) {
            if (move == Squares.PASS) {
                assertTrue(walk.mustPass)
                walk = walk.pass()
            } else {
                assertTrue("line move ${Squares.name(move)}", walk.isLegal(move))
                walk = walk.play(move)
            }
        }
        assertTrue("the line should run to the end of the game", walk.isGameOver)

        viewModel.onCellTapped(scores.first().square)
        settle("Black's scores") { session.phase != Phase.HUMAN_TURN || !session.scoringMoves }
        viewModel.undo()
        settle("scores again") { !session.scoringMoves }
        assertEquals(position, session.game.position)
        viewModel.redo()
        settle("scores after redo") { session.phase == Phase.GAME_OVER || !session.scoringMoves }
        assertEquals(position.play(scores.first().square), session.game.history.first().after)
    }

    @Test
    fun diagnosticsReportAnExactSolveWhenTheEngineHasSolvedTheGame() {
        createViewModel(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 30, showDiagnostics = true))
        val position = randomPosition(seed = 9, targetEmpties = 12, side = Disc.BLACK)
        viewModel.startFromPosition(position, Disc.WHITE)
        settle("the engine's move") { session.game.history.isNotEmpty() }
        settleGame()
        val report = session.engineReport!!
        val status = report.status!!
        val played = session.game.history.first { !it.isPass }.square
        assertEquals(MoveSource.SEARCH, report.source)
        assertTrue(status.isExactSolve)
        assertEquals(empties(position), status.depth)
        val exact = ExactSolver.moveScores(position)
        assertEquals(exact.values.max(), status.score)
        assertEquals("the engine should play a perfect move", exact.values.max(), exact.getValue(played))
        assertEquals(played, status.line.first())
        val rows = diagnosticRows(report).toMap()
        assertEquals("Exact endgame solve (perfect play)", rows["Method"])
        assertEquals("All ${empties(position)} remaining moves", rows["Depth"])
    }

    @Test
    fun hintsInATwoPlayerGameAreLegalAndPerfectInTheEndgame() {
        createViewModel(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        viewModel.startTwoPlayerGame()
        viewModel.requestHint()
        settle("an opening hint") { !session.hintLoading }
        assertTrue(Position.START.isLegal(session.hint!!))

        val position = randomPosition(seed = 21, targetEmpties = 10, side = Disc.BLACK)
        viewModel.startFromPosition(position, Disc.BLACK)
        viewModel.requestHint()
        settle("an endgame hint") { !session.hintLoading }
        val exact = ExactSolver.moveScores(position)
        assertEquals(exact.values.max(), exact.getValue(session.hint!!))
    }
}
