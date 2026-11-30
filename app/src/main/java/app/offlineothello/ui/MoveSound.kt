package app.offlineothello.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.offlineothello.R

private class MoveSound(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(1)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val sound = pool.load(context, R.raw.place_disc, 1)

    fun play() {
        pool.play(sound, 1f, 1f, 1, 0, 1f)
    }

    fun release() = pool.release()
}

/** Returns a function that plays the disc sound, released with the screen that asked for it. */
@Composable
fun rememberMoveSound(): () -> Unit {
    val context = LocalContext.current
    val sound = remember { MoveSound(context) }
    DisposableEffect(sound) { onDispose { sound.release() } }
    return sound::play
}
