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
import app.offlineothello.engine.EngineSpeed
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.OpeningBook
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.ReferencePhone
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Thinking on the player's turn, against an engine that answers at once unless held on its gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PonderTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private var clock = 1_000_000L

    // Forty empty squares, Black to move with eight moves along the sixth rank, and White always able to reply.
    private val midgame = Position(0xFFL shl 16, (0xFFL shl 24) or (0xFFL shl 32), Disc.BLACK)
    private val replies = midgame.legalSquares()

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("ponder-test", Context.MODE_PRIVATE)
        engine = FakeEngine()
    }

    /** A phone [share] times as fast as the reference phone, measured on every thread count. */
    private fun speedOf(share: Double) = EngineSpeed().apply {
        for (threads in 1..6) {
            val nodes = (ReferencePhone.nodesPerMs(threads) * share * 1_000).toLong()
            record(SearchLimits(1, threads, 20, 1_000L), status(nodes = nodes, timeMs = 1_000L))
        }
    }

    private fun status(nodes: Long = 1_000L, timeMs: Long = 1L, line: List<Int> = emptyList()) = SearchStatus(
        running = false,
        depth = 12,
        confidence = 87,
        score = 2,
        move = line.firstOrNull(),
        nodes = nodes,
        timeMs = timeMs,
        empties = 39,
        threads = 6,
        hashBits = 23,
        targetDepth = 28,
        targetConfidence = 73,
        line = line,
    )

    private fun start(settings: Settings = Settings(), share: Double = 1.0, book: OpeningBook? = null) {
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(settings.copy(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, playAs = PlayAs.BLACK))
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            now = { clock },
            openingBook = book,
            speed = speedOf(share),
        )
    }

    private val insane = Settings(difficultyStop = 30, showDiagnostics = true)

    private fun searchesOf(position: Position) = engine.requests.count { it.first == position }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun everyReplyIsSearchedAheadAndTheEnginesMoveThenComesWithoutASearch() {
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertEquals(replies.map { midgame.play(it) }, engine.requests.map { it.first })
        assertTrue(engine.requests.all { it.second == Difficulties.forStop(30).limits() })
        assertFalse(session.pondering)

        val reply = replies[2]
        viewModel.onCellTapped(reply)
        assertEquals(1, searchesOf(midgame.play(reply)))
        assertEquals(midgame.play(reply).legalSquares().first(), session.game.history[1].square)
        assertEquals(MoveSource.PONDERED, session.engineReport?.source)
        assertEquals("Found while you were thinking", diagnosticRows(session.engineReport!!).toMap()["Method"])
    }

    @Test
    fun aSearchStillRunningWhenThePlayerMovesIntoItIsKeptAndUsed() {
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(session.pondering)
        val first = midgame.play(replies.first())
        assertEquals(listOf(first), engine.requests.map { it.first })
        val stops = engine.stopCalls

        viewModel.onCellTapped(replies.first())
        assertEquals(Phase.AI_THINKING, session.phase)
        assertFalse(session.pondering)
        assertEquals("the search is not stopped", stops, engine.stopCalls)

        engine.gate = null
        gate.complete(Unit)
        idle()
        assertEquals(1, searchesOf(first))
        assertEquals(2, session.game.history.size)
        assertEquals(MoveSource.PONDER_CONTINUED, session.engineReport?.source)
        assertEquals("Started while you were thinking", diagnosticRows(session.engineReport!!).toMap()["Method"])
    }

    @Test
    fun anotherReplyStopsThePonderingAndTheEngineSearchesItself() {
        val gate = CompletableDeferred<Unit>()
        engine.gate = gate
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        val other = replies.last()
        val stops = engine.stopCalls

        viewModel.onCellTapped(other)
        assertTrue(engine.stopCalls > stops)
        engine.gate = null
        gate.complete(Unit)
        idle()
        assertEquals(1, searchesOf(midgame.play(other)))
        assertEquals(2, session.game.history.size)
        assertEquals(MoveSource.SEARCH, session.engineReport?.source)
    }

    private fun pondersAt(stop: Int, share: Double): Boolean {
        engine = FakeEngine()
        start(Settings(difficultyStop = stop), share)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        return engine.requests.isNotEmpty()
    }

    @Test
    fun onlyMovesExpectedToTakeOverThreeSecondsOnThisPhoneArePonderedFor() {
        // On the reference phone stop 28's longest move is exactly three seconds.
        assertFalse(pondersAt(stop = 28, share = 1.0))
        assertTrue(pondersAt(stop = 29, share = 1.0))
        assertTrue(pondersAt(stop = 30, share = 1.0))
        // Twice as fast, stop 29's six seconds become three.
        assertFalse(pondersAt(stop = 29, share = 2.0))
        assertTrue(pondersAt(stop = 30, share = 2.0))
        // Four times slower, stop 28's three seconds become twelve.
        assertTrue(pondersAt(stop = 28, share = 0.25))
        // The easy levels never search long, however slow the phone.
        assertFalse(pondersAt(stop = 10, share = 0.1))
    }

    @Test
    fun theThreeSecondRuleFollowsTheSpeedThePhoneShows() {
        val speed = EngineSpeed()
        val twoThreads = Difficulties.forStop(29).limits()
        // Unmeasured, a phone is taken to be half as fast as the reference phone.
        assertEquals(12_000L, speed.expectedMs(twoThreads))
        speed.record(twoThreads, status(nodes = ReferencePhone.nodesPerMs(2) * 6_000L, timeMs = 1_000L))
        assertEquals(1_000L, speed.expectedMs(twoThreads))
        // A search too short to time well is not counted.
        speed.record(twoThreads, status(nodes = 1L, timeMs = 10L))
        assertEquals(1_000L, speed.expectedMs(twoThreads))
    }

    @Test
    fun batterySaverStopsThinkingOnYourTurnMidTurnAndTurningItOffResumes() {
        start(insane)
        viewModel.onBatterySaverChanged(true)
        assertTrue(engine.batterySaverOn)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(engine.requests.isEmpty())

        engine.gate = CompletableDeferred()
        viewModel.onBatterySaverChanged(false)
        assertFalse(engine.batterySaverOn)
        assertTrue(session.pondering)
        val stops = engine.stopCalls
        viewModel.onBatterySaverChanged(true)
        assertFalse(session.pondering)
        assertTrue(engine.stopCalls > stops)
    }

    @Test
    fun aHardcoreGameStillPondersButShowsNoDiagnostics() {
        start(insane.copy(hardcore = true))
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(session.hardcore)
        assertEquals(replies.size, engine.requests.size)
        viewModel.onCellTapped(replies.first())
        assertEquals(1, searchesOf(midgame.play(replies.first())))
        assertNull(session.engineReport)
    }

    @Test
    fun goingToTheBackgroundStopsItAndComingBackCarriesOn() {
        engine.gate = CompletableDeferred()
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(session.pondering)
        val stops = engine.stopCalls

        viewModel.onAppBackground()
        assertFalse(session.pondering)
        assertTrue(engine.stopCalls > stops)

        engine.gate = null
        viewModel.onAppForeground()
        assertFalse(session.pondering)
        assertEquals(2, searchesOf(midgame.play(replies.first())))
        assertEquals(replies.size + 1, engine.requests.size)
    }

    @Test
    fun undoRestartAndALevelChangeStopIt() {
        val actions = listOf<() -> Unit>({ viewModel.restart() }, { viewModel.changeDifficulty(29) }, { viewModel.exitToMenu() })
        for (action in actions) {
            engine = FakeEngine()
            engine.gate = CompletableDeferred()
            start(insane)
            viewModel.startFromPosition(midgame, Disc.BLACK)
            assertTrue(session.pondering)
            val stops = engine.stopCalls
            action()
            assertTrue(engine.stopCalls > stops)
        }

        engine = FakeEngine()
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        viewModel.onCellTapped(replies.first())
        engine.gate = CompletableDeferred()
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        val stops = engine.stopCalls
        viewModel.undo()
        assertTrue(engine.stopCalls > stops)
    }

    @Test
    fun aHintGoesFirstAndPonderingPicksUpAfterwards() {
        engine.gate = CompletableDeferred()
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(session.pondering)
        val stops = engine.stopCalls

        engine.gate = null
        viewModel.requestHint()
        assertTrue(engine.stopCalls > stops)
        assertTrue(midgame.isLegal(session.hint!!))
        assertFalse(session.pondering)
        assertTrue("every reply was searched after the hint", replies.all { searchesOf(midgame.play(it)) >= 1 })
    }

    @Test
    fun theRepliesAreSearchedInTheOrderOfTheMoveScores() {
        engine.scores = { position -> position.legalSquares().reversed().mapIndexed { index, square -> RankedMove(square, 20 - index) } }
        start(insane.copy(showMoveScores = true))
        viewModel.startFromPosition(midgame, Disc.BLACK)
        // Mirror-image moves share a score, so the order is the one the scores are shown in.
        val shown = session.moveScores!!.map { it.square }
        assertEquals(replies.last(), shown.first())
        assertEquals(shown.map { midgame.play(it) }, engine.requests.map { it.first })
    }

    @Test
    fun theReplyTheEnginesLineExpectsIsSearchedFirst() {
        // White to move, so the engine plays first and its line predicts Black's reply.
        val whiteFirst = midgame.copy(sideToMove = Disc.WHITE)
        val engineMove = whiteFirst.legalSquares().first()
        val expected = whiteFirst.play(engineMove).legalSquares().last()
        engine.status = status(line = listOf(engineMove, expected))
        start(insane)
        viewModel.startFromPosition(whiteFirst, Disc.BLACK)
        val turn = whiteFirst.play(engineMove)
        assertEquals(turn, session.game.position)
        assertEquals(turn.play(expected), engine.requests[1].first)
    }

    @Test
    fun itStopsAfterFourOfTheEnginesLongestMoves() {
        engine.answer = { position ->
            clock += Difficulties.forStop(30).referenceMs
            position.legalSquares().first()
        }
        start(insane)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertEquals(4, engine.requests.size)
        assertFalse(session.pondering)
    }

    @Test
    fun theHelperSearchesTakeTheEnginesThreadsAndHashWhileItPonders() {
        engine.gate = null
        start(insane.copy(showMoveScores = true, learningMode = true))
        viewModel.startFromPosition(midgame, Disc.BLACK)
        val own = Difficulties.forStop(30).limits()
        assertEquals(own.threads, engine.scoreRequests.last().threads)
        assertEquals(own.hashBits, engine.scoreRequests.last().hashBits)

        engine = FakeEngine()
        // A level that never thinks on the player's turn keeps the usual limits.
        start(insane.copy(showMoveScores = true, difficultyStop = 20))
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertEquals(Difficulties.scoreLimits(39), engine.scoreRequests.last())
    }

    @Test
    fun noPonderingWhenTheBookWillAnswer() {
        val book = object : OpeningBook {
            override fun moves(position: Position): List<RankedMove>? =
                if (position.sideToMove == Disc.WHITE) listOf(RankedMove(position.legalSquares().last(), 1)) else null
        }
        start(insane, book = book)
        viewModel.startFromPosition(midgame, Disc.BLACK)
        assertTrue(engine.requests.isEmpty())
        viewModel.onCellTapped(replies.first())
        val after = midgame.play(replies.first())
        assertEquals(after.legalSquares().last(), session.game.history[1].square)
        assertEquals(MoveSource.BOOK, session.engineReport?.source)
        val rows = diagnosticRows(session.engineReport!!).toMap()
        assertEquals("Opening book", rows["Method"])
        assertEquals("${Squares.name(after.legalSquares().last()).uppercase()} · book +1", rows["Best"])
    }
}
