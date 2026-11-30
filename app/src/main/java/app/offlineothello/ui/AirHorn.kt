package app.offlineothello.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * An air horn made in code rather than from a recording: three brassy blasts, short, short and
 * long. Each blast is a few slightly detuned sawtooth voices with a major third on top, scooping up
 * into pitch with a puff of air at the start, then driven into soft clipping for the rasp.
 */
internal object AirHornSound {
    const val SAMPLE_RATE = 44_100

    /** Each blast's start and length, in seconds. */
    val BLASTS = listOf(0.0 to 0.15, 0.21 to 0.15, 0.42 to 0.6)

    private const val PITCH_HZ = 440.0
    private const val TAIL_SECONDS = 0.04
    private const val PEAK = 0.5
    private const val DRIVE = 2.6
    private const val LOW_PASS_HZ = 5_000.0
    private const val TABLE_SIZE = 2_048
    private const val HARMONICS = 30
    private const val ATTACK_S = 0.006
    private const val RELEASE_S = 0.03
    private const val SCOOP_S = 0.035
    private const val SCOOP_DEPTH = 0.08
    private const val VIBRATO_HZ = 5.5
    private const val VIBRATO_DEPTH = 0.003
    private const val BREATH = 0.12

    /** Each voice's pitch against [PITCH_HZ], and how loud it is. */
    private val VOICES = listOf(1.0 to 1.0, 1.0058 to 0.8, 0.9947 to 0.8, 1.2599 to 0.55)

    /** One cycle of a sawtooth with no harmonics past what the voices can carry without aliasing. */
    private val SAW: DoubleArray by lazy {
        val table = DoubleArray(TABLE_SIZE) { index ->
            val angle = 2.0 * PI * index / TABLE_SIZE
            (1..HARMONICS).sumOf { harmonic -> sin(harmonic * angle) / harmonic }
        }
        val peak = table.maxOf { abs(it) }
        DoubleArray(TABLE_SIZE) { table[it] / peak }
    }

    /** The whole sound as 16-bit mono samples at [SAMPLE_RATE]. */
    fun samples(): ShortArray {
        val (lastStart, lastLength) = BLASTS.last()
        val out = ShortArray(((lastStart + lastLength + TAIL_SECONDS) * SAMPLE_RATE).toInt())
        val noise = Random(AIR_SEED)
        val voiceWeight = VOICES.sumOf { it.second }
        val smoothing = 1.0 - exp(-2.0 * PI * LOW_PASS_HZ / SAMPLE_RATE)
        var filtered = 0.0
        for ((start, length) in BLASTS) {
            val phases = DoubleArray(VOICES.size)
            val first = (start * SAMPLE_RATE).toInt()
            val count = (length * SAMPLE_RATE).toInt()
            for (n in 0 until count) {
                val t = n.toDouble() / SAMPLE_RATE
                val pitch = PITCH_HZ * (1.0 - SCOOP_DEPTH * exp(-t / SCOOP_S)) * (1.0 + VIBRATO_DEPTH * sin(2.0 * PI * VIBRATO_HZ * t))
                var tone = 0.0
                for ((index, voice) in VOICES.withIndex()) {
                    phases[index] = (phases[index] + pitch * voice.first / SAMPLE_RATE) % 1.0
                    tone += voice.second * lookUp(phases[index])
                }
                val buzz = tanh(DRIVE * tone / voiceWeight) / tanh(DRIVE)
                val breath = BREATH * (noise.nextDouble() * 2.0 - 1.0) * exp(-t / SCOOP_S)
                // A quick attack with a little overshoot, the blat a horn makes as it opens up.
                val envelope = minOf(t / ATTACK_S, 1.0, (length - t) / RELEASE_S) * (1.0 + 0.15 * exp(-t / SCOOP_S))
                filtered += smoothing * ((buzz + breath) * envelope.coerceAtLeast(0.0) - filtered)
                out[first + n] = (filtered * PEAK * Short.MAX_VALUE).toInt().coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        return out
    }

    private fun lookUp(phase: Double): Double {
        val position = phase * TABLE_SIZE
        val index = position.toInt() % TABLE_SIZE
        val fraction = position - position.toInt()
        return SAW[index] + (SAW[(index + 1) % TABLE_SIZE] - SAW[index]) * fraction
    }

    private const val AIR_SEED = 8
}

/** Plays [AirHornSound], built and loaded the first time it is wanted. Call [play] off the main thread. */
private class AirHorn {
    private var track: AudioTrack? = null
    private var released = false

    @Synchronized
    fun play() {
        if (released) return
        try {
            val loaded = track ?: build().also { track = it }
            if (loaded.playState == AudioTrack.PLAYSTATE_PLAYING) loaded.stop()
            loaded.reloadStaticData()
            loaded.play()
        } catch (unavailable: RuntimeException) {
            // A device that cannot play it simply stays quiet; the celebration goes on without it.
        }
    }

    @Synchronized
    fun release() {
        released = true
        track?.release()
        track = null
    }

    private fun build(): AudioTrack {
        val samples = AirHornSound.samples()
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(AirHornSound.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
            .build()
        track.write(samples, 0, samples.size)
        return track
    }
}

/**
 * Returns a function that sounds the air horn, released with the screen that asked for it. It
 * builds the sound on first use, so call it off the main thread.
 */
@Composable
fun rememberAirHorn(): () -> Unit {
    val horn = remember { AirHorn() }
    DisposableEffect(horn) { onDispose { horn.release() } }
    return horn::play
}
