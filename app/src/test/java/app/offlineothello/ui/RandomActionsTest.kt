package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.data.PuzzleAttempt
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Disc
import app.offlineothello.game.GameCodec
import app.offlineothello.game.Squares
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Presses everything in a random order against an engine that answers at random, often wrongly,
 * and checks after every step that nothing crashed, nothing illegal reached the board, and no
 * game was left waiting with nobody to move.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RandomActionsTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private lateinit var random: Random
    private var day = 30_000L
    private var paused = false
    private val log = ArrayDeque<String>()

    // A coroutine that throws on the main thread would crash the app, so any such throw fails the test.
    // This handler was checked once with a deliberate throw from viewModelScope; it is not kept as a
    // test because coroutines-test also records such a throw and fails whichever test runs next.
    private val uncaught = mutableListOf<Throwable>()
    private val previousHandler = Thread.currentThread().uncaughtExceptionHandler

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("random-actions-test", Context.MODE_PRIVATE)
        Thread.currentThread().uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error -> uncaught += error }
    }

    @After
    fun tearDown() {
        Thread.currentThread().uncaughtExceptionHandler = previousHandler
    }


    private fun start(seed: Int) {
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, animationSpeed = AnimationSpeed.INSTANT))
        random = Random(seed)
        paused = false
        log.clear()
        engine = FakeEngine()
        engine.answer = { position ->
            val legal = position.legalSquares()
            when (random.nextInt(10)) {
                0 -> null
                1 -> random.nextInt(-3, 70)
                else -> legal.randomOrNull(random)
            }
        }
        engine.nearBest = { position ->
            if (random.nextInt(8) == 0) null else position.legalSquares().shuffled(random).take(3).map { RankedMove(it, 0) }
        }
        engine.scores = { position ->
            when (random.nextInt(8)) {
                0 -> null
                1 -> listOf(RankedMove(random.nextInt(64), 5))
                else -> position.legalSquares().shuffled(random).take(random.nextInt(1, 6))
                    .map { RankedMove(it, random.nextInt(-64, 65)) }.sortedByDescending { it.score }
            }
        }
        engine.review = { position, square ->
            when (random.nextInt(6)) {
                0 -> null
                1 -> MoveReview(random.nextInt(64), random.nextInt(-64, 65), random.nextInt(-64, 65))
                else -> MoveReview(position.legalSquares().random(random), random.nextInt(-20, 30), random.nextInt(-30, 20))
            }
        }
        engine.status = null
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(seed),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            today = { day },
            now = { day * 86_400_000L },
        )
    }

    private fun anySquare(): Int = random.nextInt(Squares.COUNT)

    private fun legalOr(squares: List<Int>): Int = if (squares.isNotEmpty() && random.nextInt(4) != 0) squares.random(random) else anySquare()

    private val actions: List<Pair<String, () -> Unit>> = listOf(
        "new game" to { viewModel.startNewGame() },
        "two players" to { viewModel.startTwoPlayerGame() },
        "analysis" to { viewModel.editorReset(); viewModel.editorStart() },
        "continue" to { viewModel.continueSavedGame() },
        "tap" to {
            val s = (viewModel.state.value as? AppState.InGame)?.session
            viewModel.onCellTapped(legalOr(s?.game?.position?.legalSquares().orEmpty()))
        },
        "tap" to {
            val s = (viewModel.state.value as? AppState.InGame)?.session
            viewModel.onCellTapped(legalOr(s?.game?.position?.legalSquares().orEmpty()))
        },
        "tap" to {
            val s = (viewModel.state.value as? AppState.InGame)?.session
            viewModel.onCellTapped(legalOr(s?.game?.position?.legalSquares().orEmpty()))
        },
        "undo" to { viewModel.undo() },
        "redo" to { viewModel.redo() },
        "hint" to { viewModel.requestHint() },
        "restart" to { viewModel.restart() },
        "resign" to { viewModel.resign() },
        "difficulty" to { viewModel.changeDifficulty(random.nextInt(1, 31)) },
        "menu" to { viewModel.setMenuOpen(random.nextBoolean()) },
        "exit" to { viewModel.exitToMenu() },
        "keep" to { viewModel.keepBlunderedMove() },
        "undo mistake" to { viewModel.undoBlunder() },
        "timed" to { viewModel.setTimedGame(random.nextBoolean()) },
        "minutes" to { viewModel.setTimedSeconds(random.nextInt(-300, 12_000)) },
        "super move shown" to {
            (viewModel.state.value as? AppState.InGame)?.session?.superMove?.let { viewModel.onSuperMoveShown(it.id) }
        },
        "setting" to {
            viewModel.updateSettings {
                when (random.nextInt(7)) {
                    0 -> it.copy(learningMode = !it.learningMode)
                    1 -> it.copy(showMoveScores = !it.showMoveScores)
                    2 -> it.copy(showEvalBar = !it.showEvalBar)
                    3 -> it.copy(showDiagnostics = !it.showDiagnostics)
                    4 -> it.copy(showLegalMoves = !it.showLegalMoves)
                    5 -> it.copy(hardcore = !it.hardcore)
                    else -> it.copy(difficultyStop = random.nextInt(1, 31))
                }
            }
        },
        "background" to {
            viewModel.onAppBackground()
            paused = true
        },
        "review game" to { viewModel.reviewFinishedGame() },
        "review archived" to { viewModel.reviewArchived(random.nextInt(-1, 4)) },
        "seek" to { viewModel.reviewSeek(random.nextInt(-2, 70)) },
        "explore" to { viewModel.exploreFromReview() },
        "exit review" to { viewModel.exitReview() },
        "puzzles" to { viewModel.openPuzzles() },
        "puzzle level" to { viewModel.setPuzzleLevel(PuzzleLevel.entries.random(random)) },
        "puzzle kind" to { viewModel.setPuzzleKind(PuzzleKind.entries.random(random)) },
        "practice" to { viewModel.openPractice() },
        "past days" to { viewModel.openPastDailies() },
        "close days" to { viewModel.closePastDailies() },
        "play day" to { viewModel.playDaily(day - random.nextInt(-2, 95)) },
        "play out" to { viewModel.playOutPuzzle() },
        "puzzle tap" to {
            val p = (viewModel.state.value as? AppState.InPuzzles)?.puzzles
            viewModel.onPuzzleTapped(legalOr(p?.puzzle?.position?.legalSquares().orEmpty()))
        },
        "puzzle retry" to { viewModel.retryPuzzle() },
        "reveal" to { viewModel.revealPuzzle() },
        "next puzzle" to { viewModel.nextPuzzle() },
        "exit puzzles" to { viewModel.exitPuzzles() },
        "next day" to { day += 1 },
        "tutorial" to { viewModel.openTutorial() },
        "tutorial tap" to { viewModel.tutorialTap(anySquare()) },
        "tutorial tap target" to {
            val t = (viewModel.state.value as? AppState.InTutorial)?.tutorial
            viewModel.tutorialTap(legalOr(Squares.list(t?.current?.tapTargets ?: 0L)))
        },
        "tutorial next" to { viewModel.tutorialNext() },
        "tutorial back" to { viewModel.tutorialBack() },
        "skip tutorial" to { viewModel.finishTutorial() },
        "screen" to { viewModel.openScreen(MenuScreen.entries.random(random)) },
        "paint" to {
            viewModel.editorSetBrush(Brush.entries.random(random))
            viewModel.editorPaint(anySquare())
        },
        "side" to { viewModel.editorSetSide(Disc.entries.random(random)) },
        "editor start" to { viewModel.editorStart() },
        "computer" to { viewModel.setComputerPlays(random.nextBoolean()) },
        "play test tools" to {
            viewModel.setPlayTestTools {
                it.copy(
                    scores = random.nextBoolean(),
                    evalBar = random.nextBoolean(),
                )
            }
        },
        "turn board" to { viewModel.turnBoard(BoardSymmetry.entries.random(random)) },
        "main menu" to { viewModel.exitToMainMenu() },
        "editor reset" to { viewModel.editorReset() },
        "engine status" to {
            engine.status = if (random.nextBoolean()) null else SearchStatus(
                running = random.nextBoolean(),
                depth = random.nextInt(-1, 30),
                confidence = listOf(73, 87, 95, 98, 99, 100).random(random),
                score = random.nextInt(-64, 65),
                move = random.nextInt(-1, 64).takeIf { it >= 0 },
                nodes = random.nextLong(0, 1_000_000_000),
                timeMs = random.nextLong(0, 20_000),
                empties = random.nextInt(0, 61),
                threads = random.nextInt(1, 7),
                hashBits = random.nextInt(10, 24),
                targetDepth = random.nextInt(0, 61),
                targetConfidence = 100,
                line = List(random.nextInt(0, 12)) { if (random.nextInt(8) == 0) Squares.PASS else random.nextInt(64) },
            )
        },
    )

    private fun check(condition: Boolean, message: () -> String) {
        if (!condition) throw AssertionError("${message()}\nLast actions: ${log.joinToString(" → ")}")
    }

    private fun checkInvariants() {
        check(uncaught.isEmpty()) { "uncaught ${uncaught.first().stackTraceToString().lines().take(6).joinToString(" | ")}" }
        val archive = viewModel.archive.value
        check(archive.size <= 50) { "archive holds ${archive.size}" }
        viewModel.saved.value?.let { saved ->
            check(GameCodec.decode(GameCodec.encode(saved)) == saved) { "saved game does not round-trip" }
        }
        when (val state = viewModel.state.value) {
            is AppState.InGame -> checkGame(state.session)
            is AppState.InReview -> {
                val review = state.review
                check(review.cursor in 0..review.plyCount) { "cursor ${review.cursor}" }
                check(review.realPlies.containsAll(review.assessments.keys)) { "assessment of a pass" }
                diagnosticRows(EngineReport(engine.status))
            }
            is AppState.InPuzzles -> {
                val puzzles = state.puzzles
                val puzzle = puzzles.puzzle
                if (puzzle != null) {
                    check(puzzle.moves.all { puzzle.position.isLegal(it.square) }) { "illegal puzzle move" }
                    check(puzzle.winning.isNotEmpty()) { "a puzzle that cannot be won" }
                    puzzles.guess?.let { check(puzzle.position.isLegal(it)) { "illegal puzzle guess" } }
                }
                puzzles.pastDays?.let { days ->
                    val complete = days.last().day == DailyPuzzle.firstDay(days.first().day)
                    check(complete && days.zipWithNext().all { (a, b) -> a.day == b.day + 1 }) { "past days ${days.size}" }
                }
                check((puzzles.day != null) == (puzzles.level == PuzzleLevel.DAILY)) { "day ${puzzles.day} at ${puzzles.level}" }
                check(puzzles.attempt.settled || puzzles.attempt == PuzzleAttempt.UNTRIED || puzzles.ratingChange != null) {
                    "rated without a change"
                }
            }
            is AppState.InTutorial -> check(state.tutorial.step in Tutorial.steps.indices) { "tutorial step" }
            is AppState.OutOfGame -> Unit
        }
    }

    private fun checkGame(s: GameSession) {
        val position = s.game.position
        check(s.returnToPuzzle == null || !s.savesProgress) { "a puzzle played out would replace the saved game" }
        check((s.result != null) == (s.phase == Phase.GAME_OVER)) { "result ${s.result} in phase ${s.phase}" }
        s.hint?.let { check(position.isLegal(it)) { "illegal hint ${Squares.name(it)}" } }
        s.moveScores?.let { scores -> check(scores.all { position.isLegal(it.square) }) { "illegal move score" } }
        s.engineReport?.let { diagnosticRows(it) }
        check(s.clock == null || s.canBeTimed) { "a clock on a practice board" }
        s.clock?.let { clock -> check(clock.running == s.clockRunsFor(paused)) { "clock running for ${clock.running} in ${s.phase}" } }
        check(s.timedOut == null || (s.result != null && s.resigned)) { "out of time with the game going on" }
        s.mistakeView?.let { view ->
            check(view.scores.all { view.before.isLegal(it.square) }) { "a score for a move not legal before the mistake" }
            check(view.scores.any { it.square == view.played } && view.scores.first().square == s.blunder?.better) { "scores ${view.scores}" }
            check(view.scores.zipWithNext().all { (a, b) -> a.score >= b.score }) { "scores out of order ${view.scores}" }
        }
        if (paused) return
        // With an engine that answers at once, every game must come to rest with someone able to act.
        when (s.phase) {
            Phase.HUMAN_TURN -> {
                check(!position.isGameOver && position.legalMoves() != 0L) { "human turn with no move" }
                check(s.isFreePlay || position.sideToMove == s.human) { "human turn on the engine's move" }
            }
            Phase.REVIEWING -> check(s.blunder != null) { "holding for a review that is not running" }
            Phase.GAME_OVER -> Unit
            else -> check(false) { "stuck in ${s.phase}" }
        }
    }

    private fun run(seed: Int, steps: Int) {
        start(seed)
        repeat(steps) {
            if (paused) {
                if (random.nextInt(3) == 0) {
                    viewModel.onAppForeground()
                    paused = false
                    log.addLast("foreground")
                }
            } else {
                val (name, action) = actions.random(random)
                log.addLast(name)
                action()
            }
            if (log.size > 25) log.removeFirst()
            checkInvariants()
        }
    }

    @Test
    fun thousandsOfRandomActionsLeaveTheAppConsistent() {
        var total = 0
        for (seed in 1..24) {
            run(seed, steps = 1_500)
            total += 1_500
        }
        assertEquals(36_000, total)
    }

    @Test
    fun randomGamesAlwaysFinish() {
        for (seed in 1..40) {
            start(seed)
            viewModel.updateSettings { it.copy(learningMode = seed % 2 == 0, showMoveScores = seed % 3 == 0, timedGame = seed % 5 == 0) }
            if (seed % 4 == 0) viewModel.startTwoPlayerGame() else viewModel.startNewGame()
            var guard = 0
            while ((viewModel.state.value as AppState.InGame).session.phase != Phase.GAME_OVER) {
                val s = (viewModel.state.value as AppState.InGame).session
                if (s.blunder != null) viewModel.keepBlunderedMove() else viewModel.onCellTapped(s.game.position.legalSquares().random(random))
                checkInvariants()
                check(++guard < 200) { "game $seed did not finish" }
            }
            assertTrue(viewModel.archive.value.isNotEmpty())
        }
    }
}
