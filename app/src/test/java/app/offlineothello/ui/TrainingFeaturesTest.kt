package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.PuzzleStats
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameReview
import app.offlineothello.game.MoveAssessment
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrainingFeaturesTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val d3 = Squares.of(3, 2)
    private val c4 = Squares.of(2, 3)

    // Every square black except an empty a1 and a white b1, so black's a1 ends the game.
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    private val review: GameReview
        get() = (viewModel.state.value as AppState.InReview).review

    private val puzzles: PuzzleSession
        get() = (viewModel.state.value as AppState.InPuzzles).puzzles

    private fun createViewModel(): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("training-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        engine = FakeEngine()
        viewModel = createViewModel()
    }

    private fun status(
        depth: Int = 12,
        confidence: Int = 87,
        empties: Int = 40,
        targetDepth: Int = 14,
        move: Int? = d3,
        running: Boolean = false,
    ) = SearchStatus(
        running = running,
        depth = depth,
        confidence = confidence,
        score = 6,
        move = move,
        nodes = 2_500_000L,
        timeMs = 1_000L,
        empties = empties,
        threads = 2,
        hashBits = 20,
        targetDepth = targetDepth,
        targetConfidence = 100,
        line = listOf(d3, Squares.PASS, c4),
    )

    @Test
    fun movesAreNotScoredUnlessTheSettingIsOn() {
        viewModel.startNewGame()
        assertTrue(engine.scoreRequests.isEmpty())
        assertNull(session.moveScores)
    }

    @Test
    fun scoresArriveOnTheHumansTurnAndClearOnceAMoveIsPlayed() {
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startNewGame()
        assertEquals(4, session.moveScores?.size)
        assertEquals(1, engine.scoreRequests.size)

        viewModel.onCellTapped(d3)
        // The fake engine answers at once, so this is already the next human turn, scored afresh.
        assertEquals(2, engine.scoreRequests.size)
        assertTrue(session.moveScores!!.all { session.game.position.isLegal(it.square) })
    }

    @Test
    fun turningScoresOnMidTurnScoresAtOnceAndOffClearsThem() {
        viewModel.startNewGame()
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        assertEquals(4, session.moveScores?.size)
        viewModel.updateSettings { it.copy(showMoveScores = false) }
        assertNull(session.moveScores)
    }

    @Test
    fun aDifficultyChangeDoesNotRepeatScoring() {
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startNewGame()
        viewModel.changeDifficulty(15)
        assertEquals(1, engine.scoreRequests.size)
    }

    @Test
    fun scoresThatComeBackIllegalAreDropped() {
        engine.scores = { listOf(RankedMove(0, 4), RankedMove(d3, 2)) }
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startNewGame()
        assertEquals(listOf(RankedMove(d3, 2)), session.moveScores)
    }

    @Test
    fun scoresFromSeparateSearchesAreShownHighestFirst() {
        // No two moves here lead to mirror images, unlike at the start, where every move would share one score.
        val lopsided = Position.START.play(19).play(18)
        val legal = lopsided.legalSquares()
        engine.scores = { listOf(RankedMove(legal[0], -1), RankedMove(legal[1], 0), RankedMove(legal[2], -1)) }
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startFromPosition(lopsided, Disc.BLACK)
        assertEquals(listOf(0, -1, -1), session.moveScores!!.map { it.score })
        assertEquals(legal[1], session.moveScores!!.first().square)
        viewModel.requestHint()
        assertEquals(legal[1], session.hint)
    }

    @Test
    fun exactSolvesAreFlaggedForTheScoreNote() {
        engine.status = status(depth = 14, confidence = 100, empties = 14)
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startNewGame()
        assertTrue(session.scoresExact)
    }

    @Test
    fun aHintUsesTheScoresWithoutAnotherSearch() {
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        viewModel.startNewGame()
        val best = session.moveScores!!.first().square
        val searchesBefore = engine.requests.size
        viewModel.requestHint()
        assertEquals(best, session.hint)
        assertEquals(searchesBefore, engine.requests.size)
    }

    @Test
    fun aHintAskedForDuringScoringWaitsForTheScores() {
        viewModel.updateSettings { it.copy(showMoveScores = true) }
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.startNewGame()
        assertTrue(session.scoringMoves)

        viewModel.requestHint()
        assertTrue(session.hintLoading)
        engine.gate = null
        gate.complete(Unit)
        shadowOfMain()

        assertFalse(session.hintLoading)
        assertEquals(session.moveScores!!.first().square, session.hint)
    }

    @Test
    fun learningModeReadsTheScoresInsteadOfSearchingAgain() {
        val lopsided = Position.START.play(19).play(18)
        val legal = lopsided.legalSquares()
        engine.scores = { position ->
            if (position == lopsided) {
                listOf(RankedMove(legal[1], 4), RankedMove(legal[0], -4))
            } else {
                position.legalSquares().map { RankedMove(it, 0) }
            }
        }
        viewModel.updateSettings { it.copy(showMoveScores = true, learningMode = true) }
        viewModel.startFromPosition(lopsided, Disc.BLACK)
        viewModel.onCellTapped(legal[0])
        assertTrue(engine.reviewRequests.isEmpty())
        assertEquals(Triple(legal[0], legal[1], 8), session.blunder?.run { Triple(played, better, discsLost) })
        assertEquals("the scores on the board are the card's too", 1, engine.scoreRequests.size)
        assertEquals(listOf(RankedMove(legal[1], 4), RankedMove(legal[0], -4)), session.blunder?.scores)
    }

    @Test
    fun aMoveMissingFromTheScoresIsStillReviewedByTheEngine() {
        val legal = Position.START.legalSquares()
        engine.scores = { listOf(RankedMove(legal[1], 4)) }
        viewModel.updateSettings { it.copy(showMoveScores = true, learningMode = true) }
        viewModel.startNewGame()
        viewModel.onCellTapped(legal[0])
        assertEquals(1, engine.reviewRequests.size)
    }

    @Test
    fun noDiagnosticsAreCollectedUnlessTheSettingIsOn() {
        engine.status = status()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertNull(session.engineReport)
    }

    @Test
    fun theLastSearchIsKeptAfterTheEngineMoves() {
        engine.status = status()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 30, showDiagnostics = true))
        viewModel = createViewModel()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        val report = session.engineReport
        assertNotNull(report)
        // An opening search sees the board turned, so only its move and line come back in other squares.
        fun withoutSquares(status: SearchStatus?) = status?.copy(move = null, line = emptyList())
        assertEquals(withoutSquares(engine.status), withoutSquares(report?.status))
        assertEquals(session.game.lastMove, report?.played)
        assertNotNull(report?.source)
    }

    @Test
    fun aRandomMoveReportsNoSearch() {
        engine.status = status()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 1, showDiagnostics = true))
        viewModel = createViewModel()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(MoveSource.RANDOM, session.engineReport?.source)
        assertNull(session.engineReport?.status)
    }

    @Test
    fun undoClearsTheReportForAPositionNoLongerOnTheBoard() {
        engine.status = status()
        viewModel.updateSettings { it.copy(showDiagnostics = true) }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertNotNull(session.engineReport)
        viewModel.undo()
        assertNull(session.engineReport)
    }

    private fun rows(report: EngineReport): Map<String, String> = diagnosticRows(report).toMap()

    @Test
    fun aMidgameSearchShowsDepthAndGoal() {
        val shown = rows(EngineReport(status(running = true)))
        assertEquals("Midgame search", shown["Method"])
        assertEquals("12 moves ahead at 87%, goal 14", shown["Depth"])
        assertEquals("D3 · engine +6", shown["Best"])
        assertEquals("D3 pass C4", shown["Line"])
        assertEquals("2.5 M positions · 2.5 M/s · 1.0 s", shown["Effort"])
        assertEquals("2 threads · 1.0 M hash entries", shown["Setup"])
    }

    @Test
    fun aFullySolvedPositionSaysSo() {
        val shown = rows(EngineReport(status(depth = 14, confidence = 100, empties = 14, targetDepth = 14), MoveSource.SEARCH, d3))
        assertEquals("Exact endgame solve (perfect play)", shown["Method"])
        assertEquals("All 14 remaining moves", shown["Depth"])
    }

    @Test
    fun aSelectiveSolveReportsItsConfidence() {
        val shown = rows(EngineReport(status(depth = 22, confidence = 98, empties = 22, targetDepth = 22)))
        assertEquals("Endgame solve, 98% sure", shown["Method"])
    }

    @Test
    fun aSearchHeadingForASolveSaysSoBeforeItGetsThere() {
        val shown = rows(EngineReport(status(depth = 10, confidence = 73, empties = 20, targetDepth = 20, running = true)))
        assertEquals("Deepening toward an endgame solve", shown["Method"])
    }

    @Test
    fun aFinishedSearchThatNeverReachedTheEndSaysItRanOutOfTime() {
        val shown = rows(EngineReport(status(depth = 10, confidence = 73, empties = 20, targetDepth = 20), MoveSource.SEARCH, d3))
        assertEquals("Ran out of time before solving", shown["Method"])
    }

    @Test
    fun thereIsNoBookRow() {
        val reports = listOf(
            EngineReport(status = null),
            EngineReport(status(), MoveSource.SEARCH, d3),
            EngineReport(null, MoveSource.RANDOM, d3),
        )
        for (report in reports) assertNull(rows(report)["Book"])
    }

    @Test
    fun aVarietyPickShowsBothMoves() {
        val shown = rows(EngineReport(status(), MoveSource.NEAR_BEST, c4))
        assertEquals("D3 · engine +6 · played C4 for variety", shown["Best"])
    }

    @Test
    fun aSearchThatHasNotReportedYetHasNoNumbers() {
        val shown = rows(EngineReport(status(depth = -1, running = true)))
        assertEquals("Starting search", shown["Method"])
        assertNull(shown["Depth"])
    }

    @Test
    fun reportsDecodeFromTheNativeLayout() {
        val report = LongArray(SearchStatus.REPORT_VALUES)
        val header = longArrayOf(1, 14, 73, -4, 65, 900, 300, 60, 2, 20, 18, 73, 3)
        header.copyInto(report)
        longArrayOf(19, 64, 26).copyInto(report, header.size)
        val decoded = SearchStatus.fromReport(report)
        assertTrue(decoded.running)
        assertNull(decoded.move)
        assertEquals(14, decoded.depth)
        assertEquals(-4, decoded.score)
        assertEquals(listOf(19, Squares.PASS, 26), decoded.line)
        assertEquals(3_000L, decoded.nodesPerSecond)
    }

    private fun finishOneMoveGame() {
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(Phase.GAME_OVER, session.phase)
    }

    @Test
    fun aFinishedGameCanBeReviewedLaterFromTheMenu() {
        assertTrue(viewModel.archive.value.isEmpty())
        finishOneMoveGame()
        viewModel.exitToMenu()
        assertEquals(1, viewModel.archive.value.size)

        val reopened = createViewModel()
        assertEquals(1, reopened.archive.value.size)
        reopened.reviewArchived(0)
        assertTrue(reopened.state.value is AppState.InReview)
    }

    @Test
    fun reviewAssessesEveryRealMoveAndSkipsPasses() {
        // Black at b1 cannot move, so it passes, and white's c1 then ends the game.
        val blackMustPass = Position(Squares.bit(1), Squares.bit(0), Disc.BLACK)
        viewModel.startFromPosition(blackMustPass, Disc.BLACK)
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(2, session.game.history.size)

        viewModel.reviewFinishedGame()
        assertEquals(setOf(1), review.assessments.keys)
        assertFalse(review.analysing)
        assertEquals(1, engine.reviewRequests.size)
    }

    @Test
    fun cursorStopsAtBothEndsAndShowsThePositionBeforeTheMove() {
        finishOneMoveGame()
        viewModel.reviewFinishedGame()
        assertEquals(nearlyOver, review.position)
        viewModel.reviewSeek(99)
        assertEquals(1, review.cursor)
        assertTrue(review.isAtEnd)
        assertTrue(review.position.isGameOver)
        viewModel.reviewSeek(-5)
        assertEquals(0, review.cursor)
    }

    @Test
    fun aMoveTheEngineCannotReviewEndsTheReviewWithAMessage() {
        engine.review = { _, _ -> null }
        finishOneMoveGame()
        viewModel.reviewFinishedGame()
        assertTrue(review.failed)
        assertFalse(review.analysing)
    }

    @Test
    fun leavingTheReviewStopsTheEngineAndFreesIt() {
        val gate = CompletableDeferred<Unit>()
        finishOneMoveGame()
        engine.gate = gate
        val stopsBefore = engine.stopCalls
        viewModel.reviewFinishedGame()
        viewModel.exitReview()
        assertTrue(engine.stopCalls > stopsBefore)
        assertEquals(1, engine.releaseCalls)
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun analysisPausesInTheBackgroundAndPicksUpAfterwards() {
        val gate = CompletableDeferred<Unit>()
        finishOneMoveGame()
        engine.gate = gate
        viewModel.reviewFinishedGame()
        viewModel.onAppBackground()
        assertFalse(review.analysing)

        engine.gate = null
        viewModel.onAppForeground()
        assertEquals(1, review.assessments.size)
    }

    @Test
    fun moveQualityFollowsTheDiscsLost() {
        assertEquals(MoveQuality.BEST, MoveQuality.of(0))
        assertEquals(MoveQuality.GOOD, MoveQuality.of(2))
        // The review names mistakes and blunders only, so a few discs lost is still a good move.
        assertEquals(MoveQuality.GOOD, MoveQuality.of(3))
        assertEquals(MoveQuality.GOOD, MoveQuality.of(5))
        assertEquals(MoveQuality.MISTAKE, MoveQuality.of(6))
        assertEquals(MoveQuality.MISTAKE, MoveQuality.of(9))
        assertEquals(MoveQuality.BLUNDER, MoveQuality.of(10))
    }

    @Test
    fun aMoveScoringAboveTheBestCountsAsLosingNothing() {
        assertEquals(0, MoveAssessment(d3, 2, 4).discsLost)
        assertEquals(MoveQuality.BEST, MoveAssessment(d3, 2, 4).quality)
    }

    @Test
    fun aMoveThatKeepsAnEasyForcedWinIsNoMistakeButOneThatNarrowsItIs() {
        // A disc to spare for every empty square, and never fewer than eight.
        assertTrue(MoveQuality.keepsEasyWin(playedScore = 44, emptiesAfter = 15))
        assertFalse(MoveQuality.keepsEasyWin(playedScore = 10, emptiesAfter = 15))
        assertTrue(MoveQuality.keepsEasyWin(playedScore = 8, emptiesAfter = 3))
        assertFalse(MoveQuality.keepsEasyWin(playedScore = 7, emptiesAfter = 3))

        assertEquals(MoveQuality.GOOD, MoveAssessment(c8, 50, 44, easyWin = true).quality)
        assertEquals(MoveQuality.GOOD, MoveAssessment(c8, 64, 20, easyWin = true).quality)
        assertEquals(MoveQuality.MISTAKE, MoveAssessment(c8, 50, 44).quality)
    }

    private val c8 = Squares.of(2, 7)
    private val a1 = Squares.of(0, 0)

    /**
     * The position before a player's A1 in a real game, which learning mode called a mistake: A1
     * still wins 54-10 with perfect play, C8 57-7. White can never take A1, so it was no hurry.
     */
    private val beforeA1 = position(
        ".XXXXX..",
        "OOOOOOOX",
        "XOOXOOOX",
        "XOOXOOOX",
        "OOOOOOOX",
        ".OOXXO.X",
        "..OOOO..",
        ".....O..",
    )

    /** Rows from rank 1 down, X for black and O for white, black to move. */
    private fun position(vararg rows: String): Position {
        var black = 0L
        var white = 0L
        rows.forEachIndexed { rank, row ->
            row.forEachIndexed { file, square ->
                if (square == 'X') black = black or Squares.bit(Squares.of(file, rank))
                if (square == 'O') white = white or Squares.bit(Squares.of(file, rank))
            }
        }
        return Position(black, white, Disc.BLACK)
    }

    private fun playA1Scored(bestScore: Int, playedScore: Int, solved: Boolean) {
        engine.review = { position, square -> if (position == beforeA1) MoveReview(c8, bestScore, playedScore) else MoveReview(square, 0, 0) }
        engine.status = if (solved) status(depth = 16, confidence = 100, empties = 16, targetDepth = 16) else null
        viewModel.startFromPosition(beforeA1, Disc.BLACK)
        viewModel.onCellTapped(a1)
    }

    @Test
    fun learningModeLetsAMoveKeepAnEasyForcedWin() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        playA1Scored(bestScore = 50, playedScore = 44, solved = true)
        assertEquals(1, engine.reviewRequests.size)
        assertNull(session.blunder)
    }

    @Test
    fun learningModeStillFlagsAWinMadeMuchHarder() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        playA1Scored(bestScore = 20, playedScore = 4, solved = true)
        assertEquals(Triple(a1, c8, 16), session.blunder?.run { Triple(played, better, discsLost) })
    }

    @Test
    fun learningModeOnlyTrustsAWinThatWasSolvedToTheEnd() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        playA1Scored(bestScore = 50, playedScore = 44, solved = false)
        assertEquals(Triple(a1, c8, 6), session.blunder?.run { Triple(played, better, discsLost) })
    }

    @Test
    fun aReviewCallsAMoveThatKeepsAnEasyForcedWinGood() {
        playA1Scored(bestScore = 50, playedScore = 44, solved = true)
        viewModel.resign()
        viewModel.reviewFinishedGame()
        val a1Review = review.assessments.getValue(0)
        assertTrue(a1Review.easyWin)
        assertEquals(MoveQuality.GOOD, a1Review.quality)
        assertEquals(0, review.summaryFor(Disc.BLACK).mistakes)
    }

    private fun reviewOfThreeMoves(): GameReview {
        val game = Game.replay(Position.START, Position.START.let { start ->
            val first = start.legalSquares().first()
            val second = start.play(first).legalSquares().first()
            val third = start.play(first).play(second).legalSquares().first()
            listOf(first, second, third)
        })
        return GameReview(
            game = game,
            human = Disc.BLACK,
            assessments = mapOf(
                0 to MoveAssessment(c4, 4, -4),
                1 to MoveAssessment(c4, 2, 2),
                2 to MoveAssessment(c4, 6, 2),
            ),
        )
    }

    @Test
    fun evaluationIsAlwaysFromTheHumansSide() {
        assertEquals(listOf(0 to 4, 1 to -2, 2 to 6), reviewOfThreeMoves().evaluation)
    }

    @Test
    fun summariesCountEachSideSeparately() {
        val summary = reviewOfThreeMoves().summaryFor(Disc.BLACK)
        assertEquals(0, summary.blunders)
        assertEquals(1, summary.mistakes)
        assertEquals(2, summary.moves)
        assertEquals(56, summary.accuracy)
        assertEquals(0, reviewOfThreeMoves().summaryFor(Disc.WHITE).blunders)
    }

    @Test
    fun mistakeNavigationOnlyVisitsTheHumansMistakes() {
        // Black's second move loses four discs, which is no mistake, so it is passed over.
        val fewDiscs = reviewOfThreeMoves()
        assertNull(fewDiscs.nextError())
        val atStart = fewDiscs.copy(assessments = fewDiscs.assessments + (2 to MoveAssessment(c4, 8, 2)))
        assertEquals(2, atStart.nextError())
        assertNull(atStart.previousError())
        val atEnd = atStart.copy(cursor = 3)
        assertEquals(2, atEnd.previousError())
        assertNull(atEnd.nextError())
    }

    @Test
    fun mistakeNavigationCanBeNarrowedToEitherSide() {
        // White's move loses eight and Black's second loses six, so each side has one mistake.
        val review = reviewOfThreeMoves().let {
            it.copy(assessments = it.assessments + (1 to MoveAssessment(c4, 8, 0)) + (2 to MoveAssessment(c4, 8, 2)))
        }
        assertEquals(2, review.nextError())
        assertEquals(2, review.nextError(Disc.BLACK))
        assertEquals(1, review.nextError(Disc.WHITE))
        assertEquals(1, review.copy(cursor = 3).previousError(Disc.WHITE))
        assertNull(review.copy(cursor = 2).nextError(Disc.WHITE))
    }

    @Test
    fun theTranscriptIsStandardNotationWithoutPasses() {
        val transcript = reviewOfThreeMoves().transcript
        assertEquals(6, transcript.length)
        assertTrue(transcript.matches(Regex("([a-h][1-8])+")))
    }

    /** Puzzles open on the daily puzzle. These use a Medium endgame, which the fake's two winning moves suit. */
    private fun openMedium() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
    }

    @Test
    fun aPuzzleIsBuiltAtTheChosenLevelWithEveryMoveScored() {
        openMedium()
        assertFalse(puzzles.loading)
        val puzzle = puzzles.puzzle!!
        assertTrue(puzzle.empties in PuzzleLevel.MEDIUM.empties)
        assertEquals(puzzle.position.legalSquares().size, puzzle.moves.size)
        assertTrue(puzzle.winning.size in 1..PuzzleLevel.MEDIUM.maxWinning)
        assertTrue(puzzle.moves.size - puzzle.winning.size >= PuzzleLevel.MEDIUM.minFailing)
    }

    @Test
    fun theRightAnswerCountsAndExtendsTheStreak() {
        openMedium()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertTrue(puzzles.solved)
        assertEquals(1, viewModel.puzzleStats.value.solved)
        assertEquals(1, viewModel.puzzleStats.value.streak)
        assertEquals(1, viewModel.puzzleStats.value.bestStreak)
    }

    @Test
    fun anyWinningMoveSolvesItWhateverTheMargin() {
        // The fake scores the first two legal moves +8 and +4, so both win.
        openMedium()
        val puzzle = puzzles.puzzle!!
        assertEquals(2, puzzle.winning.size)
        viewModel.onPuzzleTapped(puzzle.winning.last().square)
        assertTrue(puzzles.solved)
        assertEquals(1, viewModel.puzzleStats.value.streak)
    }

    @Test
    fun aDrawIsNotAWin() {
        openMedium()
        val draw = puzzles.puzzle!!.moves.first { it.score == 0 }
        viewModel.onPuzzleTapped(draw.square)
        assertFalse(puzzles.solved)
        assertEquals(PuzzleAttempt.MISSED, puzzles.attempt)
    }

    @Test
    fun aMissBreaksTheStreakOnceAndWinningLaterGivesBackHalf() {
        openMedium()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        viewModel.nextPuzzle()
        val before = viewModel.puzzleStats.value.rating

        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertFalse(puzzles.finished)
        assertEquals(0, viewModel.puzzleStats.value.streak)
        val lost = before - viewModel.puzzleStats.value.rating
        assertTrue(lost > 0)

        // Missing again costs nothing more.
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertEquals(before - lost, viewModel.puzzleStats.value.rating)

        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertTrue(puzzles.solved)
        assertEquals(PuzzleAttempt.RECOVERED, puzzles.attempt)
        assertEquals(before - lost + lost / 2, viewModel.puzzleStats.value.rating)
        assertEquals(-lost + lost / 2, puzzles.ratingChange)
        assertEquals(2, viewModel.puzzleStats.value.solved)
        assertEquals(0, viewModel.puzzleStats.value.streak)
        assertEquals(1, viewModel.puzzleStats.value.bestStreak)

        // Once won, replays change nothing.
        val settled = viewModel.puzzleStats.value
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(settled, viewModel.puzzleStats.value)
    }

    @Test
    fun aWrongAnswerLeavesTheBoardOpenForAnotherTry() {
        openMedium()
        val puzzle = puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        // No Try again needed: the next move is the next try, and winning with it wins half back.
        viewModel.onPuzzleTapped(puzzle.best.square)
        assertTrue(puzzles.solved)
        assertEquals(PuzzleAttempt.RECOVERED, puzzles.attempt)
    }

    @Test
    fun revealingFinishesWithoutCountingAsSolved() {
        openMedium()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        val rating = viewModel.puzzleStats.value.rating
        viewModel.revealPuzzle()
        assertTrue(puzzles.finished)
        assertFalse(puzzles.solved)
        assertEquals(PuzzleAttempt.SHOWN, puzzles.attempt)
        assertEquals(0, viewModel.puzzleStats.value.solved)
        assertEquals(rating, viewModel.puzzleStats.value.rating)
    }

    @Test
    fun theAnswerIsOnlyShownAfterAGuessAndWinningAfterEarnsNothing() {
        openMedium()
        viewModel.revealPuzzle()
        assertFalse(puzzles.revealed)
        assertFalse(puzzles.canReveal)
        assertEquals(PuzzleAttempt.UNTRIED, puzzles.attempt)
        assertEquals(PuzzleStats.STARTING_RATING, viewModel.puzzleStats.value.rating)

        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertTrue(puzzles.canReveal)
        viewModel.revealPuzzle()
        val afterReveal = viewModel.puzzleStats.value
        assertTrue(afterReveal.rating < PuzzleStats.STARTING_RATING)
        assertEquals(PuzzleAttempt.SHOWN, puzzles.attempt)

        viewModel.retryPuzzle()
        assertFalse(puzzles.revealed)
        assertNull(puzzles.guess)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertTrue(puzzles.solved)
        assertEquals(afterReveal, viewModel.puzzleStats.value)
    }

    @Test
    fun tryAgainAfterSolvingStartsOverUnrated() {
        openMedium()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        val stats = viewModel.puzzleStats.value
        viewModel.retryPuzzle()
        assertNull(puzzles.guess)
        assertFalse(puzzles.finished)
        assertEquals("Replays of this puzzle are not rated.", ratingNote(puzzles))
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertEquals(stats, viewModel.puzzleStats.value)
        assertEquals(PuzzleAttempt.SOLVED, puzzles.attempt)
    }

    @Test
    fun anIllegalPuzzleTapDoesNothing() {
        openMedium()
        val occupied = Squares.list(puzzles.puzzle!!.position.black).first()
        viewModel.onPuzzleTapped(occupied)
        assertNull(puzzles.guess)
    }

    @Test
    fun changingLevelBuildsANewPuzzle() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 6 else -2 * index) }
        }
        // A shallow look never finds the winning move here, so it takes a deep one.
        engine.answer = { position -> position.legalSquares().last() }
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.HARD)
        val puzzle = puzzles.puzzle!!
        assertEquals(PuzzleLevel.HARD, puzzles.level)
        assertTrue(puzzle.empties in PuzzleLevel.HARD.empties)
        assertEquals(1, puzzle.winning.size)
        assertTrue(puzzle.moves.size >= 5)
        // A hard puzzle is measured to need a deep look, and no rule of thumb finds it.
        val grade = puzzle.grade!!
        assertTrue("$grade", PuzzleLevel.HARD.accepts(puzzle))
        assertTrue(grade.instincts.isEmpty())
    }

    @Test
    fun positionsThatCannotBeWonAreRejected() {
        engine.scores = { position -> position.legalSquares().mapIndexed { index, square -> RankedMove(square, -2 - index) } }
        openMedium()
        assertNull(puzzles.puzzle)
        assertTrue(puzzles.failed)
    }

    @Test
    fun positionsWonByTooManyMovesAreRejected() {
        engine.scores = { position -> position.legalSquares().mapIndexed { index, square -> RankedMove(square, 20 - index) } }
        openMedium()
        assertNull(puzzles.puzzle)
        assertTrue(puzzles.failed)
    }

    @Test
    fun anIllegalEngineMoveWhileBuildingAPuzzleIsReplacedNotPlayed() {
        engine.answer = { 0 }
        openMedium()
        assertFalse(puzzles.loading)
        assertNotNull(puzzles.puzzle)
    }

    @Test
    fun scoresThatDoNotCoverTheLegalMovesNeverMakeAPuzzle() {
        engine.scores = { position ->
            val legal = position.legalSquares()
            listOf(RankedMove(legal[0], 10)) + legal.drop(1).map { RankedMove(0, 0) }
        }
        openMedium()
        assertNull(puzzles.puzzle)
    }

    @Test
    fun anUnavailableEngineMeansNoPuzzleRatherThanAStuckScreen() {
        engine.scores = { null }
        openMedium()
        assertFalse(puzzles.loading)
        assertTrue(puzzles.failed)
    }

    @Test
    fun aPuzzleBuiltInTheBackgroundIsRestartedOnReturn() {
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        openMedium()
        assertTrue(puzzles.loading)
        viewModel.onAppBackground()
        engine.gate = null
        viewModel.onAppForeground()
        assertFalse(puzzles.loading)
        assertNotNull(puzzles.puzzle)
    }

    @Test
    fun theSavedGameSurvivesVisitingPuzzlesAndReviews() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        assertNotNull(saved)
        viewModel.openPuzzles()
        viewModel.exitPuzzles()
        assertEquals(saved, viewModel.saved.value)
    }

    @Test
    fun theNewSettingsSurviveARestart() {
        viewModel.updateSettings { it.copy(showMoveScores = true, showDiagnostics = true) }
        val loaded = SettingsStore(prefs).load()
        assertTrue(loaded.showMoveScores)
        assertTrue(loaded.showDiagnostics)
    }

    private fun shadowOfMain() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }
}
