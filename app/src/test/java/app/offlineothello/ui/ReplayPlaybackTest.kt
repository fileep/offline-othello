package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameReview
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class ReplayPlaybackTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session
    private val review: GameReview get() = (viewModel.state.value as AppState.InReview).review

    private val normal = ReplaySpeed.NORMAL.intervalMs
    private val fastest = ReplaySpeed.QUADRUPLE.intervalMs

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("replay-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        engine = FakeEngine()
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    /** Five moves each, then a resignation, so the review has ten plies to play through. The clock then stops. */
    private fun openReview(animationSpeed: AnimationSpeed = AnimationSpeed.INSTANT) {
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(5) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().first()) }
            rule.waitForIdle()
        }
        rule.runOnIdle {
            viewModel.resign()
            viewModel.reviewFinishedGame()
            viewModel.updateSettings { it.copy(animationSpeed = animationSpeed) }
        }
        rule.waitForIdle()
        assertEquals(10, review.plyCount)
        assertEquals(0, review.cursor)
        rule.mainClock.autoAdvance = false
    }

    /** Compose passes a state change on through the main looper, then draws it on the next frame. */
    private fun nextFrame() {
        shadowOf(Looper.getMainLooper()).idle()
        rule.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        nextFrame()
    }

    private fun advance(ms: Long) {
        rule.mainClock.advanceTimeBy(ms)
        nextFrame()
    }

    private fun assertPlayButton(description: String) {
        nextFrame()
        rule.onNodeWithTag("review_play").assertContentDescriptionEquals(description)
    }

    @Test
    fun playStepsAtOnceThenOnceAnInterval() {
        openReview()
        click("review_play")
        assertEquals(1, review.cursor)
        assertPlayButton("Pause")

        advance(normal - 100)
        assertEquals(1, review.cursor)
        advance(200)
        assertEquals(2, review.cursor)
        advance(normal)
        assertEquals(3, review.cursor)
    }

    @Test
    fun pauseStopsThePlayback() {
        openReview()
        click("review_play")
        advance(normal + 100)
        assertEquals(2, review.cursor)

        click("review_play")
        assertPlayButton("Play")
        advance(normal * 5)
        assertEquals(2, review.cursor)
    }

    @Test
    fun theSpeedButtonCyclesAndSetsTheInterval() {
        openReview()
        rule.onNodeWithTag("review_speed").assertTextEquals("1×")
        rule.onNodeWithTag("review_speed").assertContentDescriptionEquals("Replay speed: normal")
        click("review_speed")
        click("review_speed")
        rule.onNodeWithTag("review_speed").assertTextEquals("4×")

        click("review_play")
        advance(fastest * 3 + 100)
        assertEquals(4, review.cursor)

        click("review_speed")
        rule.onNodeWithTag("review_speed").assertTextEquals("0.25×")
        rule.onNodeWithTag("review_speed").assertContentDescriptionEquals("Replay speed: quarter")
        advance(ReplaySpeed.QUARTER.intervalMs - 200)
        assertEquals(4, review.cursor)
        advance(400)
        assertEquals(5, review.cursor)

        click("review_speed")
        rule.onNodeWithTag("review_speed").assertTextEquals("0.5×")
        advance(ReplaySpeed.HALF.intervalMs - 200)
        assertEquals(5, review.cursor)
        advance(400)
        assertEquals(6, review.cursor)

        click("review_speed")
        rule.onNodeWithTag("review_speed").assertTextEquals("1×")
    }

    @Test
    fun playbackStopsAtTheEndAndPlayThenStartsOver() {
        openReview()
        click("review_speed")
        click("review_speed")
        click("review_play")
        advance(fastest * review.plyCount + 500)
        assertTrue(review.isAtEnd)
        assertPlayButton("Play")

        click("review_play")
        assertEquals(0, review.cursor)
        assertPlayButton("Pause")
        advance(fastest + 100)
        assertEquals(1, review.cursor)
    }

    @Test
    fun manualNavigationPausesThePlayback() {
        openReview()
        click("review_play")
        advance(normal + 100)
        assertEquals(2, review.cursor)

        click("review_back")
        assertEquals(1, review.cursor)
        assertPlayButton("Play")
        advance(normal * 3)
        assertEquals(1, review.cursor)

        click("review_play")
        assertEquals(2, review.cursor)
        click("move_5")
        assertEquals(5, review.cursor)
        assertPlayButton("Play")
        advance(normal * 3)
        assertEquals(5, review.cursor)

        click("review_play")
        click("review_forward")
        assertEquals(7, review.cursor)
        assertPlayButton("Play")
        advance(normal * 3)
        assertEquals(7, review.cursor)
    }

    @Test
    fun nextMistakeJumpsToThePlayersNextErrorAndPausesPlayback() {
        // Every move loses eight discs, but only the player's, Black's, count as mistakes.
        engine.review = { position, square -> MoveReview(position.legalSquares().firstOrNull { it != square } ?: square, 4, -4) }
        openReview()
        click("review_play")
        advance(normal + 100)
        assertEquals(2, review.cursor)

        click("review_next_error")
        assertEquals(4, review.cursor)
        assertEquals(Disc.BLACK, review.currentPly!!.mover)
        assertPlayButton("Play")
        advance(normal * 3)
        assertEquals(4, review.cursor)

        click("review_previous_error")
        assertEquals(2, review.cursor)
        click("review_last")
        rule.onNodeWithTag("review_next_error").assertIsNotEnabled()
        rule.onNodeWithTag("review_previous_error").assertIsEnabled()
    }

    @Test
    fun theSlowestFlipStillLetsTheFastestReplayKeepTime() {
        openReview(AnimationSpeed.VERY_SLOW)
        click("review_speed")
        click("review_speed")
        click("review_play")
        advance(fastest * 3 + 100)
        assertEquals(4, review.cursor)
    }

    @Test
    fun aFlipIsShortenedToFitTheInterval() {
        // Black's h1 turns the six white discs from b1 to g1, the longest a flip can take.
        val white = (1..6).fold(0L) { bits, file -> bits or Squares.bit(file) }
        val ply = Game(Position(Squares.bit(0), white, Disc.BLACK)).play(7).history.single()
        val budget = ReplaySpeed.QUADRUPLE.flipBudgetMs
        for (speed in AnimationSpeed.entries.filter { it.animates }) {
            val flip = replayFlip(ply, 1L, speed, budget)
            assertNotNull(speed.label, flip)
            assertTrue("${speed.label} takes ${flip!!.totalMs} ms", flip.totalMs <= budget)
        }
        assertNull(replayFlip(ply, 1L, AnimationSpeed.INSTANT, budget))
        val slow = replayFlip(ply, 1L, AnimationSpeed.NORMAL, ReplaySpeed.HALF.flipBudgetMs)!!
        assertEquals(AnimationSpeed.NORMAL.flipMs, slow.flipMs)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-hdpi", fontScale = 2f)
    fun controlsFitANarrowPhoneAtTheLargestText() {
        openReview()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("review_explore").assertIsDisplayed()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        save("review-large-text-paused")
        click("review_speed")
        click("review_speed")
        click("review_speed")
        click("review_play")
        assertPlayButton("Pause")
        save("review-large-text-playing")
    }

    private fun save(name: String) {
        advance(500)
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens/replay").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
