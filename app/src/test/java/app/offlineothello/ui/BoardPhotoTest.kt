package app.offlineothello.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings as SystemSettings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.Appearance
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.OfflineOthelloTheme
import app.offlineothello.ui.theme.palette
import app.offlineothello.vision.BoardRecognizer
import app.offlineothello.vision.PhotoPoint
import app.offlineothello.vision.ScreenSurface
import app.offlineothello.vision.Shot
import app.offlineothello.vision.clutter
import app.offlineothello.vision.linear
import app.offlineothello.vision.photograph
import app.offlineothello.vision.photographBoard
import app.offlineothello.vision.photographNothing
import app.offlineothello.vision.physical
import app.offlineothello.vision.randomPosition
import app.offlineothello.vision.savePhoto
import app.offlineothello.vision.unsureBoard
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reads boards from the app's own game screen in every theme, as screenshots and as photos of
 * a phone showing them, and draws the photo screen to `app/build/screens`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class BoardPhotoTest {

    @get:Rule
    val rule = createComposeRule()

    private fun viewModel(appearance: Appearance = Appearance.DARK): AppViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("photo-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            // Plain discs, whatever the date: December's snowflakes keep a tilted photo of the Dusk board from being read.
            Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, appearance = appearance),
        )
        return AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
    }

    @Test
    fun readsTheAppsOwnScreens() {
        val viewModel = viewModel()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        val table = StringBuilder()
        val cases = BoardTheme.entries.map { it to Appearance.DARK } + (BoardTheme.FRUIT to Appearance.LIGHT)
        for ((index, case) in cases.withIndex()) {
            val (theme, appearance) = case
            rule.runOnIdle {
                viewModel.updateSettings { it.copy(boardTheme = theme, appearance = appearance) }
                viewModel.startTwoPlayerGame()
            }
            // A two-player game, so no engine moves while the position is set up.
            val random = Random(index + 3)
            // Mid-game boards, with some empty squares: a nearly full board shows too little of its own color.
            repeat(18 + 6 * (index % 5)) {
                rule.runOnIdle {
                    val position = (viewModel.state.value as AppState.InGame).session.game.position
                    val moves = position.legalSquares()
                    if (moves.isNotEmpty()) viewModel.onCellTapped(moves[random.nextInt(moves.size)])
                }
                rule.waitForIdle()
            }
            val truth = rule.runOnIdle { (viewModel.state.value as AppState.InGame).session.game.position }
            val screen = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            val corners = boardCorners()
            val name = "${theme.name.lowercase().replace('_', '-')}-${appearance.name.lowercase()}"

            // As a screenshot chosen from the phone's photos, which the app shrinks first.
            val shrink = PHOTO_SIDE.toFloat() / maxOf(screen.width, screen.height)
            val small = Bitmap.createScaledBitmap(screen, (screen.width * shrink).roundToInt(), (screen.height * shrink).roundToInt(), true)
            val smallPixels = small.pixels()
            val flat = BoardRecognizer.recognize(smallPixels, small.width, small.height)
            val flatRight = correct(flat?.squares?.map { it.ordinal }, truth)
            savePhoto(File("build/vision/app-$name.png"), smallPixels, small.width, small.height, flat?.corners, corners.map { PhotoPoint(it.x * shrink, it.y * shrink) })

            // As a photo of a phone showing the game, at an angle, with its pixels and a color cast.
            val pixels = screen.pixels()
            val surface = ScreenSurface(screen.width, screen.height, bezel = 50.0, subpixels = true) { x, y, out ->
                val p = pixels[y.toInt().coerceIn(0, screen.height - 1) * screen.width + x.toInt().coerceIn(0, screen.width - 1)]
                linear(p).copyInto(out)
            }
            val shot = Shot(
                width = 750, height = 1000, tiltX = 14.0, tiltY = -6.0, roll = 2.0, coverage = 0.6, blur = 1.0, noise = 3.0,
                cast = doubleArrayOf(0.9, 1.0, 1.15), samples = 4, seed = index,
            )
            val boardInScreen = DoubleArray(8) { if (it % 2 == 0) corners[it / 2].x.toDouble() else corners[it / 2].y.toDouble() }
            val photo = photograph(surface, boardInScreen, doubleArrayOf(-50.0, -50.0, screen.width + 50.0, screen.height + 50.0), shot, clutter(750, 1000, 40 + index))
            val read = BoardRecognizer.recognize(photo.pixels, photo.width, photo.height)
            val photoRight = correct(read?.squares?.map { it.ordinal }, truth)
            savePhoto(File("build/vision/app-$name-photographed.png"), photo.pixels, photo.width, photo.height, read?.corners, photo.corners)

            if (flatRight < 64 || photoRight < 64) {
                fun outlines(p: IntArray, w: Int, h: Int) = app.offlineothello.vision.BoardFinder(p, w, h).find().joinToString("\n") {
                    "  ${it.corners.toList().map { c -> c.roundToInt() }} score ${it.score} grid ${it.gridRatio} lines ${it.linesShown} agreement ${it.agreement} discs ${it.fromDiscs}"
                }
                // The photo as it was read, without outlines on it, to look into the misread.
                savePhoto(File("build/vision/app-$name-photographed-raw.png"), photo.pixels, photo.width, photo.height, null, null)
                // When a board misreads, the outlines found say whether the outline or the reading was wrong.
                File("build/vision/app-$name-outlines.txt").writeText(
                    "screenshot, true corners ${corners.map { PhotoPoint(it.x * shrink, it.y * shrink) }}\n${outlines(smallPixels, small.width, small.height)}\n" +
                        "photo, true corners ${photo.corners}\n${outlines(photo.pixels, photo.width, photo.height)}\n",
                )
            }
            table.appendLine(String.format("%-28s screenshot %2d/64   photo of the screen %2d/64", name, flatRight, photoRight))
        }
        File("build/vision/app-screens.txt").writeText(table.toString())
        println(table)
        for (line in table.lines().filter { it.isNotBlank() }) {
            val (flat, photo) = Regex("(\\d+)/64").findAll(line).map { it.groupValues[1].toInt() }.toList()
            // Boards that still misread go in KNOWN_WEAK while they are being improved; every other board must read almost perfectly.
            if (KNOWN_WEAK.any { line.startsWith(it) }) continue
            assertEquals(line, 64, flat)
            assertTrue(line, photo >= 62)
        }
    }

    /** The board's a1, h1, h8 and a8 corners on screen, from the cells' bounds, in pixels. */
    private fun boardCorners(): List<Offset> {
        fun bounds(square: String) = rule.onNodeWithTag("cell_$square").fetchSemanticsNode().boundsInRoot
        return listOf(bounds("a1").topLeft, bounds("h1").topRight, bounds("h8").bottomRight, bounds("a8").bottomLeft)
    }

    private fun correct(read: List<Int>?, truth: Position): Int {
        if (read == null) return 0
        return (0 until Squares.COUNT).count { square ->
            read[square] == when (truth.discAt(square)) {
                Disc.BLACK -> 1
                Disc.WHITE -> 2
                null -> 0
            }
        }
    }

    private fun Bitmap.pixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    /** A tilted photo of a green board with a known position, already read. */
    private fun readPhoto(moves: Int = 26, board: Boolean = true): Pair<BoardPhotoState, IntArray> {
        val truth = randomPosition(moves, 5)
        val shot = Shot(width = 750, height = 1000, tiltX = 16.0, roll = -3.0, coverage = 0.78, noise = 2.0, seed = 5)
        val photo = if (board) {
            photographBoard(physical(truth, 0xFF1F7A43.toInt(), 0xFF0E1A12.toInt()), shot, clutter(750, 1000, 5))
        } else {
            photographNothing(clutter(750, 1000, 5), shot)
        }
        val bitmap = Bitmap.createBitmap(photo.pixels, photo.width, photo.height, Bitmap.Config.ARGB_8888)
        val state = BoardPhotoState()
        runBlocking { state.show(BoardPhoto.of(bitmap)) }
        return state to truth
    }

    private val shown = mutableStateOf(BoardPhotoState())

    /** Shows [state], setting the content the first time and swapping the state after that. */
    private fun showScreen(state: BoardPhotoState, theme: BoardTheme = BoardTheme.DEEP_TIDE, onUse: (Position) -> Unit = {}) {
        val first = !contentSet
        shown.value = state
        if (!first) return
        contentSet = true
        rule.setContent {
            OfflineOthelloTheme {
                BoardPhotoScreen(shown.value, theme.palette(), onPhotoTaken = {}, onChoosePhoto = {}, onUse = onUse, onClose = {})
            }
        }
    }

    private var contentSet = false

    private fun save(name: String) {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val directory = File("build/screens").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    fun photoScreenOnASmallPhone() {
        val (state, truth) = readPhoto()
        assertTrue(state.found)
        showScreen(state)
        save("photo-found")
        rule.onNodeWithTag("photo_use").assertIsDisplayed()
        rule.onNodeWithTag("photo_counts").assertIsDisplayed()
        assertEquals(truth.toList(), state.reading!!.squares.map { it.ordinal })

        // A corner dragged off the board changes what is read, and shows the magnifier meanwhile.
        val before = state.corners[2]
        rule.onNodeWithTag("photo_corner_2").performTouchInput {
            down(center)
            moveBy(Offset(-60f, -40f))
            moveBy(Offset(-60f, -40f))
        }
        save("photo-dragging")
        rule.onNodeWithTag("photo_corner_2").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        assertNotEquals(before, state.corners[2])
        rule.waitUntil(5_000) { state.reading?.corners == state.corners }
        assertNotEquals(truth.toList(), state.reading!!.squares.map { it.ordinal })
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 2f)
    fun photoScreenWithTheLargestText() {
        val (state, _) = readPhoto()
        showScreen(state, BoardTheme.WALNUT)
        save("photo-found-large-text")
        rule.onNodeWithTag("photo_use").assertIsDisplayed()
        rule.onNodeWithTag("photo_take").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("photo_counts").performScrollTo().assertIsDisplayed()
        save("photo-found-large-text-scrolled")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    fun photoScreenBeforeAPhotoAndWithNoBoard() {
        // The camera first, waiting here for the player to allow it.
        showScreen(BoardPhotoState())
        save("photo-start")
        rule.onNodeWithTag("photo_take").assertIsDisplayed()
        rule.onNodeWithTag("photo_choose").assertIsDisplayed()

        val (state, _) = readPhoto(board = false)
        assertTrue(!state.found)
        assertTrue(!state.guessed)
        showScreen(state)
        save("photo-no-board")
        rule.onNodeWithTag("photo_status").assertTextEquals("No board found. Drag the corners onto it")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    fun aBoardThatCannotBeReadForSureStillGetsItsCornersFound() {
        val photo = unsureBoard(Shot(width = 750, height = 1000, tiltX = 14.0, roll = -2.0, coverage = 0.75, seed = 30))
        val state = BoardPhotoState()
        runBlocking { state.show(BoardPhoto.of(Bitmap.createBitmap(photo.pixels, photo.width, photo.height, Bitmap.Config.ARGB_8888))) }
        assertTrue(!state.found)
        assertTrue(state.guessed)
        val cell = hypot(photo.corners[1].x - photo.corners[0].x, photo.corners[1].y - photo.corners[0].y) / 8f
        for ((placed, truth) in state.corners.zip(photo.corners)) {
            assertTrue("$placed is off from $truth", hypot(placed.x - truth.x, placed.y - truth.y) < 0.3f * cell)
        }
        assertEquals(2, state.reading!!.blackCount)
        assertEquals(2, state.reading!!.whiteCount)
        showScreen(state)
        save("photo-guessed")
        rule.onNodeWithTag("photo_status").assertTextEquals("Check the corners")
        rule.onNodeWithTag("photo_corner_0").assertContentDescriptionEquals("Top left corner of the board outline, drag to move")
    }

    @Test
    fun usingTheBoardPutsItOnTheSetUpScreenWithBlackToMove() {
        val (state, truth) = readPhoto()
        var used: Position? = null
        showScreen(state) { used = it }
        rule.onNodeWithTag("photo_use").performClick()
        val position = checkNotNull(used)
        assertEquals(Disc.BLACK, position.sideToMove)
        assertEquals(truth.toList(), (0 until 64).map { square -> position.discAt(square)?.let { if (it == Disc.BLACK) 1 else 2 } ?: 0 })

        val viewModel = viewModel()
        rule.runOnIdle { viewModel.editorLoad(position) }
        assertEquals(AppState.OutOfGame(MenuScreen.EDITOR), viewModel.state.value)
        assertEquals(position, viewModel.editor.value.position)
    }

    /** A photo of a board for the camera's stand-in to show, as a phone held over the board would. */
    private fun cameraPhoto(): Bitmap {
        val shot = Shot(width = 750, height = 1000, tiltX = 12.0, roll = 2.0, coverage = 0.7, noise = 2.0, seed = 7)
        val photo = photographBoard(physical(randomPosition(30, 7), 0xFF1F7A43.toInt(), 0xFF0E1A12.toInt()), shot, clutter(750, 1000, 7))
        return Bitmap.createBitmap(photo.pixels, photo.width, photo.height, Bitmap.Config.ARGB_8888)
    }

    /** Shows the camera step with camera access [allowed], or refused by the player when asked. */
    private fun showCamera(allowed: Boolean, onTaken: (android.net.Uri) -> Unit = {}) {
        val application = ApplicationProvider.getApplicationContext<Application>()
        if (allowed) shadowOf(application).grantPermissions(Manifest.permission.CAMERA) else shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        val view = cameraPhoto().asImageBitmap()
        val refuse = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    assertTrue("Only camera access is asked for", contract is ActivityResultContracts.RequestPermission)
                    dispatchResult(requestCode, false)
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides refuse,
                LocalCameraView provides { modifier, onReady ->
                    Image(view, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.fillMaxSize())
                    LaunchedEffect(Unit) { onReady(CameraCapture { onSaved -> onSaved(android.net.Uri.parse("file:///cache/photos/board.jpg")) }) }
                },
            ) {
                OfflineOthelloTheme {
                    BoardPhotoScreen(BoardPhotoState(), BoardTheme.DEEP_TIDE.palette(), onPhotoTaken = onTaken, onChoosePhoto = {}, onUse = {}, onClose = {})
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    fun theCameraShowsASquareToFitTheBoardIn() {
        var taken: android.net.Uri? = null
        showCamera(allowed = true) { taken = it }
        save("photo-camera")
        rule.onNodeWithTag("photo_guide").assertIsDisplayed()
        rule.onNodeWithTag("photo_hint").assertTextEquals("Fit the board inside the square")
        rule.onNodeWithTag("photo_choose").assertIsDisplayed()
        rule.onNodeWithTag("photo_take").assertContentDescriptionEquals("Take photo").performClick()
        rule.waitForIdle()
        assertEquals("file:///cache/photos/board.jpg", taken.toString())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 2f)
    fun theCameraWithTheLargestText() {
        showCamera(allowed = true)
        save("photo-camera-large-text")
        rule.onNodeWithTag("photo_take").assertIsDisplayed()
        rule.onNodeWithTag("photo_choose").assertIsDisplayed()
        rule.onNodeWithTag("photo_back").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    fun withCameraAccessRefusedAPhotoCanStillBeUploaded() {
        showCamera(allowed = false)
        rule.waitForIdle()
        save("photo-camera-off")
        rule.onNodeWithTag("photo_camera_notice").assertIsDisplayed()
        rule.onNodeWithTag("photo_guide").assertDoesNotExist()
        rule.onNodeWithTag("photo_take").assertIsNotEnabled()
        rule.onNodeWithTag("photo_choose").assertIsDisplayed().assertIsEnabled()

        // Refused for good, so Allow camera opens the app's settings, where it can be turned on.
        rule.onNodeWithTag("photo_allow").performClick()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package", opened.data?.scheme)
    }

    /** A photo from the camera has its board looked for in the guide square first, and an upload does not. */
    @Test
    fun aCameraPhotoIsReadWithItsGuide() {
        val bitmap = cameraPhoto()
        val camera = BoardPhotoState()
        runBlocking { camera.show(BoardPhoto.of(bitmap), guided = true) }
        assertTrue(camera.found)
        val guide = guideCorners(bitmap.width, bitmap.height)
        assertEquals(GUIDE_SHARE * bitmap.width, guide[1].x - guide[0].x, 0.5f)
        assertEquals(bitmap.height / 2f, (guide[0].y + guide[3].y) / 2f, 0.5f)

        // With nothing like a board in it, the corners start on the guide square rather than nowhere.
        val empty = photographNothing(clutter(750, 1000, 5), Shot(width = 750, height = 1000, seed = 5))
        val nothing = BoardPhotoState()
        runBlocking { nothing.show(BoardPhoto.of(Bitmap.createBitmap(empty.pixels, empty.width, empty.height, Bitmap.Config.ARGB_8888)), guided = true) }
        assertTrue(!nothing.found)
        assertTrue(nothing.guessed)
        assertEquals(guideCorners(empty.width, empty.height), nothing.corners)
    }

    @Test
    fun theButtonOpensAndClosesTheFlow() {
        val viewModel = viewModel()
        rule.setContent { OfflineOthelloTheme { BoardPhotoButton(viewModel) } }
        rule.onNodeWithTag("photo_open").performClick()
        rule.onNodeWithTag("photo_take").assertIsDisplayed()
        rule.onNodeWithTag("photo_choose").assertIsDisplayed()
        rule.onNodeWithTag("photo_back").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("photo_open").assertIsDisplayed()
    }
}

/** Rows of the screen test that may read imperfectly for now; see readsTheAppsOwnScreens. */
private val KNOWN_WEAK = listOf<String>()
