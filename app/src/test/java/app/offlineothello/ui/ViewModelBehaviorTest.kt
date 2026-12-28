package app.offlineothello.ui

import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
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
class ViewModelBehaviorTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val d3 = Squares.of(3, 2)

    // Every square black except an empty a1 and a white b1.
    private val oneMoveLeftBlack = (Squares.bit(0) or Squares.bit(1)).inv()
    private val oneMoveLeftWhite = Squares.bit(1)

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    private fun createViewModel(): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        thinkAhead = false,
        lifetimeStore = LifetimeStatsStore(prefs),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
                SettingsStore(prefs).save(
            Settings(
                tutorialSeen = true,
                animationSpeed = AnimationSpeed.INSTANT,
                difficultyStop = 13,
                playAs = PlayAs.BLACK,
            ),
        )
        engine = FakeEngine()
        viewModel = createViewModel()
    }

    // After D3 and C3 no two moves lead to mirror images, so B3 and C4 can really differ.
    private val lopsided = Position.START.play(Squares.of(3, 2)).play(Squares.of(2, 2))
    private val b3 = Squares.of(1, 2)
    private val c4 = Squares.of(2, 3)

    private fun startLearningGame() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        viewModel.startFromPosition(lopsided, Disc.BLACK)
    }

    @Test
    fun movesAreNotReviewedUnlessLearningModeIsOn() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertTrue(engine.reviewRequests.isEmpty())
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun aBlunderHoldsTheEngineUntilTheMoveIsKept() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5) }
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertEquals(Triple(b3, c4, 9), session.blunder?.run { Triple(played, better, discsLost) })
        assertEquals(Phase.REVIEWING, session.phase)
        assertTrue(engine.requests.isEmpty())

        viewModel.keepBlunderedMove()
        assertNull(session.blunder)
        assertEquals(1, engine.requests.size)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun aLossOfFiveDiscsIsNotABlunder() {
        engine.review = { _, _ -> MoveReview(c4, 4, -1) }
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertNull(session.blunder)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun aLossOfSixDiscsIsABlunder() {
        engine.review = { _, _ -> MoveReview(c4, 4, -2) }
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertEquals(6, session.blunder?.discsLost)
    }

    @Test
    fun aMistakeScoresEveryMoveThePlayerHad() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5) }
        // A search of its own can put another move ahead of the best the check found.
        engine.scores = { position -> position.legalSquares().map { RankedMove(it, if (it == b3) -1 else 7) } }
        startLearningGame()
        viewModel.onCellTapped(b3)
        val mistake = session.blunder!!
        assertTrue(mistake.scored)
        assertEquals(lopsided.legalSquares().toSet(), mistake.scores.map { it.square }.toSet())
        assertEquals("the best move leads", RankedMove(c4, 4), mistake.scores.first())
        assertEquals("the card and the board agree", -5, mistake.scores.single { it.square == b3 }.score)
        assertTrue("nothing beats the best move", mistake.scores.all { it.score <= 4 })
        assertEquals("the game stays as played", 1, session.game.history.size)
    }

    @Test
    fun theCardIsUpWithItsOwnTwoScoresWhileTheRestComeIn() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5).also { engine.gate = CompletableDeferred() } }
        startLearningGame()
        viewModel.onCellTapped(b3)
        val mistake = session.blunder!!
        assertFalse(mistake.scored)
        assertEquals(listOf(RankedMove(c4, 4), RankedMove(b3, -5)), mistake.scores)

        // Keeping the move lets the engine reply at once rather than after scores nobody will see.
        val stops = engine.stopCalls
        engine.gate = null
        viewModel.keepBlunderedMove()
        assertTrue(engine.stopCalls > stops)
        assertEquals(2, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun scoresCutOffByTheBackgroundComeInOnReturn() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5).also { engine.gate = CompletableDeferred() } }
        startLearningGame()
        viewModel.onCellTapped(b3)
        viewModel.onAppBackground()
        engine.gate = null
        viewModel.onAppForeground()
        assertTrue(session.blunder!!.scored)
        assertEquals(lopsided.legalSquares().size, session.blunder!!.scores.size)
    }

    @Test
    fun aMistakeWhoseOtherMovesCannotBeScoredStillShowsTheTwoItKnows() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5) }
        engine.scores = { null }
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertTrue(session.blunder!!.scored)
        assertEquals(listOf(RankedMove(c4, 4), RankedMove(b3, -5)), session.blunder!!.scores)
        viewModel.undoBlunder()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertFalse(session.scoringMoves)
    }

    @Test
    fun undoingAMistakeKeepsItsScoresForThatTurnOnly() {
        engine.review = { _, square -> if (square == b3) MoveReview(c4, 4, -5) else MoveReview(square, 0, 0) }
        startLearningGame()
        viewModel.onCellTapped(b3)
        val scores = session.blunder!!.scores
        viewModel.undoBlunder()
        assertEquals(0, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertNull(session.blunder)
        assertNull(session.hint)
        assertEquals(scores, session.moveScores)
        assertTrue(session.showsScoresAfterMistake(viewModel.settings.value))

        viewModel.onCellTapped(c4)
        assertEquals(2, session.game.history.size)
        assertNull("move scores are off, so the next turn has none", session.moveScores)
        assertFalse(session.showsScoresAfterMistake(viewModel.settings.value))
    }

    @Test
    fun undoingAMistakeBeforeItsScoresAreInScoresTheTurnInstead() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5).also { engine.gate = CompletableDeferred() } }
        startLearningGame()
        viewModel.onCellTapped(b3)
        engine.gate = null
        viewModel.undoBlunder()
        assertEquals(lopsided.legalSquares().size, session.moveScores?.size)
    }

    @Test
    fun turningLearningModeOffTakesAnUndoneMistakesScoresAway() {
        engine.review = { _, _ -> MoveReview(c4, 4, -5) }
        startLearningGame()
        viewModel.onCellTapped(b3)
        viewModel.undoBlunder()
        viewModel.updateSettings { it.copy(learningMode = false) }
        assertNull(session.moveScores)
    }

    @Test
    fun aFailedReviewLetsTheGameContinue() {
        engine.review = { _, _ -> null }
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertNull(session.blunder)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun theEnginesMovesAreNeverReviewed() {
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertEquals(1, engine.reviewRequests.size)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun aMoveThatEndsTheGameIsNotReviewed() {
        viewModel.updateSettings { it.copy(learningMode = true) }
        viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.BLACK)
        viewModel.onCellTapped(0)
        assertTrue(engine.reviewRequests.isEmpty())
        assertEquals(Phase.GAME_OVER, session.phase)
    }

    @Test
    fun undoWhileReviewingAbandonsTheReview() {
        engine.gate = CompletableDeferred()
        startLearningGame()
        viewModel.onCellTapped(b3)
        assertTrue(session.reviewing)
        viewModel.undo()
        assertFalse(session.reviewing)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun staleResultAfterUndoIsDiscarded() {
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(Phase.AI_THINKING, session.phase)

        viewModel.undo()
        assertEquals(0, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertTrue(engine.stopCalls > 0)

        gate.complete(Unit)
        assertEquals(0, session.game.history.size)
    }

    @Test
    fun restartDuringThinkingDropsTheOldSearch() {
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)

        viewModel.restart()
        engine.gate = null
        gate.complete(Unit)

        assertEquals(0, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun exitDuringThinkingStopsAndReleasesEngine() {
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)

        viewModel.exitToMenu()

        assertTrue(viewModel.state.value is AppState.OutOfGame)
        assertTrue(engine.stopCalls > 0)
        assertEquals(1, engine.releaseCalls)
        assertEquals(1, viewModel.saved.value?.game?.history?.size)
    }

    @Test
    fun backgroundCancelsSearchAndForegroundRestartsIt() {
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(1, engine.requests.size)

        viewModel.onAppBackground()
        assertTrue(engine.stopCalls > 0)

        engine.gate = null
        viewModel.onAppForeground()
        // The move is rolled again, so a deliberate slip or a variety pick may rank the moves first.
        assertTrue(engine.requests.size >= 2)
        assertEquals(2, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun aiDoesNotMoveUntilTheAnimationFinishes() {
        viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)

        assertEquals(Phase.ANIMATING, session.phase)
        assertEquals(0, engine.requests.size)

        viewModel.onAnimationFinished(session.animation!!.id)
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun finishedAnimationFromAnEarlierMoveIsIgnored() {
        viewModel.updateSettings { it.copy(animationSpeed = AnimationSpeed.NORMAL) }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        val id = session.animation!!.id

        viewModel.undo()
        viewModel.onAnimationFinished(id)

        assertEquals(0, engine.requests.size)
        assertEquals(0, session.game.history.size)
    }

    @Test
    fun undoAfterAiReplyReturnsToTheHumansTurn() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(2, session.game.history.size)

        viewModel.undo()

        assertEquals(Position.START, session.game.position)
        assertFalse(session.canUndo)
    }

    @Test
    fun undoAfterGameOverResumesPlayAndDoesNotCountTwice() {
        viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(1, viewModel.lifetime.value.wins)

        viewModel.undo()
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertNull(session.result)

        viewModel.onCellTapped(0)
        assertEquals(Phase.GAME_OVER, session.phase)
        assertEquals(1, viewModel.lifetime.value.wins)
    }

    @Test
    fun changingDifficultyAppliesOnlyToTheCurrentGame() {
        viewModel.startNewGame()
        viewModel.changeDifficulty(28)
        assertEquals(28, session.difficultyStop)
        assertEquals(13, viewModel.settings.value.difficultyStop)

        viewModel.onCellTapped(d3)
        assertEquals(11, engine.requests.single().second.level)
    }

    @Test
    fun changingDifficultyWhileThinkingRestartsTheSearch() {
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        engine.gate = null

        viewModel.changeDifficulty(28)

        assertEquals(2, engine.requests.size)
        assertEquals(11, engine.requests.last().second.level)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun theLevelsNodeBudgetReachesTheSearch() {
        viewModel.updateSettings { it.copy(difficultyStop = 30) }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        val limits = engine.requests.single().second
        assertEquals(6, limits.threads)
        assertEquals(Difficulties.forStop(30).nodes, limits.nodes)
        assertEquals(Difficulties.SAFETY_TIME_MS, limits.timeMs)
    }

    @Test
    fun changingTheDifficultyWhileTheEngineThinksStopsItAndMovesAtTheNewLevel() {
        val first = CompletableDeferred<Unit>()
        engine.gate = first
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(Phase.AI_THINKING, session.phase)
        engine.gate = null

        val stops = engine.stopCalls
        viewModel.changeDifficulty(8)
        assertTrue(engine.stopCalls > stops)
        assertEquals(Difficulties.forStop(8).nodes, engine.requests.last().second.nodes)
        assertEquals(2, session.game.history.size)
        val played = session.game.history.last().square

        // The old search answering late changes nothing.
        first.complete(Unit)
        assertEquals(2, session.game.history.size)
        assertEquals(played, session.game.history.last().square)
    }

    @Test
    fun leavingWhileTheEngineThinksStopsItAndContinuingLetsItMove() {
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)

        // The Back button does the same as Return to main menu.
        viewModel.exitToMenu()
        assertTrue(engine.stopCalls > 0)
        assertEquals(1, viewModel.saved.value?.game?.history?.size)

        engine.gate = null
        viewModel.continueSavedGame()
        assertEquals(2, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertNull(session.engineThinkingSince)
    }

    @Test
    fun moveNowPlaysTheBestMoveFoundSoFar() {
        viewModel.updateSettings { it.copy(showDiagnostics = true) }
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(Phase.AI_THINKING, session.phase)
        assertNotNull(session.engineThinkingSince)

        viewModel.moveNow()
        assertEquals(1, engine.moveNowCalls)
        assertEquals(2, session.game.history.size)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertEquals(MoveSource.HURRIED, session.engineReport?.source)
        assertFalse(session.engineWarning)
        assertNull(session.engineThinkingSince)

        // Asking again outside the engine's turn does nothing.
        viewModel.moveNow()
        assertEquals(1, engine.moveNowCalls)
    }

    @Test
    fun moveNowBeforeTheEngineHasAMovePlaysAQuickChoiceWithoutAWarning() {
        engine.answer = { null }
        engine.gate = CompletableDeferred()
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.moveNow()
        assertEquals(2, session.game.history.size)
        assertEquals("no second search once asked to move", 1, engine.requests.size)
        assertFalse(session.engineWarning)
    }

    @Test
    fun engineFailureFallsBackToALegalMove() {
        engine.answer = { null }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(2, session.game.history.size)
        assertTrue(session.engineWarning)
    }

    @Test
    fun illegalEngineAnswerIsNeverPlayed() {
        engine.answer = { 0 }
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        assertEquals(2, session.game.history.size)
        assertTrue(session.engineWarning)
    }

    @Test
    fun aiPassLeavesItTheHumansTurn() {
        viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.WHITE), Disc.BLACK)
        assertEquals(Disc.WHITE, session.passNotice)
        assertEquals(Phase.HUMAN_TURN, session.phase)
        assertEquals(0, engine.requests.size)
    }

    @Test
    fun humanPassContinuesAutomatically() {
        viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.WHITE), Disc.WHITE)
        assertEquals(Phase.GAME_OVER, session.phase)
        // The engine's last move is its only one, so it is played without a search.
        assertEquals(0, engine.requests.size)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun savedGameSurvivesProcessDeath() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        val moves = session.game.history.map { it.square }

        viewModel = createViewModel()
        assertNotNull(viewModel.saved.value)
        viewModel.continueSavedGame()

        assertEquals(moves, session.game.history.map { it.square })
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun aGameIsOnlyOfferedToContinueOnceThePlayerHasMoved() {
        viewModel.startNewGame()
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
        assertNull(SavedGameStore(prefs).load())

        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        assertNotNull(viewModel.saved.value)
    }

    @Test
    fun theEnginesOpeningMoveAloneIsNotWorthContinuing() {
        viewModel.updateSettings { it.copy(playAs = PlayAs.WHITE) }
        viewModel.startNewGame()
        assertEquals(1, session.game.history.size)
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
    }

    @Test
    fun startingANewGameDropsTheOldSaveEvenBeforeAMove() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        viewModel.startNewGame()
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
    }

    @Test
    fun takingBackTheOnlyMoveMeansThereIsNothingToContinue() {
        viewModel.startNewGame()
        viewModel.onCellTapped(d3)
        viewModel.undo()
        assertEquals(0, session.game.history.size)
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
    }

    @Test
    fun aTwoPlayerGameCountsEitherSidesMove() {
        viewModel.startTwoPlayerGame()
        viewModel.exitToMenu()
        assertNull(viewModel.saved.value)
        viewModel.startTwoPlayerGame()
        viewModel.onCellTapped(d3)
        viewModel.exitToMenu()
        assertNotNull(viewModel.saved.value)
    }

    @Test
    fun anUnplayedGameSavedByAnEarlierVersionIsNotOffered() {
        SavedGameStore(prefs).save(SavedGame(Game(Position.START), Disc.BLACK, 13, resultRecorded = false))
        viewModel = createViewModel()
        assertNull(viewModel.saved.value)
    }

    @Test
    fun finishedGameClearsTheSave() {
        viewModel.startFromPosition(Position(oneMoveLeftBlack, oneMoveLeftWhite, Disc.BLACK), Disc.BLACK)
        viewModel.onCellTapped(0)
        assertNull(viewModel.saved.value)
    }

    @Test
    fun hintHighlightsALegalMoveAndClearsWhenPlaying() {
        viewModel.startNewGame()
        viewModel.requestHint()
        val hint = session.hint
        assertNotNull(hint)
        assertTrue(session.game.position.isLegal(hint!!))

        viewModel.onCellTapped(d3)
        assertNull(session.hint)
    }

    @Test
    fun editorRejectsADeadPositionAndStartsAValidOne() {
        viewModel.editorSetBrush(Brush.EMPTY); for (square in listOf(27, 28, 35, 36)) viewModel.editorPaint(square)
        viewModel.editorStart()
        assertNotNull(viewModel.editor.value.error)
        assertTrue(viewModel.state.value is AppState.OutOfGame)

        viewModel.editorReset()
        viewModel.editorStart()
        assertTrue(viewModel.state.value is AppState.InGame)
        assertEquals(Position.START, session.game.start)
    }

    @Test
    fun restartReturnsToACustomStart() {
        val custom = Position.START.play(d3).pass()
        viewModel.startFromPosition(custom, Disc.BLACK)
        viewModel.onCellTapped(custom.legalSquares().first())

        viewModel.restart()

        assertEquals(custom, session.game.position)
    }
}
