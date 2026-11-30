package app.offlineothello.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.offlineothello.game.GameResult
import app.offlineothello.game.Squares
import kotlin.math.hypot

/**
 * The celebration after a wipeout: starting from [origin], every disc turns a full circle, one ring
 * of squares after another, so a ripple runs across the board. [elapsedMs] is the time since it began.
 */
data class DiscWave(val origin: Int, val elapsedMs: Float) {

    /** How far [square]'s disc is through its turn, from 0 to 1, or null when it is not turning. */
    fun turnAt(square: Int): Float? {
        val distance = hypot(
            (Squares.file(square) - Squares.file(origin)).toFloat(),
            (Squares.rank(square) - Squares.rank(origin)).toFloat(),
        )
        val turn = (elapsedMs - distance * STEP_MS) / TURN_MS
        return turn.takeIf { it > 0f && it < 1f }
    }

    companion object {
        const val STEP_MS = 90f
        const val TURN_MS = 520f

        /** Long enough for the ring furthest from any start to finish turning. */
        val TOTAL_MS: Int = (STEP_MS * hypot(7f, 7f) + TURN_MS).toInt() + 1
    }
}

/** Whether [result] left one side without a single disc. */
val GameResult.isWipeout: Boolean get() = black == 0 || white == 0

/**
 * Runs the wipeout ripple twice when [active] turns true, starting from [origin], and returns the
 * wave to draw, or null when there is none.
 */
@Composable
fun rememberWipeoutWave(active: Boolean, origin: Int?): DiscWave? {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        repeat(WAVE_PASSES) {
            clock.snapTo(0f)
            clock.animateTo(DiscWave.TOTAL_MS.toFloat(), tween(DiscWave.TOTAL_MS, easing = LinearEasing))
        }
        clock.snapTo(0f)
    }
    val elapsed = clock.value
    return if (active && elapsed > 0f) DiscWave(origin ?: CENTRE_SQUARE, elapsed) else null
}

private const val WAVE_PASSES = 2
private const val CENTRE_SQUARE = 27
