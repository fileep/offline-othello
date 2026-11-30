package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveEngine
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.WasmEngine
import app.offlineothello.engine.withSymmetricMovesEqual
import app.offlineothello.game.Disc
import app.offlineothello.game.GameReview
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import java.time.Duration
import kotlin.random.Random
import org.junit.AfterClass
import org.junit.Assert.assertEquals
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
 * Moves that lead to mirror images of one position must always be scored alike. The engine on its
 * own scores the four opening moves D3 -1, C4 -1, F5 0 and E6 0 at the app's analysis depth.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SymmetricAnalysisTest {

    companion object {
        private var wasm: WasmEngine? = null

        @JvmStatic
        @BeforeClass
        fun startEngine() {
            wasm = WasmEngine.startOrNull()
        }

        @JvmStatic
        @AfterClass
        fun stopEngine() {
            wasm?.close()
        }

        private const val D3 = 19
        private const val C4 = 26
        private const val F5 = 37
        private const val E6 = 44
        private val OPENING_MOVES = listOf(D3, C4, F5, E6)
        private const val TIMEOUT_MS = 120_000L
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("symmetric-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun createViewModel(engine: MoveEngine, settings: Settings = Settings(playAs = PlayAs.BLACK)) {
        SettingsStore(prefs).save(settings.copy(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13))
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(3),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
    }

    /** Behaves like the real engine at the start: D3 and C4 one disc worse than their mirror images. */
    private fun lopsidedEngine() = FakeEngine().apply {
        scores = { position ->
            if (position == Position.START) {
                listOf(RankedMove(D3, -1), RankedMove(F5, 0), RankedMove(C4, -1), RankedMove(E6, 0))
            } else {
                position.legalSquares().map { RankedMove(it, 0) }
            }
        }
        review = { position, square ->
            if (position == Position.START) MoveReview(D3, -1, if (square == D3 || square == C4) -1 else -9) else MoveReview(square, 0, 0)
        }
    }

    private fun analyseStart() {
        viewModel.editorReset()
        viewModel.editorStart()
    }

    @Test
    fun theOpeningMovesShowOneScoreOnTheAnalysisBoard() {
        createViewModel(lopsidedEngine())
        analyseStart()
        assertEquals(setOf(0), session.moveScores!!.map { it.score }.toSet())
        assertEquals(0, session.evaluation)
    }

    @Test
    fun learningModeNeverWarnsAboutAMirrorImageOfTheBestMove() {
        createViewModel(lopsidedEngine(), Settings(playAs = PlayAs.BLACK, learningMode = true))
        viewModel.startNewGame()
        viewModel.onCellTapped(F5)
        assertNull(session.blunder)
        assertEquals(2, session.game.history.size)
    }

    @Test
    fun aGameReviewRatesEveryOpeningMoveAsBest() {
        val engine = lopsidedEngine()
        createViewModel(engine)
        for (opening in OPENING_MOVES) {
            viewModel.startFromPosition(Position.START, Disc.BLACK)
            viewModel.onCellTapped(opening)
            viewModel.resign()
            viewModel.reviewFinishedGame()
            val first = review.assessments.getValue(0)
            assertEquals("${opening} lost ${first.discsLost}", 0, first.discsLost)
            assertEquals(MoveQuality.BEST, first.quality)
            viewModel.exitReview()
        }
    }

    @Test
    fun aReviewKeepsTheBetterScoreForBothMirrorImages() {
        val equal = MoveReview(D3, -1, 0).withSymmetricMovesEqual(Position.START, F5)
        assertEquals(MoveReview(D3, 0, 0), equal)
        // A move that is not a mirror image keeps its own score.
        val position = Position.START.play(D3)
        val moves = position.legalSquares()
        val lopsided = MoveReview(moves[0], 4, -2)
        assertEquals(lopsided, lopsided.withSymmetricMovesEqual(position, moves[1]))
    }

    @Test
    fun theRealEngineScoresMirrorImagesAlikeEverywhere() {
        val engine = wasm
        assumeTrue("Build tools/wasm-engine/engine.wasm and install Node to run this", engine != null)
        createViewModel(engine!!, Settings(playAs = PlayAs.BLACK, learningMode = true))

        analyseStart()
        settle("opening scores") { session.moveScores != null }
        assertEquals(OPENING_MOVES.toSet(), session.moveScores!!.map { it.square }.toSet())
        assertEquals(1, session.moveScores!!.map { it.score }.toSet().size)
        viewModel.exitToMenu()

        // A game opened with each move: the review must rate all four alike, whichever the engine prefers.
        val lost = OPENING_MOVES.map { opening ->
            viewModel.startFromPosition(Position.START, Disc.BLACK)
            viewModel.onCellTapped(opening)
            settle("the learning check of $opening") { session.blunder != null || session.game.history.size >= 2 }
            assertNull(session.blunder)
            viewModel.resign()
            viewModel.reviewFinishedGame()
            settle("the review of $opening") { review.assessments.containsKey(0) }
            val first = review.assessments.getValue(0)
            viewModel.exitReview()
            first.discsLost
        }
        assertEquals("discs lost by D3, C4, F5, E6: $lost", listOf(0, 0, 0, 0), lost)
    }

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
}
