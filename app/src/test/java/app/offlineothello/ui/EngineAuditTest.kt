package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.AssetOpeningBook
import app.offlineothello.engine.ExactSolver
import app.offlineothello.engine.MoveCache
import app.offlineothello.engine.MoveEngine
import app.offlineothello.engine.MovePicker
import app.offlineothello.engine.MovePlan
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.engine.WasmEngine
import app.offlineothello.engine.withSymmetricMovesEqual
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.GameReview
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import java.io.File
import java.time.Duration
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
 * An audit of the engine, hints, move scores, game review, learning mode and the levels. Most checks
 * run the real engine source built to WebAssembly (see tools/wasm-engine) and compare it with
 * [ExactSolver], which shares no code with it; fake engines make the timing cases clear. The
 * real-engine checks are skipped if the engine is not built.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EngineAuditTest {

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

        /** The first superhuman stop: level 11 solves every position below 22 empties, and its variety stops at 40 empties. */
        const val PERFECT_STOP = 28
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review

    private val searchOnly = MovePlan(random = false, nextLevel = false, variety = false, book = false)

    // Forty empty squares, Black to move with eight moves along the sixth rank.
    private val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("engine-audit-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    /** A game left thinking on the player's turn would otherwise keep using the shared engine in the next test. */
    @After
    fun tearDown() {
        if (::viewModel.isInitialized) viewModel.onAppBackground()
    }

    private fun wasm(): WasmEngine {
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", shared != null)
        return shared!!
    }

    private fun settings(
        stop: Int = Difficulties.DEFAULT_STOP,
        scores: Boolean = false,
        learning: Boolean = false,
        diagnostics: Boolean = false,
        hardcore: Boolean = false,
    ) = Settings(
        playAs = PlayAs.BLACK,
        tutorialSeen = true,
        animationSpeed = AnimationSpeed.INSTANT,
        difficultyStop = stop,
        showMoveScores = scores,
        showEvalBar = scores,
        learningMode = learning,
        showDiagnostics = diagnostics,
        hardcore = hardcore,
    )

    private fun createViewModel(engine: MoveEngine, settings: Settings) {
        SettingsStore(prefs).save(settings)
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(11),
            // Thinking on the player's turn is covered by its own tests, and here would only keep the shared engine busy.
            thinkAhead = false,
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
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

    /** The player's turn with the scores and any hint in, the end of the game, or a learning-mode warning with its scores in. */
    private fun settleTurn() = settle("the player's turn") {
        val s = session
        s.phase == Phase.GAME_OVER || s.blunder?.scored == true ||
            (s.phase == Phase.HUMAN_TURN && !s.scoringMoves && !s.hintLoading && !s.reviewing)
    }

    /** A legal position reached by random play, with [side] to move and at least [choices] moves. */
    private fun randomPosition(seed: Int, targetEmpties: Int, side: Disc, choices: Int = 2): Position {
        val random = Random(seed)
        while (true) {
            var position = Position.START
            while (empties(position) > targetEmpties && !position.isGameOver) {
                position = if (position.mustPass) position.pass() else position.play(position.legalSquares().random(random))
            }
            if (position.sideToMove == side && position.legalSquares().size >= choices) return position
        }
    }

    private fun assertPerfect(position: Position, move: Int, label: String = "") {
        val exact = ExactSolver.moveScores(position)
        assertEquals("$label ${Squares.name(move)} should be a best move in $position", exact.values.max(), exact.getValue(move))
    }

    private fun exactLoss(position: Position, move: Int): Int {
        val exact = ExactSolver.moveScores(position)
        return exact.values.max() - exact.getValue(move)
    }

    /** Whether every move of [line] can be played in turn from [position], passes included. */
    private fun playsOut(position: Position, line: List<Int>): Boolean {
        var walk = position
        for (move in line) {
            walk = when {
                move == Squares.PASS && walk.mustPass -> walk.pass()
                walk.isLegal(move) -> walk.play(move)
                else -> return false
            }
        }
        return true
    }

    // ---------------------------------------------------------------- hints

    @Test
    fun hintsArePerfectInSolvableEndgamesAndFollowTheShownScoresInTheMidgame() {
        createViewModel(wasm(), settings())
        for (seed in 1..6) {
            val side = if (seed % 2 == 0) Disc.BLACK else Disc.WHITE
            val position = randomPosition(seed * 7, targetEmpties = 9 + seed % 4, side)
            viewModel.startFromPosition(position, side)
            settleTurn()
            viewModel.requestHint()
            settle("an endgame hint") { !session.hintLoading }
            assertPerfect(position, session.hint!!, "hint")
        }

        viewModel.updateSettings { it.copy(showMoveScores = true) }
        for (seed in 1..3) {
            val side = if (seed % 2 == 0) Disc.BLACK else Disc.WHITE
            val position = randomPosition(seed, targetEmpties = 30 + 4 * seed, side)
            viewModel.startFromPosition(position, side)
            settleTurn()
            val best = session.moveScores!!.first().square
            viewModel.requestHint()
            assertEquals("the hint is the best of the scores shown", best, session.hint)
            assertTrue(position.isLegal(best))
        }
    }

    @Test
    fun hintsWorkInPlayTestsAndTwoPlayerGamesButNotInHardcore() {
        val engine = wasm()
        createViewModel(engine, settings())
        viewModel.startTwoPlayerGame()
        viewModel.requestHint()
        settle("a two-player hint") { !session.hintLoading }
        assertTrue(Position.START.isLegal(session.hint!!))

        // A play test moving both sides shows the scores, and the hint is their best.
        val position = randomPosition(seed = 31, targetEmpties = 10, side = Disc.WHITE)
        viewModel.startPlayTest(position)
        settleTurn()
        viewModel.requestHint()
        assertPerfect(position, session.hint!!, "play test hint")

        // With the computer on, it moves first, and the player still gets a perfect hint for the reply.
        viewModel.setComputerPlays(true)
        settleTurn()
        assertEquals(Disc.WHITE, session.game.history.first().mover)
        if (session.phase == Phase.HUMAN_TURN) {
            val reply = session.game.position
            viewModel.requestHint()
            settle("a hint against the computer") { !session.hintLoading }
            assertPerfect(reply, session.hint!!, "play test hint against the computer")
        }

        createViewModel(engine, settings(hardcore = true))
        viewModel.startNewGame()
        val before = engine.requestCounts.toMap()
        viewModel.requestHint()
        assertNull(session.hint)
        assertFalse(session.hintLoading)
        assertEquals("no search for a hardcore hint", before, engine.requestCounts.toMap())
    }

    // ---------------------------------------------------------------- move scores and evaluation bar

    @Test
    fun moveScoresAreExactOnlyWhenSolvedAndTheBarAndLineAgreeWithThem() {
        createViewModel(wasm(), settings(scores = true))
        val cases = listOf(9 to Disc.BLACK, 11 to Disc.WHITE, 12 to Disc.BLACK, 23 to Disc.WHITE, 32 to Disc.BLACK, 44 to Disc.WHITE)
        for ((index, case) in cases.withIndex()) {
            val (targetEmpties, side) = case
            val position = randomPosition(100 + index, targetEmpties, side)
            viewModel.startFromPosition(position, side)
            settleTurn()
            val s = session
            val scores = s.moveScores!!
            val label = "${empties(position)} empties, ${side.label} to move"
            assertTrue(label, scores.isNotEmpty() && scores.all { position.isLegal(it.square) })
            assertEquals(label, scores.size, scores.map { it.square }.toSet().size)
            assertEquals("$label: best first", scores.map { it.score }.sortedDescending(), scores.map { it.score })
            val best = scores.first().score
            assertEquals("$label: the bar reads from Black's side", if (side == Disc.BLACK) best else -best, s.evaluation)
            assertTrue("$label: the line ${s.bestLine} plays out", s.bestLine.isNotEmpty() && playsOut(position, s.bestLine))
            if (empties(position) <= CHECKABLE_EMPTIES) {
                assertTrue("$label: flagged exact", s.scoresExact)
                assertEquals(label, ExactSolver.moveScores(position), scores.associate { it.square to it.score })
            } else {
                assertFalse("$label: not flagged exact", s.scoresExact)
            }
        }
    }

    @Test
    fun aSearchOrRankingCutShortIsNeverPassedOffAsExact() = runBlocking {
        val engine = wasm()
        var checked = 0
        var cutShort = 0
        for (seed in 1..6) {
            val position = randomPosition(seed * 11, targetEmpties = 12, side = Disc.BLACK, choices = 4)
            val exact = ExactSolver.moveScores(position)
            // Budgets from far too small for a solve to plenty, so some run out inside an iteration.
            for (budget in listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 64_000L)) {
                val limits = SearchLimits(level = 60, threads = 1, hashBits = 16, timeMs = 60_000L, nodes = budget)
                engine.release()
                val searched = engine.search(position, limits)!!
                val status = searched.status!!
                if (status.cutShort) cutShort++
                if (status.isExactSolve) {
                    assertEquals("budget $budget", exact.values.max(), status.score)
                    assertEquals("budget $budget", exact.values.max(), exact.getValue(searched.move))
                    checked++
                }
                engine.release()
                val scores = engine.scoreMoves(position, limits) ?: continue
                if (engine.searchStatus()?.isExactSolve != true) continue
                for (move in scores) assertEquals("budget $budget, ${Squares.name(move.square)}", exact.getValue(move.square), move.score)
                checked += scores.size
            }
        }
        assertTrue("checked $checked exact claims, $cutShort searches cut short", checked > 0 && cutShort > 0)

        // A solve cut short is not spread along its line either.
        val position = randomPosition(seed = 2, targetEmpties = 12, side = Disc.BLACK)
        val limits = Difficulties.forStop(PERFECT_STOP).limits()
        val solved = engine.search(position, limits)!!.status!!
        assertTrue(solved.isExactSolve)
        val later = position.play(solved.line[0]).let { if (it.mustPass) it.pass() else it.play(solved.line[1]) }
        val finished = MoveCache().apply { store(position, limits, solved.line.first(), solved, pondered = false) }
        assertEquals(MoveSource.SOLVED_EARLIER, finished.find(later, limits)?.source)
        val unfinished = MoveCache().apply { store(position, limits, solved.line.first(), solved.copy(cutShort = true), pondered = false) }
        assertNull(unfinished.find(later, limits))
    }

    @Test
    fun noScoresOrLineFromAnEarlierPositionAfterAMoveUndoOrRedo() {
        createViewModel(wasm(), settings())
        val position = randomPosition(seed = 77, targetEmpties = 12, side = Disc.BLACK)
        viewModel.startPlayTest(position)

        fun checkFresh(what: String) {
            val s = session
            assertNull("$what: the old scores are gone", s.moveScores)
            assertFalse("$what: nothing flagged exact", s.scoresExact)
            assertTrue("$what: no line from another position", s.bestLine.isEmpty() || playsOut(s.game.position, s.bestLine))
        }

        fun checkScored(expected: Position, what: String) {
            settleTurn()
            val s = session
            assertEquals(what, expected, s.game.position)
            val scores = s.moveScores!!
            assertTrue(what, scores.all { expected.isLegal(it.square) })
            assertTrue(what, playsOut(expected, s.bestLine))
            if (!expected.isGameOver && empties(expected) <= CHECKABLE_EMPTIES) {
                assertEquals(what, ExactSolver.moveScores(expected), scores.associate { it.square to it.score })
            }
        }

        checkScored(position, "the start")
        val move = session.moveScores!!.first().square
        val after = position.play(move)
        viewModel.onCellTapped(move)
        checkFresh("just after a move")
        checkScored(after, "after a move")
        viewModel.undo()
        checkFresh("just after undo")
        checkScored(position, "after undo")
        viewModel.redo()
        checkFresh("just after redo")
        checkScored(after, "after redo")
    }

    @Test
    fun aLineIsOnlyShownForThePositionItWasFoundIn() {
        val engine = FakeEngine()
        val start = Position.START
        val d3 = Squares.of(3, 2)
        val opening = SearchStatus(
            running = false, depth = 12, confidence = 73, score = 0, move = d3, nodes = 1_000L, timeMs = 10L,
            empties = 60, threads = 2, hashBits = 20, targetDepth = 12, targetConfidence = 73,
            line = listOf(d3, Squares.of(2, 2), Squares.of(2, 3)),
        )
        engine.status = opening
        createViewModel(engine, settings())
        viewModel.startPlayTest(start)
        assertEquals(opening.line, session.bestLine)

        // The next scoring is held, and the opening's line must not stand in for the new position's.
        engine.gate = CompletableDeferred()
        viewModel.onCellTapped(d3)
        assertTrue(session.scoringMoves)
        assertEquals(emptyList<Int>(), session.bestLine)

        // Scores that fail leave the report of some other search, whose line is not shown either.
        engine.scores = { null }
        engine.gate?.complete(Unit)
        engine.gate = null
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(session.moveScores)
        assertEquals(emptyList<Int>(), session.bestLine)
    }

    // ---------------------------------------------------------------- game review

    @Test
    fun theReviewAgreesWithExactScores() {
        createViewModel(wasm(), settings(stop = PERFECT_STOP))
        val position = randomPosition(seed = 5, targetEmpties = 12, side = Disc.BLACK)
        viewModel.startFromPosition(position, Disc.BLACK)
        val random = Random(9)
        while (true) {
            settleTurn()
            if (session.phase == Phase.GAME_OVER) break
            viewModel.onCellTapped(session.game.position.legalSquares().random(random))
        }
        viewModel.reviewFinishedGame()
        settle("the review") { !review.analysing }
        assertFalse(review.failed)
        assertEquals(review.realPlies.toSet(), review.assessments.keys)

        val lostBy = mutableMapOf<Disc, MutableList<Int>>()
        val qualities = mutableMapOf<Disc, MutableList<MoveQuality>>()
        for ((index, assessment) in review.assessments) {
            val ply = review.game.history[index]
            val exact = ExactSolver.moveScores(ply.before)
            val lost = exact.values.max() - exact.getValue(ply.square)
            val label = "ply $index, ${Squares.name(ply.square)}"
            assertEquals(label, lost, assessment.discsLost)
            // These are all solved to the end, so a move that keeps an easy forced win is never worse than good.
            val easyWin = MoveQuality.keepsEasyWin(exact.getValue(ply.square), empties(ply.before) - 1)
            val expected = MoveQuality.of(lost).let { if (easyWin) minOf(it, MoveQuality.GOOD) else it }
            assertEquals(label, easyWin, assessment.easyWin)
            assertEquals(label, expected, assessment.quality)
            qualities.getOrPut(ply.mover) { mutableListOf() } += expected
            assertEquals("$label: the named best is a best move", exact.values.max(), exact.getValue(assessment.best))
            if (ply.square == assessment.best) assertEquals(label, MoveQuality.BEST, assessment.quality)
            lostBy.getOrPut(ply.mover) { mutableListOf() } += lost
        }

        // The engine played perfectly, so it is rated so.
        val engineSide = review.summaryFor(Disc.WHITE)
        assertEquals(100, engineSide.accuracy)
        assertEquals(0, engineSide.blunders + engineSide.mistakes)
        val you = review.summaryFor(Disc.BLACK)
        val yours = lostBy.getValue(Disc.BLACK)
        val yourQualities = qualities.getValue(Disc.BLACK)
        assertEquals(yourQualities.count { it == MoveQuality.BLUNDER }, you.blunders)
        assertEquals(yourQualities.count { it == MoveQuality.MISTAKE }, you.mistakes)
        assertEquals(yours.map { 100.0 * exp(-it / 10.0) }.average().roundToInt(), you.accuracy)
        assertTrue("random play should be marked down: ${you.accuracy}%", you.accuracy < 100)
        println("Review audit: ${review.assessments.size} moves, accuracy ${you.accuracy}%")
    }

    // ---------------------------------------------------------------- learning mode

    @Test
    fun learningModeWarnsFromTheMistakeThresholdAndShowsAReallyBetterMove() {
        val engine = wasm()
        var warned = 0
        var quiet = 0
        for ((index, scores) in listOf(false, false, true).withIndex()) {
            // With the scores shown the check reads them; without, it asks the engine.
            createViewModel(engine, settings(stop = PERFECT_STOP, learning = true, scores = scores))
            val position = randomPosition(seed = 3 + 5 * index, targetEmpties = 11, side = Disc.BLACK, choices = 3)
            val exact = ExactSolver.moveScores(position)
            for (move in position.legalSquares()) {
                // The game's last move is not checked.
                if (position.play(move).isGameOver) continue
                viewModel.startFromPosition(position, Disc.BLACK)
                settleTurn()
                viewModel.onCellTapped(move)
                settleTurn()
                val lost = exact.values.max() - exact.getValue(move)
                val blunder = session.blunder
                // A move that still keeps an easy forced win is let through, however many discs it gave away.
                val easyWin = MoveQuality.keepsEasyWin(exact.getValue(move), empties(position) - 1)
                assertEquals("${Squares.name(move)} lost $lost", lost >= MoveQuality.MISTAKE_DISCS && !easyWin, blunder != null)
                if (blunder == null) {
                    quiet++
                    continue
                }
                warned++
                assertEquals(lost, blunder.discsLost)
                val better = blunder.better
                assertEquals("the better move gains what was lost", lost, exact.getValue(better) - exact.getValue(move))
                assertTrue(blunder.scored)
                assertEquals("every move shows its true score", exact, blunder.scores.associate { it.square to it.score })
                assertEquals(better, blunder.scores.first().square)
                viewModel.undoBlunder()
                assertEquals(position, session.game.position)
                assertEquals("the scores stay for the next try", blunder.scores, session.moveScores)
            }
        }
        assertTrue("warnings $warned, quiet moves $quiet", warned > 0 && quiet > 0)
    }

    @Test
    fun aLearningCheckCutOffByTheBackgroundRunsAgainOnReturn() {
        val engine = FakeEngine()
        // A6 and G6, which are not mirror images of each other on this board.
        val best = midgame.legalSquares().first()
        val bad = midgame.legalSquares()[6]
        engine.review = { position, square -> if (position == midgame) MoveReview(best, 10, if (square == best) 10 else 0) else MoveReview(square, 0, 0) }
        createViewModel(engine, settings(learning = true))
        viewModel.startFromPosition(midgame, Disc.BLACK)
        engine.gate = CompletableDeferred()
        viewModel.onCellTapped(bad)
        assertEquals(Phase.REVIEWING, session.phase)

        viewModel.onAppBackground()
        engine.gate = null
        viewModel.onAppForeground()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the engine waits for the check", 1, session.game.history.size)
        assertEquals(Triple(bad, best, 10), session.blunder?.run { Triple(played, better, discsLost) })
        assertTrue("the other moves are scored too", session.blunder!!.scored)
    }

    // ---------------------------------------------------------------- engine behaviour

    @Test
    fun cachedAndPonderedAnswersAreTheMovesAFreshSearchPlays() = runBlocking {
        val engine = wasm()
        for (stop in listOf(8, 20, 24)) {
            val difficulty = Difficulties.forStop(stop)
            for (seed in 1..3) {
                val position = randomPosition(seed + stop, targetEmpties = 34, side = Disc.BLACK, choices = 3)
                // Each starts from an empty hash table, so the searches are the same.
                engine.release()
                val searched = MovePicker(engine, Random(1))
                val fresh = searched.pick(position, difficulty, searchOnly)
                assertEquals(MoveSource.SEARCH, fresh.source)
                val repeated = searched.pick(position, difficulty, searchOnly)
                assertEquals(MoveSource.REPEATED, repeated.source)
                assertEquals(fresh.square, repeated.square)
                assertEquals(fresh.status, repeated.status)

                engine.release()
                val ponderer = MovePicker(engine, Random(1))
                val limits = ponderer.searchLimits(position, difficulty, searchOnly)!!
                assertEquals(difficulty.limits(), limits)
                assertEquals(fresh.square, ponderer.ponder(position, limits)!!.move)
                val pondered = ponderer.pick(position, difficulty, searchOnly)
                assertEquals(MoveSource.PONDERED, pondered.source)
                assertEquals("stop $stop: pondering plays the move a search would", fresh.square, pondered.square)
            }
        }
    }

    @Test
    fun aReusedExactSolveIsStillAPerfectMove() = runBlocking {
        val engine = wasm()
        // Level 11 solves every position below 22 empties exactly.
        val difficulty = Difficulties.forStop(PERFECT_STOP)
        var reused = 0
        for (seed in 1..8) {
            val position = randomPosition(seed * 3, targetEmpties = 12, side = if (seed % 2 == 0) Disc.BLACK else Disc.WHITE)
            val picker = MovePicker(engine, Random(1))
            val first = picker.pick(position, difficulty, searchOnly)
            val status = first.status!!
            assertTrue(status.isExactSolve)
            assertPerfect(position, first.square, "solve")
            assertEquals(ExactSolver.score(position), status.score)
            var walk = position
            for (move in status.line) {
                walk = if (move == Squares.PASS) walk.pass() else walk.play(move)
                if (walk.isGameOver || walk.mustPass || walk.sideToMove != position.sideToMove || walk.legalSquares().size < 2) continue
                val later = picker.pick(walk, difficulty, searchOnly)
                assertEquals(MoveSource.SOLVED_EARLIER, later.source)
                assertPerfect(walk, later.square, "reused solve")
                assertEquals("the remembered score is still the exact one", ExactSolver.score(walk), later.status!!.score)
                reused++
            }
        }
        assertTrue("reused $reused solves", reused >= 8)
    }

    @Test
    fun aForcedMoveIsPlayedAtOnceWithoutASearch() = runBlocking {
        // Every square black but an empty a1 and a white c1, so White's only move is a1.
        val position = Position((Squares.bit(0) or Squares.bit(2)).inv(), Squares.bit(2), Disc.WHITE)
        assertEquals(1, position.legalSquares().size)
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        for (stop in listOf(1, 10, 30)) {
            val pick = picker.pick(position, Difficulties.forStop(stop))
            assertEquals(position.legalSquares().single(), pick.square)
            assertEquals(MoveSource.ONLY_MOVE, pick.source)
            assertNull(picker.searchLimits(position, Difficulties.forStop(stop), searchOnly))
        }
        assertTrue("no search for a forced move", engine.requests.isEmpty() && engine.scoreRequests.isEmpty())

        createViewModel(engine, settings(stop = 30, diagnostics = true))
        viewModel.startFromPosition(position, Disc.BLACK)
        val report = session.engineReport!!
        assertEquals(MoveSource.ONLY_MOVE, report.source)
        assertNull(report.status)
        assertEquals(listOf("Method" to "Only legal move, no search needed"), diagnosticRows(report))
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun moveNowAlwaysGivesALegalMove() = runBlocking {
        val engine = FakeEngine()
        val picker = MovePicker(engine, Random(1))
        val variety = searchOnly.copy(variety = true)
        for (plan in listOf(searchOnly, variety, searchOnly.copy(slip = true))) {
            engine.gate = CompletableDeferred()
            var hurried = false
            val pick = async(start = CoroutineStart.UNDISPATCHED) {
                picker.pick(midgame, Difficulties.forStop(13), plan) { hurried }
            }
            hurried = true
            engine.moveNow()
            val played = pick.await()
            assertTrue("$plan played ${played.square}", midgame.isLegal(played.square))
            assertTrue(played.engineAvailable)
        }
        // Told to move before anything was searched, the quick positional choice is used.
        engine.answer = { null }
        val early = picker.pick(Position.START, Difficulties.forStop(13), searchOnly) { true }
        assertTrue(Position.START.isLegal(early.square))
        assertEquals(MoveSource.HURRIED, early.source)
    }

    @Test
    fun bookMovesAreLegalAndCloseToADeepSearch() = runBlocking {
        val engine = wasm()
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/${AssetOpeningBook.ASSET}") }
            .firstOrNull { it.exists() }
        assumeTrue("The opening book asset is missing", file != null)
        val book = file!!.inputStream().use { AssetOpeningBook.read(it) }
        val random = Random(3)
        val deep = SearchLimits(level = 14, threads = 1, hashBits = 20, timeMs = 60_000L, nodes = 8_000_000L)
        var sampled = 0
        var farthest = 0
        repeat(10) {
            var position = Position.START
            repeat(2 + random.nextInt(book.plies - 2)) {
                val moves = book.moves(position) ?: return@repeat
                assertTrue(moves.all { position.isLegal(it.square) })
                position = position.play(moves.random(random).square)
            }
            val moves = book.moves(position) ?: return@repeat
            assertTrue(moves.all { position.isLegal(it.square) })
            assertEquals(moves.sortedByDescending { it.score }, moves)
            val check = engine.reviewMove(position, deep, moves.first().square)!!.withSymmetricMovesEqual(position, moves.first().square)
            farthest = maxOf(farthest, check.discsLost)
            assertTrue("book best ${Squares.name(moves.first().square)} loses ${check.discsLost} by a deep search", check.discsLost <= 4)
            sampled++
        }
        assertTrue(sampled >= 6)
        println("Book audit: $sampled positions, book's best at most $farthest discs behind a level 14 search")
    }

    // ---------------------------------------------------------------- diagnostics

    @Test
    fun diagnosticsNameEveryWayAMoveIsFound() {
        val d3 = Squares.of(3, 2)
        val c4 = Squares.of(2, 3)
        fun status(depth: Int, confidence: Int, empties: Int) = SearchStatus(
            running = false, depth = depth, confidence = confidence, score = 4, move = d3, nodes = 1_000L, timeMs = 100L,
            empties = empties, threads = 1, hashBits = 20, targetDepth = depth, targetConfidence = confidence, line = listOf(d3),
        )
        val midgame = status(depth = 10, confidence = 73, empties = 40)
        val solved = status(depth = 12, confidence = 100, empties = 12)
        val expected = mapOf(
            EngineReport(midgame, MoveSource.SEARCH, d3) to "Midgame search",
            EngineReport(solved, MoveSource.SEARCH, d3) to "Exact endgame solve (perfect play)",
            EngineReport(midgame, MoveSource.NEAR_BEST, c4) to "Midgame search",
            EngineReport(midgame, MoveSource.RANDOM, c4) to "Random move, no search (level handicap)",
            EngineReport(midgame, MoveSource.SLIP, c4) to "Deliberate slip (level handicap)",
            EngineReport(midgame, MoveSource.ONLY_MOVE, c4) to "Only legal move, no search needed",
            EngineReport(midgame, MoveSource.FALLBACK, c4) to "Simple fallback, engine unavailable",
            EngineReport(null, MoveSource.BOOK, d3, RankedMove(d3, 1)) to "Opening book",
            EngineReport(midgame, MoveSource.PONDERED, d3) to "Found while you were thinking",
            EngineReport(solved, MoveSource.PONDER_CONTINUED, d3) to "Started while you were thinking (perfect play)",
            EngineReport(solved, MoveSource.SOLVED_EARLIER, d3) to "Endgame solve reused from an earlier move (perfect play)",
            EngineReport(midgame, MoveSource.REPEATED, d3) to "Same search as before, answer reused",
            EngineReport(midgame, MoveSource.HURRIED, d3) to "Moved now as asked, best found so far",
        )
        assertEquals("every source has a label", MoveSource.entries.toSet(), expected.keys.map { it.source }.toSet())
        for ((report, method) in expected) {
            val rows = diagnosticRows(report).toMap()
            assertEquals("${report.source}", method, rows["Method"])
            val searched = report.source !in setOf(MoveSource.RANDOM, MoveSource.SLIP, MoveSource.ONLY_MOVE, MoveSource.FALLBACK, MoveSource.BOOK)
            assertEquals("${report.source} shows a search only when it made one", searched, "Depth" in rows)
        }
        assertTrue(diagnosticRows(expected.keys.first { it.source == MoveSource.NEAR_BEST }).toMap()["Best"]!!.endsWith("played C4 for variety"))

        // A solve that ran out of budget part way is not called perfect play, whatever depth it reached.
        val unfinished = EngineReport(solved.copy(cutShort = true), MoveSource.SEARCH, d3)
        assertFalse(unfinished.status!!.isExactSolve)
        assertEquals("Ran out of time while solving", diagnosticRows(unfinished).toMap()["Method"])
        val report = LongArray(SearchStatus.REPORT_VALUES).also {
            longArrayOf(3, 12, 100, 4, d3.toLong(), 1_000, 100, 12, 1, 20, 12, 100, 0).copyInto(it)
        }
        assertTrue(SearchStatus.fromReport(report).cutShort)
        assertFalse(SearchStatus.fromReport(report).running)
    }

    // ---------------------------------------------------------------- edge cases

    @Test
    fun afterTheEnginePassesThePlayerGetsFreshScoresAndHints() {
        createViewModel(wasm(), settings(stop = PERFECT_STOP, scores = true))
        // A position where one of Black's moves leaves White without a reply, found by random play.
        val random = Random(17)
        var found: Pair<Position, Int>? = null
        while (found == null) {
            var position = Position.START
            while (!position.isGameOver && empties(position) > 8) {
                if (position.mustPass) {
                    position = position.pass()
                    continue
                }
                if (position.sideToMove == Disc.BLACK && empties(position) <= CHECKABLE_EMPTIES + 1) {
                    val move = position.legalSquares().firstOrNull { square ->
                        val after = position.play(square)
                        after.mustPass && after.pass().legalSquares().size >= 2
                    }
                    if (move != null) {
                        found = position to move
                        break
                    }
                }
                position = position.play(position.legalSquares().random(random))
            }
        }
        val (position, move) = found
        viewModel.startFromPosition(position, Disc.BLACK)
        settleTurn()
        viewModel.onCellTapped(move)
        settleTurn()
        val s = session
        val now = position.play(move).pass()
        assertEquals(now, s.game.position)
        assertTrue(s.game.history.last().isPass)
        val scores = s.moveScores!!
        assertEquals(ExactSolver.moveScores(now), scores.associate { it.square to it.score })
        assertEquals(scores.first().score, s.evaluation)
        viewModel.requestHint()
        assertPerfect(now, scores.first().square)
        assertEquals(scores.first().square, session.hint)
    }

    @Test
    fun aFinishedGameAsksTheEngineNothingMore() {
        val engine = FakeEngine()
        // Every square black except an empty a1 and a white b1, so Black's a1 ends the game.
        val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)
        createViewModel(engine, settings(scores = true, learning = true))
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(Phase.GAME_OVER, session.phase)
        val requests = engine.requests.size + engine.scoreRequests.size + engine.reviewRequests.size
        viewModel.requestHint()
        assertNull(session.hint)
        assertNull(session.moveScores)
        assertNull(session.blunder)
        assertEquals(requests, engine.requests.size + engine.scoreRequests.size + engine.reviewRequests.size)
    }
}
