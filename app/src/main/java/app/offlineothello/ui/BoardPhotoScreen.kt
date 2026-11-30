package app.offlineothello.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.palette
import app.offlineothello.vision.BoardReading
import app.offlineothello.vision.BoardRecognizer
import app.offlineothello.vision.Homography
import app.offlineothello.vision.PhotoPoint
import app.offlineothello.vision.flat
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The photo flow, kept by the screen that opens it rather than by its button, so that once its
 * board is on the set-up board, Back there can bring back the same photo, corners and reading.
 */
@Stable
internal class BoardPhotoFlow(open: MutableState<Boolean>, source: MutableState<String?>, guided: MutableState<Boolean>, used: MutableState<Boolean>) {
    val state = BoardPhotoState()

    /** Whether the flow is showing. */
    var open by open

    /** The photo being read, so it can be opened again if Android closed the app meanwhile. */
    var source by source

    /** Whether that photo was taken in the app's camera, framed in its guide square. */
    var guided by guided

    /** Whether the set-up board holds this photo's board, so Back there returns to the photo. */
    var used by used

    /** Shows the photo again where its corners and reading are checked, as they were left. */
    fun reopen() {
        used = false
        open = true
    }
}

@Composable
internal fun rememberBoardPhotoFlow(): BoardPhotoFlow {
    val open = rememberSaveable { mutableStateOf(false) }
    val source = rememberSaveable { mutableStateOf<String?>(null) }
    val guided = rememberSaveable { mutableStateOf(false) }
    val used = rememberSaveable { mutableStateOf(false) }
    return remember { BoardPhotoFlow(open, source, guided, used) }
}

/**
 * Opens a full-screen flow that reads a board from a photo and puts it on the set-up board. It
 * opens on the app's own camera, which asks for camera access, with a button to upload a photo
 * through the photo picker instead, which needs no permission.
 */
@Composable
fun BoardPhotoButton(viewModel: AppViewModel, modifier: Modifier = Modifier, label: String = "Read a board from a photo") {
    BoardPhotoButton(viewModel, rememberBoardPhotoFlow(), modifier, label)
}

@Composable
internal fun BoardPhotoButton(viewModel: AppViewModel, flow: BoardPhotoFlow, modifier: Modifier = Modifier, label: String = "Read a board from a photo") {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val decode = LocalPhotoDecoder.current
    val state = flow.state
    var work by remember { mutableStateOf<Job?>(null) }

    val read: (Uri, Boolean) -> Unit = { uri, guided ->
        flow.source = uri.toString()
        flow.guided = guided
        state.startReading()
        work?.cancel()
        work = scope.launch {
            val photo = withContext(Dispatchers.IO) { decode(context, uri)?.let(BoardPhoto::of) }
            if (photo == null) state.fail("Could not open that photo") else state.show(photo, guided)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) read(uri, false)
    }
    LaunchedEffect(flow.open) {
        val saved = flow.source
        if (flow.open && saved != null && state.photo == null && state.step == PhotoStep.CAMERA) read(Uri.parse(saved), flow.guided)
    }

    OutlinedButton(
        onClick = {
            // The button starts on a new photo; Back on the set-up board is the way to the last one.
            if (flow.used) {
                flow.used = false
                flow.source = null
                state.reset()
            }
            flow.open = true
        },
        modifier = modifier.fillMaxWidth().testTag("photo_open"),
    ) { FittedLabel(label) }

    if (!flow.open) return
    val close = {
        flow.open = false
        flow.used = false
        flow.source = null
        work?.cancel()
        state.reset()
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoardPhotoScreen(
            state = state,
            palette = settings.boardTheme.palette(),
            onPhotoTaken = { read(it, true) },
            onChoosePhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onUse = { position ->
                // The photo, its corners and its reading stay, for Back on the set-up board to return to.
                flow.open = false
                flow.used = true
                viewModel.editorLoad(position)
            },
            onClose = close,
        )
    }
}

/** How a photo saved by the camera or handed over by the picker is opened, which a test can swap for a picture of its own. */
internal val LocalPhotoDecoder = staticCompositionLocalOf<(Context, Uri) -> Bitmap?> { ::decodePhoto }

/** A photo shrunk for reading, with its pixels. */
internal class BoardPhoto(val image: ImageBitmap, val pixels: IntArray, val width: Int, val height: Int) {
    companion object {
        fun of(bitmap: Bitmap): BoardPhoto {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return BoardPhoto(bitmap.asImageBitmap(), pixels, bitmap.width, bitmap.height)
        }
    }
}

internal enum class PhotoStep { CAMERA, READING, READY }

/**
 * Where the photo flow is: the camera, a photo being read, or a photo with the board's corners
 * and what was read inside them. Kept apart from the screen so a test can start it with a photo
 * already read.
 */
@Stable
internal class BoardPhotoState {
    var step by mutableStateOf(PhotoStep.CAMERA)
        private set
    var photo by mutableStateOf<BoardPhoto?>(null)
        private set
    var corners by mutableStateOf<List<PhotoPoint>>(emptyList())
    var reading by mutableStateOf<BoardReading?>(null)

    /** Whether the board was found, rather than the corners put down for the player to place. */
    var found by mutableStateOf(false)
        private set

    /** Whether, with no board found for sure, the corners start on the likeliest outline rather than in the middle. */
    var guessed by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)

    fun startReading() {
        step = PhotoStep.READING
        problem = null
    }

    /** Goes back to the photo there was, if any, or else the camera, and says what went wrong. */
    fun fail(message: String) {
        step = if (photo == null) PhotoStep.CAMERA else PhotoStep.READY
        problem = message
    }

    /** Opens the camera for another photo, keeping this one to come back to. */
    fun retake() {
        step = PhotoStep.CAMERA
        problem = null
    }

    /** Leaves the camera for the photo there was. */
    fun backToPhoto() {
        if (photo != null) step = PhotoStep.READY
        problem = null
    }

    /**
     * Finds and reads the board in [next]. A photo [guided] by the camera's square has the board
     * looked for there first, and the corners start on the square when nothing better is found.
     */
    suspend fun show(next: BoardPhoto, guided: Boolean = false) {
        startReading()
        val guide = if (guided) guideCorners(next.width, next.height) else null
        val search = withContext(Dispatchers.Default) { BoardRecognizer.locate(next.pixels, next.width, next.height, guide) }
        val result = search.reading
        val placed = search.outline ?: defaultCorners(next)
        reading = result ?: withContext(Dispatchers.Default) {
            BoardRecognizer.readSquares(next.pixels, next.width, next.height, placed)
        }
        photo = next
        found = result != null
        guessed = result == null && search.outline != null
        corners = placed
        step = PhotoStep.READY
    }

    fun moveCorner(index: Int, point: PhotoPoint) {
        corners = corners.toMutableList().also { it[index] = point }
    }

    fun reset() {
        step = PhotoStep.CAMERA
        photo = null
        corners = emptyList()
        reading = null
        found = false
        guessed = false
        problem = null
    }
}

/** Corners for the player to drag into place when no board was found: a square in the middle. */
internal fun defaultCorners(photo: BoardPhoto): List<PhotoPoint> {
    val side = minOf(photo.width, photo.height) * DEFAULT_BOARD_SHARE
    val left = (photo.width - side) / 2f
    val top = (photo.height - side) / 2f
    return listOf(PhotoPoint(left, top), PhotoPoint(left + side, top), PhotoPoint(left + side, top + side), PhotoPoint(left, top + side))
}

@Composable
internal fun BoardPhotoScreen(
    state: BoardPhotoState,
    palette: BoardPalette,
    onPhotoTaken: (Uri) -> Unit,
    onChoosePhoto: () -> Unit,
    onUse: (Position) -> Unit,
    onClose: () -> Unit,
) {
    val photo = state.photo
    val corners = state.corners
    // Reads the squares again a moment after a corner stops moving.
    LaunchedEffect(photo, corners) {
        if (photo == null || corners.size != 4 || state.reading?.corners == corners) return@LaunchedEffect
        delay(REREAD_DELAY_MS)
        state.reading = withContext(Dispatchers.Default) { BoardRecognizer.readSquares(photo.pixels, photo.width, photo.height, corners) }
    }
    if (state.step == PhotoStep.CAMERA) {
        CameraStep(
            problem = state.problem,
            onTaken = onPhotoTaken,
            onFailed = { state.problem = "Could not take the photo" },
            onUpload = onChoosePhoto,
            // Back from a second photo returns to the first.
            onBack = { if (photo != null) state.backToPhoto() else onClose() },
        )
        return
    }
    val reading = state.reading
    val ready = state.step == PhotoStep.READY && photo != null && reading != null

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("photo_screen"),
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose, modifier = Modifier.testTag("photo_back")) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                ScreenTitle("Board from a photo", Modifier.weight(1f))
            }
            when {
                state.step == PhotoStep.READING -> ReadingNotice()
                ready -> {
                    Text(
                        text = when {
                            state.found -> "Drag any corner that is off"
                            state.guessed -> "Check the corners"
                            else -> "No board found. Drag the corners onto it"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.found) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("photo_status"),
                    )
                    CornerEditor(photo, corners, state::moveCorner)
                    ReadingPreview(reading, palette)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = state::retake,
                            contentPadding = COMPACT_PADDING,
                            modifier = Modifier.weight(1f).testTag("photo_take"),
                        ) { FittedLabel("New photo") }
                        OutlinedButton(
                            onClick = onChoosePhoto,
                            contentPadding = COMPACT_PADDING,
                            modifier = Modifier.weight(1f).testTag("photo_choose"),
                        ) { FittedLabel("Upload photo") }
                    }
                }
            }
            state.problem?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("photo_problem"))
            }
        }
        if (ready) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Button(
                onClick = { onUse(reading.position(Disc.BLACK)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("photo_use"),
            ) { FittedLabel("Use this board") }
        }
    }
}

@Composable
private fun ReadingNotice() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag("photo_reading"),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Text("Reading the board…", style = MaterialTheme.typography.bodyLarge)
    }
}

/** What was read, as a small board, with the squares that were hard to read highlighted. */
@Composable
private fun ReadingPreview(reading: BoardReading, palette: BoardPalette) {
    val position = reading.position(Disc.BLACK)
    val doubtful = reading.doubtful
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(PREVIEW_SIDE)
                .testTag("photo_preview")
                .semantics { contentDescription = "Board read: ${reading.blackCount} black and ${reading.whiteCount} white discs" },
        ) {
            BoardCanvas(position = position, palette = palette, highlights = doubtful)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${reading.blackCount} black, ${reading.whiteCount} white",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("photo_counts"),
            )
            // Only squares that were hard to read need a word.
            val count = Squares.list(doubtful).size
            if (count > 0) {
                Text(
                    text = if (count == 1) "Check the highlighted square" else "Check the $count highlighted squares",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("photo_doubtful"),
                )
            }
        }
    }
}

/**
 * The photo with the board's outline and grid on it and a handle on each corner. A handle
 * follows the finger from wherever it was picked up, and while it moves a magnified view of the
 * spot under the finger shows in a top corner.
 */
@Composable
private fun CornerEditor(photo: BoardPhoto, corners: List<PhotoPoint>, onMove: (Int, PhotoPoint) -> Unit) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp * PHOTO_HEIGHT_SHARE).coerceIn(MIN_PHOTO_HEIGHT, MAX_PHOTO_HEIGHT)
    val current by rememberUpdatedState(corners)
    var dragging by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val aspect = photo.width.toFloat() / photo.height
        val height = min(maxWidth / aspect, maxHeight)
        val width = height * aspect
        Box(
            Modifier
                .size(width, height)
                .testTag("photo_image")
                .pointerInput(photo) {
                    val reach = HANDLE_REACH.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val scale = size.width.toFloat() / photo.width
                        val nearest = current.indices.minBy { distance(down.position, current[it], scale) }
                        // A touch away from every handle is left to scroll the screen.
                        if (distance(down.position, current[nearest], scale) > reach) return@awaitEachGesture
                        down.consume()
                        dragging = nearest
                        val grab = Offset(current[nearest].x * scale, current[nearest].y * scale) - down.position
                        drag(down.id) { change ->
                            val point = change.position + grab
                            onMove(
                                nearest,
                                PhotoPoint((point.x / scale).coerceIn(0f, photo.width - 1f), (point.y / scale).coerceIn(0f, photo.height - 1f)),
                            )
                            change.consume()
                        }
                        dragging = null
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Photo with the board outline" }) {
                val scale = size.width / photo.width
                drawImage(photo.image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                drawGrid(corners, scale, 1f)
                corners.forEachIndexed { index, corner ->
                    drawHandle(Offset(corner.x * scale, corner.y * scale), active = index == dragging)
                }
                dragging?.let { drawLoupe(photo, corners, it, scale) }
            }
            // Invisible markers on the handles, so tests and TalkBack can find them.
            corners.forEachIndexed { index, corner ->
                val scale = width / photo.width
                Box(
                    Modifier
                        .offset(scale * corner.x - HANDLE_MARKER / 2, scale * corner.y - HANDLE_MARKER / 2)
                        .size(HANDLE_MARKER)
                        .semantics { contentDescription = "${CORNER_NAMES[index]} corner of the board outline, drag to move" }
                        .testTag("photo_corner_$index"),
                )
            }
        }
    }
}

/** The corners in the order they are kept: a1, h1, h8 and a8, which start top left and go clockwise. */
private val CORNER_NAMES = listOf("Top left", "Top right", "Bottom right", "Bottom left")

private fun distance(at: Offset, corner: PhotoPoint, scale: Float): Float = hypot(at.x - corner.x * scale, at.y - corner.y * scale)

/** The board's outline and its seven inner lines each way, in white over a dark edge so they show on any photo. */
private fun DrawScope.drawGrid(corners: List<PhotoPoint>, scale: Float, zoom: Float) {
    if (corners.size != 4) return
    val homography = Homography(corners.flat())
    fun at(u: Float, v: Float) = Offset(homography.x(u, v) * scale, homography.y(u, v) * scale)
    val shadow = Color(0x99000000)
    val outline = Path().apply {
        val first = at(0f, 0f)
        moveTo(first.x, first.y)
        for ((u, v) in listOf(8f to 0f, 8f to 8f, 0f to 8f)) at(u, v).let { lineTo(it.x, it.y) }
        close()
    }
    drawPath(outline, shadow, style = Stroke(width = 4.dp.toPx() / zoom))
    drawPath(outline, Color.White, style = Stroke(width = 2.dp.toPx() / zoom))
    for (k in 1..7) {
        for ((from, to) in listOf(at(k.toFloat(), 0f) to at(k.toFloat(), 8f), at(0f, k.toFloat()) to at(8f, k.toFloat()))) {
            drawLine(shadow, from, to, strokeWidth = 2.5.dp.toPx() / zoom)
            drawLine(Color.White.copy(alpha = 0.75f), from, to, strokeWidth = 1.dp.toPx() / zoom)
        }
    }
}

private fun DrawScope.drawHandle(centre: Offset, active: Boolean) {
    val radius = (if (active) HANDLE_ACTIVE_RADIUS else HANDLE_RADIUS).toPx()
    drawCircle(Color(0x33000000), radius, centre)
    drawCircle(Color(0x99000000), radius + 1.dp.toPx(), centre, style = Stroke(width = 4.dp.toPx()))
    drawCircle(Color.White, radius, centre, style = Stroke(width = 2.5.dp.toPx()))
    drawCircle(Color.White, 2.dp.toPx(), centre)
}

/** A magnified view around the handle being dragged, in the top corner away from it. */
private fun DrawScope.drawLoupe(photo: BoardPhoto, corners: List<PhotoPoint>, index: Int, scale: Float) {
    val radius = LOUPE_RADIUS.toPx()
    val margin = 8.dp.toPx()
    val handle = Offset(corners[index].x * scale, corners[index].y * scale)
    val centre = Offset(
        x = if (handle.x < size.width / 2) size.width - radius - margin else radius + margin,
        y = radius + margin,
    )
    val circle = Path().apply { addOval(Rect(centre, radius)) }
    clipPath(circle) {
        drawRect(Color.Black, topLeft = centre - Offset(radius, radius), size = Size(2 * radius, 2 * radius))
        withTransform({
            translate(centre.x, centre.y)
            scale(LOUPE_ZOOM, LOUPE_ZOOM, pivot = Offset.Zero)
            translate(-handle.x, -handle.y)
        }) {
            drawImage(photo.image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            drawGrid(corners, scale, LOUPE_ZOOM)
        }
    }
    drawCircle(Color(0x99000000), radius + 1.5.dp.toPx(), centre, style = Stroke(width = 3.dp.toPx()))
    drawCircle(Color.White, radius, centre, style = Stroke(width = 2.dp.toPx()))
    val tick = 7.dp.toPx()
    for (direction in listOf(Offset(1f, 0f), Offset(0f, 1f))) {
        drawLine(Color.White, centre - direction * tick, centre + direction * tick, strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
    }
}

/**
 * Opens the photo at [uri] shrunk to about [PHOTO_SIDE] pixels on its long side and turned
 * upright, or returns null when it cannot be read.
 */
internal fun decodePhoto(context: Context, uri: Uri): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // ImageDecoder turns the photo upright from its EXIF data by itself.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = minOf(1f, PHOTO_SIDE.toFloat() / max(info.size.width, info.size.height))
            decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        decodeWithExif(context, uri)
    }
} catch (failure: IOException) {
    null
} catch (failure: SecurityException) {
    null
} catch (failure: IllegalArgumentException) {
    null
}

/** For Android 8, which has no ImageDecoder: decodes a shrunk copy and turns it by its EXIF orientation. */
private fun decodeWithExif(context: Context, uri: Uri): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    (resolver.openInputStream(uri) ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
    val longest = max(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return null
    var sample = 1
    while (longest / (sample * 2) >= PHOTO_SIDE) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = (resolver.openInputStream(uri) ?: return null).use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    val orientation = (resolver.openInputStream(uri) ?: return null).use {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }
    val scale = minOf(1f, PHOTO_SIDE.toFloat() / max(decoded.width, decoded.height))
    val matrix = Matrix().apply {
        postScale(scale, scale)
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        }
    }
    return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
}

/** The long side photos are shrunk to before reading: plenty for 64 squares, and quick. */
internal const val PHOTO_SIDE = 1000
private const val DEFAULT_BOARD_SHARE = 0.7f
private const val REREAD_DELAY_MS = 60L
private const val PHOTO_HEIGHT_SHARE = 0.4f
private val MIN_PHOTO_HEIGHT = 200.dp
private val MAX_PHOTO_HEIGHT = 440.dp
private val PREVIEW_SIDE = 120.dp
private val COMPACT_PADDING = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
private val HANDLE_RADIUS = 13.dp
private val HANDLE_ACTIVE_RADIUS = 18.dp

/** A touch this close to a handle picks it up: a circle 88 dp across, well over the 48 dp a finger needs. */
private val HANDLE_REACH = 44.dp
private val HANDLE_MARKER = 48.dp
private val LOUPE_RADIUS = 52.dp
private const val LOUPE_ZOOM = 3f
