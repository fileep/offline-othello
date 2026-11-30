package app.offlineothello.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Rational
import android.util.Size
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.offlineothello.vision.PhotoPoint
import java.io.File

/** Takes a photo with the camera that is showing, handing over where it was saved, or null if it failed. */
internal fun interface CameraCapture {
    fun take(onSaved: (Uri?) -> Unit)
}

/**
 * The camera's live view, which calls its second argument with a way to take a photo once the
 * camera is ready, or with null when there is no camera to use. A test swaps it for one of its
 * own, since there is no camera under Robolectric.
 */
internal val LocalCameraView = staticCompositionLocalOf<@Composable (Modifier, (CameraCapture?) -> Unit) -> Unit> {
    { modifier, onReady -> CameraXView(modifier, onReady) }
}

/** Where the camera stands: asking for access, allowed to show, or refused. */
private enum class CameraAccess { ASKING, ALLOWED, REFUSED }

/**
 * The camera, straight away, with a square to fit the board in, a shutter, and a button to upload
 * a photo instead. It asks for camera access when it opens; without it, uploading still works and
 * the player can allow the camera from here.
 */
@Composable
internal fun CameraStep(problem: String?, onTaken: (Uri) -> Unit, onFailed: () -> Unit, onUpload: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(if (cameraAllowed(context)) CameraAccess.ALLOWED else CameraAccess.ASKING) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        access = if (allowed) CameraAccess.ALLOWED else CameraAccess.REFUSED
    }
    LaunchedEffect(Unit) { if (access == CameraAccess.ASKING) ask.launch(Manifest.permission.CAMERA) }
    // Back from the app's settings with access turned on there.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(lifecycle) {
        if (lifecycle == Lifecycle.State.RESUMED && access == CameraAccess.REFUSED && cameraAllowed(context)) access = CameraAccess.ALLOWED
    }
    var capture by remember { mutableStateOf<CameraCapture?>(null) }
    var noCamera by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    val cameraView = LocalCameraView.current
    BackHandler(onBack = onBack)

    // A camera screen is dark in every theme, with white text on it.
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("photo_screen"),
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("photo_back")) { Text("Back", color = Color.White) }
                Spacer(Modifier.width(8.dp))
                ScreenTitle("Board from a photo", Modifier.weight(1f))
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                // The same shape as the photo the camera saves, so the square marks the same part of it.
                Box(Modifier.aspectRatio(CAMERA_ASPECT).testTag("photo_camera"), contentAlignment = Alignment.Center) {
                    when {
                        access == CameraAccess.REFUSED -> CameraNotice(
                            title = "Camera access is off",
                            detail = "Allow it to take a photo here, or upload one",
                            action = "Allow camera",
                        ) {
                            val activity = context.findActivity()
                            if (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)) {
                                ask.launch(Manifest.permission.CAMERA)
                            } else {
                                // Asked too often already: only the app's settings can turn it on now.
                                openAppSettings(context)
                            }
                        }
                        access == CameraAccess.ALLOWED && noCamera -> CameraNotice(title = "No camera found", detail = "Upload a photo instead")
                        access == CameraAccess.ALLOWED -> {
                            cameraView(Modifier.fillMaxSize()) { ready ->
                                capture = ready
                                noCamera = ready == null
                            }
                            GuideSquare()
                        }
                    }
                }
            }
            problem?.let { message ->
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("photo_problem"),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onUpload,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).padding(end = 16.dp).testTag("photo_choose"),
                ) {
                    // Beside the shutter there is room for two short lines at large font sizes.
                    Text(
                        "Upload photo",
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = LocalTextStyle.current.fontSize),
                    )
                }
                val ready = capture
                Shutter(enabled = ready != null && !taking) {
                    taking = true
                    ready?.take { saved ->
                        taking = false
                        if (saved != null) onTaken(saved) else onFailed()
                    }
                }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A round shutter button, white when it can take a photo. */
@Composable
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
    Box(
        Modifier
            .size(SHUTTER_SIDE)
            .border(4.dp, color, CircleShape)
            .padding(8.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Take photo" }
            .testTag("photo_take"),
    )
}

/** Why the camera is not showing, and what the player can do about it. */
@Composable
private fun CameraNotice(title: String, detail: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag("photo_camera_notice"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
        if (action != null) Button(onClick = onAction, modifier = Modifier.testTag("photo_allow")) { FittedLabel(action) }
    }
}

/** The square to fit the board in, with the rest of the view dimmed and a short hint above it. */
@Composable
private fun GuideSquare() {
    Box(Modifier.fillMaxSize().testTag("photo_guide")) {
        Canvas(Modifier.fillMaxSize()) {
            val side = GUIDE_SHARE * minOf(size.width, size.height)
            val left = (size.width - side) / 2f
            val top = (size.height - side) / 2f
            val dim = Color.Black.copy(alpha = GUIDE_DIM)
            drawRect(dim, Offset.Zero, Area(size.width, top))
            drawRect(dim, Offset(0f, top + side), Area(size.width, size.height - top - side))
            drawRect(dim, Offset(0f, top), Area(left, side))
            drawRect(dim, Offset(left + side, top), Area(size.width - left - side, side))
            drawRect(Color.White, Offset(left, top), Area(side, side), style = Stroke(width = 2.dp.toPx()))
        }
        Text(
            "Fit the board inside the square",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(8.dp).align(Alignment.TopCenter).testTag("photo_hint"),
        )
    }
}

/**
 * The camera's live view through CameraX, with the photo it takes cut to the same shape the view
 * shows, and kept modest in size: the board is read from a copy [PHOTO_SIDE] pixels across.
 */
@Composable
private fun CameraXView(modifier: Modifier, onReady: (CameraCapture?) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ready by rememberUpdatedState(onReady)
    val view = remember {
        PreviewView(context).apply {
            // A TextureView, which shows inside the flow's dialog where a SurfaceView may not.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(context)
        var bound: Pair<ProcessCameraProvider, UseCaseGroup>? = null
        var gone = false
        future.addListener({
            if (gone) return@addListener
            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(CAPTURE_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(selector)
                .build()
            val rotation = view.display?.rotation ?: Surface.ROTATION_0
            val group = UseCaseGroup.Builder()
                .setViewPort(ViewPort.Builder(Rational(CAMERA_WIDTH, CAMERA_HEIGHT), rotation).build())
                .addUseCase(preview)
                .addUseCase(capture)
                .build()
            try {
                val provider = future.get()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                bound = provider to group
                ready(CameraCapture { onSaved -> save(context, capture, onSaved) })
            } catch (failure: Exception) {
                // No back camera, or the camera is busy or broken: the player can still upload a photo.
                ready(null)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            gone = true
            bound?.let { (provider, group) -> provider.unbind(*group.useCases.toTypedArray()) }
        }
    }
}

/** Takes a photo into the app's cache, replacing the last one. */
private fun save(context: Context, capture: ImageCapture, onSaved: (Uri?) -> Unit) {
    val file = cameraFile(context)
    capture.takePicture(
        ImageCapture.OutputFileOptions.Builder(file).build(),
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) = onSaved(Uri.fromFile(file))

            override fun onError(failure: ImageCaptureException) = onSaved(null)
        },
    )
}

/** Where the camera saves its photo: one file in the app's cache, never shared. */
private fun cameraFile(context: Context): File = File(File(context.cacheDir, "photos").apply { mkdirs() }, "board.jpg")

private fun cameraAllowed(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Opens this app's page in the phone's settings, where camera access can be turned on. */
private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (missing: ActivityNotFoundException) {
        // A phone without that settings page: uploading still works.
    }
}

/**
 * The square the camera shows to fit the board in, as corners on a photo [width] by [height]
 * taken through it: the middle [GUIDE_SHARE] of its shorter side.
 */
internal fun guideCorners(width: Int, height: Int): List<PhotoPoint> {
    val side = GUIDE_SHARE * minOf(width, height)
    val left = (width - side) / 2f
    val top = (height - side) / 2f
    return listOf(PhotoPoint(left, top), PhotoPoint(left + side, top), PhotoPoint(left + side, top + side), PhotoPoint(left, top + side))
}

/** The camera's view and photo, three wide by four high as a phone's camera sees upright. */
private const val CAMERA_WIDTH = 3
private const val CAMERA_HEIGHT = 4
private const val CAMERA_ASPECT = CAMERA_WIDTH.toFloat() / CAMERA_HEIGHT

/** About two megapixels: plenty for a board shrunk to [PHOTO_SIDE], and light for an older phone. */
private val CAPTURE_SIZE = Size(1600, 1200)

/** The guide square's side as a share of the view's shorter side, and how much the rest is dimmed. */
internal const val GUIDE_SHARE = 0.8f
private const val GUIDE_DIM = 0.45f
private val SHUTTER_SIDE = 72.dp
