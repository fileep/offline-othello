package app.offlineothello.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.game.Disc
import app.offlineothello.vision.Shot
import app.offlineothello.vision.clutter
import app.offlineothello.vision.photographBoard
import app.offlineothello.vision.physical
import app.offlineothello.vision.randomPosition
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * After a photo's board is put on Game Analysis with Use this board, Back there, on screen or
 * the system's, returns to that photo with its corners and reading as they were left, and the
 * board can be used again from there: for a photo taken in the app's camera, which a stand-in
 * takes here since there is no camera under Robolectric, and for one uploaded.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class BoardPhotoBackTest {

    // An activity of its own, so the test can press the system back button.
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var viewModel: AppViewModel
    private lateinit var photo: Bitmap
    private lateinit var truth: IntArray
    private val chosen = Uri.parse("content://media/picker/0/board")
    private val taken = Uri.parse("file:///cache/photos/board.jpg")

    /** The camera's stand-in: a plain view, ready at once, whose shutter hands over the photo. */
    private val camera: @Composable (Modifier, (CameraCapture?) -> Unit) -> Unit = { modifier, onReady ->
        Box(modifier)
        LaunchedEffect(Unit) { onReady(CameraCapture { onSaved -> onSaved(taken) }) }
    }

    /** Hands the photo picker's result straight back, as the picker would after one is chosen. */
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                assertTrue("Only the photo picker is expected", contract is ActivityResultContracts.PickVisualMedia)
                dispatchResult(requestCode, chosen)
            }
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("photo-back-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        viewModel = AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        // A tilted photo of a green board with a known position, for the picker to hand over.
        truth = randomPosition(24, 9)
        val shot = Shot(width = 750, height = 1000, tiltX = 14.0, roll = 2.0, coverage = 0.75, noise = 2.0, seed = 9)
        val board = photographBoard(physical(truth, 0xFF1F7A43.toInt(), 0xFF0E1A12.toInt()), shot, clutter(750, 1000, 9))
        photo = Bitmap.createBitmap(board.pixels, board.width, board.height, Bitmap.Config.ARGB_8888)
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
    }

    @Test
    fun backFromTheBoardUsedReturnsToItsPhoto() {
        // Read from photo opens the camera, whose shutter takes the photo.
        backReturnsToThePhoto { rule.onNodeWithTag("photo_take").performClick() }
    }

    @Test
    fun backReturnsToAnUploadedPhotoToo() {
        backReturnsToThePhoto { rule.onNodeWithTag("photo_choose").performClick() }
    }

    private fun backReturnsToThePhoto(takeOrUpload: () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides registryOwner,
                LocalCameraView provides camera,
                LocalPhotoDecoder provides { _, uri -> photo.takeIf { uri == chosen || uri == taken } },
            ) { OfflineOthelloRoot(viewModel) }
        }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        rule.onNodeWithTag("photo_open").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photo_guide").assertIsDisplayed()
        takeOrUpload()
        rule.waitUntil(20_000) { listOf("photo_use", "photo_problem").any { rule.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() } }
        rule.onNodeWithTag("photo_problem").assertDoesNotExist()

        // A corner nudged by hand, a little, so the corners kept are the player's and not only the ones found.
        rule.onNodeWithTag("photo_corner_1").performTouchInput {
            down(center)
            moveBy(Offset(-4f, 3f))
            up()
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        val corners = cornerBounds()
        val counts = text("photo_counts")

        rule.onNodeWithTag("photo_use").performClick()
        rule.waitForIdle()
        assertEditorHoldsThePhoto()

        // Back on screen returns to the photo, as it was left.
        rule.onNodeWithTag("back_button").performClick()
        rule.waitForIdle()
        assertPhotoAsLeft(corners, counts)

        // Using it again puts the same board back.
        rule.onNodeWithTag("photo_use").performClick()
        rule.waitForIdle()
        assertEditorHoldsThePhoto()

        // So does the system's Back.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertPhotoAsLeft(corners, counts)
        rule.onNodeWithTag("photo_use").performClick()
        rule.waitForIdle()
        assertEditorHoldsThePhoto()

        // Leaving the photo by its own Back ends the return, so Back in Game Analysis then leaves it.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("photo_back").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photo_screen").assertDoesNotExist()
        assertEquals(AppState.OutOfGame(MenuScreen.EDITOR), viewModel.state.value)
        rule.onNodeWithTag("back_button").performClick()
        rule.waitForIdle()
        assertEquals(AppState.OutOfGame(MenuScreen.MAIN), viewModel.state.value)
    }

    private fun assertEditorHoldsThePhoto() {
        rule.onNodeWithTag("photo_screen").assertDoesNotExist()
        assertEquals(AppState.OutOfGame(MenuScreen.EDITOR), viewModel.state.value)
        val position = viewModel.editor.value.position
        assertEquals(Disc.BLACK, position.sideToMove)
        val read = (0 until 64).map { square -> position.discAt(square)?.let { if (it == Disc.BLACK) 1 else 2 } ?: 0 }
        assertEquals(truth.toList(), read)
    }

    private fun assertPhotoAsLeft(corners: List<Rect>, counts: String) {
        rule.onNodeWithTag("photo_screen").assertIsDisplayed()
        // Still Game Analysis underneath, not the main menu.
        assertEquals(AppState.OutOfGame(MenuScreen.EDITOR), viewModel.state.value)
        assertEquals(counts, text("photo_counts"))
        for ((before, now) in corners.zip(cornerBounds())) {
            assertTrue("$now moved from $before", abs(before.left - now.left) < 0.5f && abs(before.top - now.top) < 0.5f)
        }
    }

    private fun cornerBounds(): List<Rect> = (0 until 4).map { rule.onNodeWithTag("photo_corner_$it").fetchSemanticsNode().boundsInRoot }

    private fun text(tag: String): String =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("")
}
