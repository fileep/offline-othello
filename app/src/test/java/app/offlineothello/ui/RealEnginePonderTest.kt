package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.AssetOpeningBook
import app.offlineothello.engine.ExactSolver
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.OpeningBook
import app.offlineothello.engine.WasmEngine
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import java.time.Duration
import kotlin.random.Random
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Thinking on the player's turn, remembered solves and the opening book, driven through the real
 * view model against the real engine built to WebAssembly. Skipped if the engine is not built.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealEnginePonderTest {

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

        const val TIMEOUT_MS = 300_000L
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: WasmEngine
    private lateinit var viewModel: AppViewModel

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    private fun empties(position: Position) = Squares.COUNT - position.blackCount - position.whiteCount

    @Before
    fun setUp() {
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run these", shared != null)
        engine = shared!!
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("real-engine-ponder-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    /** The engine cannot be stopped part way, so a game left pondering is stopped here before the next test. */
    @After
    fun tearDown() {
        if (::viewModel.isInitialized) viewModel.onAppBackground()
    }

    private fun createViewModel(settings: Settings, book: OpeningBook? = null, thinkAhead: Boolean = true) {
        SettingsStore(prefs).save(
            settings.copy(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 30, showDiagnostics = true),
        )
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(11),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            openingBook = book,
            thinkAhead = thinkAhead,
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

    /** The player's turn with nothing left running, or the end of the game. */
    private fun settleTurn() = settle("the player's turn") {
        val s = session
        s.phase == Phase.GAME_OVER || (s.phase == Phase.HUMAN_TURN && !s.scoringMoves && !s.pondering)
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

    private fun assertPerfect(position: Position, move: Int) {
        val exact = ExactSolver.moveScores(position)
        assertEquals("a perfect move in $position", exact.values.max(), exact.getValue(move))
    }

    @Test
    fun anExactSolveIsReusedWhenThePlayerFollowsItsLine() {
        createViewModel(Settings(playAs = PlayAs.WHITE), thinkAhead = false)
        for (seed in 1..20) {
            val position = randomPosition(seed, targetEmpties = 12, side = Disc.BLACK)
            viewModel.startFromPosition(position, Disc.WHITE)
            settleTurn()
            val status = session.engineReport?.status ?: continue
            val line = status.line
            if (!status.isExactSolve || line.size < 3 || line[1] == Squares.PASS || line[2] == Squares.PASS) continue
            assertEquals(MoveSource.SEARCH, session.engineReport?.source)

            val followed = session.game.position.play(line[1])
            // A forced reply is played without looking anything up.
            if (followed.legalSquares().size < 2) continue
            viewModel.onCellTapped(line[1])
            settleTurn()
            assertFalse("no second search", followed in engine.searched)
            val reply = session.game.history.last { it.mover == Disc.BLACK && !it.isPass }
            assertEquals(followed, reply.before)
            assertEquals(line[2], reply.square)
            assertPerfect(reply.before, reply.square)
            val report = session.engineReport!!
            assertEquals(MoveSource.SOLVED_EARLIER, report.source)
            val rows = diagnosticRows(report).toMap()
            assertEquals("Endgame solve reused from an earlier move (perfect play)", rows["Method"])
            assertEquals("All ${empties(reply.before)} remaining moves", rows["Depth"])
            return
        }
        fail("no position left a line for the player to follow")
    }

    @Test
    fun aReplySearchedOnThePlayersTurnIsAnsweredWithoutAnotherSearch() {
        // A phone that has not been timed counts as slow, so even these small endgames are pondered.
        createViewModel(Settings(playAs = PlayAs.WHITE))
        val position = randomPosition(seed = 4, targetEmpties = 14, side = Disc.WHITE)
        viewModel.startFromPosition(position, Disc.WHITE)
        val before = engine.searched.size
        settleTurn()
        val pondered = engine.searched.drop(before)
        // A forced reply needs no search, so it is not pondered.
        val engineMoves = position.legalSquares().map { position.play(it) }.filter { it.legalSquares().size > 1 }
        for (move in engineMoves) assertEquals("pondered once: $move", 1, pondered.count { it == move })

        val reply = position.legalSquares().first { position.play(it).legalSquares().size > 1 }
        val after = position.play(reply)
        viewModel.onCellTapped(reply)
        settleTurn()
        assertEquals("searched once, on the player's turn", 1, engine.searched.count { it == after })
        val played = session.game.history[1]
        assertEquals(after, played.before)
        assertPerfect(after, played.square)
        assertEquals(MoveSource.PONDERED, session.engineReport?.source)
        assertEquals("Found while you were thinking (perfect play)", diagnosticRows(session.engineReport!!).toMap()["Method"])
    }

    @Test
    fun theOpeningBookAnswersTheFirstMovesWithoutSearchingThem() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/${AssetOpeningBook.ASSET}") }
            .firstOrNull { it.exists() }
        assumeTrue("The opening book asset is missing", file != null)
        val book = file!!.inputStream().use { AssetOpeningBook.read(it) }
        // Thinking on the replies that leave the book would take minutes here; PonderTest covers it.
        createViewModel(Settings(playAs = PlayAs.WHITE), book, thinkAhead = false)
        val before = engine.searched.size
        viewModel.startNewGame()
        settleTurn()
        repeat(3) {
            val report = session.engineReport!!
            assertEquals(MoveSource.BOOK, report.source)
            val rows = diagnosticRows(report).toMap()
            assertEquals("Opening book", rows["Method"])
            assertTrue(rows["Best"]!!.contains(" · book "))
            assertFalse(rows.containsKey("Depth"))
            // The player keeps to the book too, so the engine's next position is in it.
            viewModel.onCellTapped(book.moves(session.game.position)!!.first().square)
            settleTurn()
        }
        assertTrue("no search inside the book", engine.searched.drop(before).isEmpty())
    }
}
