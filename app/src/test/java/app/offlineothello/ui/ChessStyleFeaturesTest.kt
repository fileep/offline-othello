package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.PuzzleStats
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Bitboards
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameCodec
import app.offlineothello.game.GameMode
import app.offlineothello.game.GameReview
import app.offlineothello.game.MoveAssessment
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.Squares
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class ChessStyleFeaturesTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private var day = 20_000L

    private val d3 = Squares.of(3, 2)
    private val c4 = Squares.of(2, 3)
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review
    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles
    private val tutorial: TutorialState get() = (viewModel.state.value as AppState.InTutorial).tutorial

    private fun createViewModel(): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        today = { day },
        now = { 1_000L },
        lifetimeStore = LifetimeStatsStore(prefs),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("chess-style-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        engine = FakeEngine()
        viewModel = createViewModel()
    }

    private fun firstRun() {
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, animationSpeed = AnimationSpeed.INSTANT))
        viewModel = createViewModel()
    }

    @Test
    fun aFirstLaunchOpensTheTutorial() {
        firstRun()
        assertEquals(0, tutorial.step)
    }

    @Test
    fun skippingEndsTheTutorialForGood() {
        firstRun()
        viewModel.finishTutorial()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
        viewModel = createViewModel()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun tappingStepsWaitForTheTapBeforeMovingOn() {
        firstRun()
        viewModel.tutorialNext()
        assertEquals(1, tutorial.step)
        viewModel.tutorialNext()
        assertEquals(1, tutorial.step)

        viewModel.tutorialTap(0)
        assertFalse(tutorial.tapped)
        viewModel.tutorialTap(d3)
        assertTrue(tutorial.tapped)
        assertEquals(4, tutorial.position.blackCount)
        viewModel.tutorialNext()
        assertEquals(2, tutorial.step)
    }

    @Test
    fun theMultiLineStepFlipsFiveDiscsAlongFourLines() {
        val step = Tutorial.steps[2]
        val target = Squares.list(step.tapTargets).single()
        assertEquals(5, step.position.flips(target).countOneBits())
    }

    @Test
    fun everyTapTargetInTheTutorialIsLegal() {
        for (step in Tutorial.steps) {
            for (square in Squares.list(step.tapTargets)) assertTrue(step.title, step.position.isLegal(square))
        }
    }

    @Test
    fun thePassStepReallyHasNoMoveForBlack() {
        val step = Tutorial.steps.first { it.title.startsWith("No move") }
        assertTrue(step.position.mustPass)
    }

    @Test
    fun theMobilityStepMatchesWhatItSays() {
        val position = Tutorial.steps.first { it.title == "Options beat discs" }.position
        assertEquals(1, position.blackCount)
        assertEquals(8, position.whiteCount)
        assertEquals(8, Bitboards.legalMoves(position.black, position.white).countOneBits())
        assertEquals(0, Bitboards.legalMoves(position.white, position.black).countOneBits())
    }

    @Test
    fun goingBackResetsAStepAndBackOnTheFirstLeaves() {
        firstRun()
        viewModel.tutorialNext()
        viewModel.tutorialTap(d3)
        viewModel.tutorialBack()
        viewModel.tutorialNext()
        assertFalse(tutorial.tapped)
        assertEquals(Position.START, tutorial.position)
        viewModel.tutorialBack()
        viewModel.tutorialBack()
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
    }

    @Test
    fun theTutorialCanBeReplayedFromSettingsAndReturnsThere() {
        viewModel.openScreen(MenuScreen.SETTINGS)
        viewModel.openTutorial()
        assertEquals(0, tutorial.step)
        viewModel.finishTutorial()
        assertEquals(AppState.OutOfGame(MenuScreen.SETTINGS), viewModel.state.value)
    }

    @Test
    fun theFinalStepFinishes() {
        firstRun()
        repeat(Tutorial.steps.size) { index ->
            val step = Tutorial.steps[index]
            if (step.tapTargets != 0L) viewModel.tutorialTap(Squares.list(step.tapTargets).first())
            viewModel.tutorialNext()
        }
        assertEquals(AppState.OutOfGame(), viewModel.state.value)
        assertTrue(viewModel.settings.value.tutorialSeen)
    }

    @Test
    fun resigningIsALossThatEndsTheGameAndIsArchived() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(Outcome.LOSS, session.result?.outcome)
        assertTrue(session.resigned)
        assertEquals(1, viewModel.lifetime.value.losses)
        assertNull(viewModel.saved.value)
        assertTrue(viewModel.archive.value.single().resigned)
    }

    @Test
    fun aResignedGameDoesNotRestartAfterBackgrounding() {
        viewModel.startNewGame()
        viewModel.resign()
        val requests = engine.requests.size
        viewModel.onAppBackground()
        viewModel.onAppForeground()
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(requests, engine.requests.size)
    }

    @Test
    fun aResignedGameIsNotSavedOnExit() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
    }

    @Test
    fun aResignationCannotBeTakenBack() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        assertFalse(session.canUndo)
        viewModel.undo()
        assertTrue(session.resigned)
        assertEquals(Phase.GAME_OVER, session.phase)
    }

    @Test
    fun aGameTakenBackAndFinishedAgainIsArchivedOnce() {
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(1, viewModel.archive.value.size)
        viewModel.undo()
        viewModel.onCellTapped(0)
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(1, viewModel.archive.value.size)
    }

    @Test
    fun aResignedGameCanBeReviewed() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        viewModel.reviewFinishedGame()
        assertEquals(2, review.assessments.size)
    }

    @Test
    fun twoPlayersEachMoveWithoutTheEngine() {
        viewModel.startTwoPlayerGame()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        viewModel.onCellTapped(d3)
        assertEquals(Disc.WHITE, session.game.position.sideToMove)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun undoInATwoPlayerGameTakesBackOneMove() {
        viewModel.startTwoPlayerGame()
        viewModel.onCellTapped(d3)
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        assertEquals(2, session.game.history.size)
        viewModel.undo()
        assertEquals(1, session.game.history.size)
    }

    @Test
    fun aTwoPlayerGameResumesAsTwoPlayer() {
        viewModel.startTwoPlayerGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        viewModel = createViewModel()
        viewModel.continueSavedGame()
        assertEquals(GameMode.TWO_PLAYER, session.mode)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun twoPlayerGamesDoNotTouchTheStatistics() {
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.undo()
        viewModel.exitToMenu()
        viewModel.startTwoPlayerGame()
        viewModel.exitToMenu()
        assertTrue(viewModel.stats.value.values.all { it.wins + it.losses + it.draws == 0 })
        assertEquals(0, viewModel.lifetime.value.games)
    }

    @Test
    fun learningModeStaysOutOfTwoPlayerGames() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        viewModel.startTwoPlayerGame()
        viewModel.onCellTapped(d3)
        assertTrue(engine.reviewRequests.isEmpty())
    }

    @Test
    fun theAnalysisBoardScoresBothSidesWithoutSettings() {
        viewModel.editorReset(); viewModel.editorStart()
        assertEquals(1, engine.scoreRequests.size)
        viewModel.onCellTapped(d3)
        assertEquals(Disc.WHITE, session.game.position.sideToMove)
        assertEquals(2, engine.scoreRequests.size)
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun undoAndRedoWalkTheAnalysisBoard() {
        viewModel.editorReset(); viewModel.editorStart()
        viewModel.onCellTapped(d3)
        val after = session.game.position
        viewModel.undo()
        assertEquals(Position.START, session.game.position)
        assertEquals(listOf(d3), session.redo)
        viewModel.redo()
        assertEquals(after, session.game.position)
        assertTrue(session.redo.isEmpty())
    }

    @Test
    fun aNewMoveDropsWhatRedoWouldHavePlayed() {
        viewModel.editorReset(); viewModel.editorStart()
        viewModel.onCellTapped(d3)
        viewModel.undo()
        viewModel.onCellTapped(c4)
        assertTrue(session.redo.isEmpty())
    }

    @Test
    fun analysisNeitherReplacesTheSavedGameNorCounts() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        viewModel.editorReset(); viewModel.editorStart()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        assertEquals(saved, viewModel.saved.value)
        assertTrue(viewModel.archive.value.isEmpty())
    }

    @Test
    fun anAnalysisGameEndingLeavesTheArchiveAndSavedGameAlone() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        viewModel.editorSetBrush(Brush.EMPTY); for (square in listOf(27, 28, 35, 36)) viewModel.editorPaint(square)
        viewModel.editorPaint(1)
        viewModel.editorSetBrush(Brush.WHITE)
        viewModel.editorPaint(2)
        viewModel.editorSetBrush(Brush.BLACK)
        viewModel.editorPaint(3)
        viewModel.editorStart()
        assertEquals(GameMode.ANALYSIS, session.mode)
        assertEquals(saved, viewModel.saved.value)
    }

    @Test
    fun exploringFromAReviewComesBackToIt() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.resign()
        viewModel.reviewFinishedGame()
        viewModel.reviewSeek(1)
        val cursorPosition = review.position
        viewModel.exploreFromReview()
        assertEquals(GameMode.ANALYSIS, session.mode)
        assertEquals(cursorPosition, session.game.position)
        viewModel.exitToMenu()
        assertEquals(1, review.cursor)
    }

    @Test
    fun theEvaluationBarScoresTheMovesAndReadsFromBlacksSide() {
        viewModel.updateSettings { it.copy(showEvalBar = true) }
        viewModel.startNewGame()
        assertEquals(8, session.evaluation)
        assertNotNull(session.moveScores)
    }

    @Test
    fun whiteToMoveFlipsTheEvaluationSign() {
        viewModel.editorReset(); viewModel.editorStart()
        viewModel.onCellTapped(d3)
        assertEquals(-8, session.evaluation)
    }

    private fun gameWithOneMistake(): GameReview {
        val game = Game.replay(Position.START, listOf(Position.START.legalSquares().first()))
        val best = Position.START.legalSquares().last()
        return GameReview(game, Disc.BLACK, assessments = mapOf(0 to MoveAssessment(best, 4, -4)))
    }

    @Test
    fun theEnginesMistakesAreSkippedByTheMistakeButtons() {
        val game = Game.replay(Position.START, listOf(Position.START.legalSquares().first()))
        val forWhite = GameReview(game, Disc.WHITE, assessments = mapOf(0 to MoveAssessment(c4, 4, -4)), cursor = 1)
        assertNull(forWhite.previousError())
        assertEquals(0, gameWithOneMistake().copy(cursor = 1).previousError())
    }

    @Test
    fun aGoodMoveIsNotAMistake() {
        val game = Game.replay(Position.START, listOf(Position.START.legalSquares().first()))
        assertNull(GameReview(game, Disc.BLACK, assessments = mapOf(0 to MoveAssessment(c4, 4, 3)), cursor = 1).previousError())
    }

    @Test
    fun aPerfectGameIsOneHundredPercentAccurate() {
        val game = Game.replay(Position.START, listOf(Position.START.legalSquares().first()))
        val perfect = GameReview(game, Disc.BLACK, assessments = mapOf(0 to MoveAssessment(c4, 4, 4)))
        assertEquals(100, perfect.summaryFor(Disc.BLACK).accuracy)
    }

    @Test
    fun weakMovesCarryTheirTraditionalMarks() {
        assertEquals("", MoveQuality.BEST.annotation)
        assertEquals("?", MoveQuality.MISTAKE.annotation)
        assertEquals("??", MoveQuality.BLUNDER.annotation)
    }

    @Test
    fun theArchiveKeepsNewestFirstAndCapsItsLength() {
        val store = SavedGameStore(prefs)
        val saved = SavedGame(Game(Position.START), Disc.BLACK, 5, resultRecorded = true)
        repeat(55) { store.archive(ArchivedGame(it.toLong(), false, saved)) }
        val archive = store.loadArchive()
        assertEquals(50, archive.size)
        assertEquals(54L, archive.first().whenMs)
    }

    @Test
    fun aCorruptArchiveLineIsSkipped() {
        val store = SavedGameStore(prefs)
        val saved = SavedGame(Game(Position.START), Disc.BLACK, 5, resultRecorded = true)
        store.archive(ArchivedGame(1L, false, saved))
        val good = prefs.getString("game_archive", null)
        prefs.edit().putString("game_archive", "junk\n$good").commit()
        assertEquals(1, store.loadArchive().size)
    }

    @Test
    fun savesFromTheEarlierFormatStillLoad() {
        val old = "1;810000000;1008000000;BLACK;BLACK;5;0;"
        val saved = GameCodec.decode(old)
        assertNotNull(saved)
        assertEquals(GameMode.VS_ENGINE, saved?.mode)
    }

    @Test
    fun theModeRoundTrips() {
        val saved = SavedGame(Game(Position.START), Disc.BLACK, 5, false, GameMode.TWO_PLAYER)
        assertEquals(saved, GameCodec.decode(GameCodec.encode(saved)))
    }

    @Test
    fun aSolvedPuzzleRaisesTheRatingAndAMissLowersIt() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        val up = viewModel.puzzleStats.value.rating
        assertTrue(up > PuzzleStats.STARTING_RATING)
        assertEquals(up - PuzzleStats.STARTING_RATING, puzzles.ratingChange)

        viewModel.nextPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertTrue(viewModel.puzzleStats.value.rating < up)
    }

    @Test
    fun aRetriedPuzzleOnlyWinsBackHalfOfWhatTheMissCost() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        val puzzle = puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        val rating = viewModel.puzzleStats.value.rating
        val lost = PuzzleStats.STARTING_RATING - rating
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzle.best.square)
        assertEquals(rating + lost / 2, viewModel.puzzleStats.value.rating)
        assertTrue(viewModel.puzzleStats.value.rating < PuzzleStats.STARTING_RATING)
    }

    /** One move wins, by 10, and every other loses, as a daily puzzle needs. */
    private fun oneWinningMove() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -2 * index) }
        }
    }

    private fun openDaily() {
        oneWinningMove()
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
    }

    @Test
    fun theDailyPuzzleIsStableThroughoutTheDay() {
        openDaily()
        val puzzle = puzzles.puzzle
        assertNotNull(puzzle)
        viewModel.exitPuzzles()
        viewModel.openPuzzles()
        val scoringRuns = engine.scoreRequests.size
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
        assertEquals(puzzle, puzzles.puzzle)
        assertEquals(scoringRuns, engine.scoreRequests.size)
    }

    @Test
    fun aSolvedDailyStaysSolvedAndDoesNotCountTwice() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
        val rating = viewModel.puzzleStats.value.rating
        viewModel.exitPuzzles()
        openDaily()
        assertTrue(puzzles.solved)
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(rating, viewModel.puzzleStats.value.rating)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun aDailyMissedThenWonLaterWinsBackHalfAndKeepsTheStreak() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        val rating = viewModel.puzzleStats.value.rating
        val change = puzzles.ratingChange!!
        viewModel.exitPuzzles()
        openDaily()
        assertNull(puzzles.guess)
        assertEquals(change, puzzles.ratingChange)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(rating - change / 2, viewModel.puzzleStats.value.rating)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun aDailyWonAfterSeeingTheAnswerKeepsNoStreak() {
        openDaily()
        // The answer is only offered after a first guess.
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        viewModel.revealPuzzle()
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertTrue(puzzles.solved)
        assertEquals(0, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun solvingOnConsecutiveDaysExtendsTheStreakAndAGapResetsIt() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        viewModel.exitPuzzles()
        day += 1
        viewModel = createViewModel()
        openDaily()
        assertFalse(puzzles.solved)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(2, viewModel.puzzleStats.value.dailyStreak)
        viewModel.exitPuzzles()

        day += 5
        viewModel = createViewModel()
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun aNewDayGetsANewPuzzle() {
        openDaily()
        val first = puzzles.puzzle
        viewModel.exitPuzzles()
        day += 1
        viewModel = createViewModel()
        openDaily()
        assertNotEquals(first, puzzles.puzzle)
    }

    @Test
    fun aHarderPuzzleIsWorthMore() {
        oneWinningMove()
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.EASY)
        val easy = puzzles.puzzle!!.rating
        // A puzzle is rated by how deep a look it takes, so here a shallow look misses the hard one's answer.
        engine.answer = { position -> position.legalSquares().last() }
        viewModel.setPuzzleLevel(PuzzleLevel.HARD)
        assertTrue(puzzles.puzzle!!.rating > easy)
    }

    @Test
    fun aDamagedDailyEntryIsRebuilt() {
        openDaily()
        viewModel.exitPuzzles()
        prefs.edit().putString("daily_puzzles", "${day};zz;0;BLACK;1:1;SOLVED;0;1;").commit()
        openDaily()
        assertNotNull(puzzles.puzzle)
        assertFalse(puzzles.solved)
    }

    @Test
    fun theNewSettingsSurviveARestart() {
        viewModel.updateSettings { it.copy(showEvalBar = true, sound = false) }
        val loaded = SettingsStore(prefs).load()
        assertTrue(loaded.showEvalBar)
        assertFalse(loaded.sound)
        assertTrue(loaded.tutorialSeen)
    }
}
