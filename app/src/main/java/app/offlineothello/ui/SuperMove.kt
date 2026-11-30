package app.offlineothello.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.offlineothello.data.Settings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A move that flipped discs in all eight directions, played at [square] and celebrated once, under [id]. */
data class SuperMove(val id: Long, val square: Int)

/**
 * The Super Move celebration over the whole game screen: lightning bolts strike across it, a
 * "SUPER MOVE" splash pops up and an air horn sounds. With the Instant animation speed there are
 * no bolts, only a brief splash, and the horn follows the sound setting. It takes no taps, so play
 * carries on underneath, and reports [SuperMove.id] to [onFinished] when it is over.
 */
@Composable
fun SuperMoveCelebration(superMove: SuperMove?, settings: Settings, onFinished: (Long) -> Unit) {
    val horn = rememberAirHorn()
    if (superMove == null) return
    val bolts = settings.animationSpeed.animates
    val lengthMs = if (bolts) CELEBRATION_MS else SPLASH_ONLY_MS
    val clock = remember(superMove.id) { Animatable(0f) }
    LaunchedEffect(superMove.id) {
        if (settings.sound) launch(Dispatchers.Default) { horn() }
        clock.animateTo(1f, tween(lengthMs, easing = LinearEasing))
        onFinished(superMove.id)
    }
    Box(Modifier.fillMaxSize()) {
        if (bolts) {
            val strikes = remember(superMove.id) { Strike.many(Random(superMove.id)) }
            Canvas(Modifier.fillMaxSize().testTag("super_move_bolts")) { drawStrikes(strikes, clock.value * lengthMs) }
        }
        SuperMoveSplash(progress = { clock.value }, pop = bolts, modifier = Modifier.align(Alignment.Center))
    }
}

/** The words on a starburst, scaled and faded by [progress], which runs from 0 to 1. */
@Composable
private fun SuperMoveSplash(progress: () -> Float, pop: Boolean, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = min(maxWidth.value * SPLASH_WIDTH_SHARE, SPLASH_MAX_WIDTH_DP).dp
        // Sized from the splash, not the system font, so the words always fit the burst.
        val fontSize = with(LocalDensity.current) { (width * WORDS_SHARE).toSp() }
        val words = TextStyle(
            fontSize = fontSize,
            lineHeight = fontSize,
            fontWeight = FontWeight.Black,
            fontStyle = FontStyle.Italic,
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier
                .size(width, width * SPLASH_ASPECT)
                .graphicsLayer {
                    val p = progress()
                    val scale = splashScale(p, pop)
                    scaleX = scale
                    scaleY = scale
                    alpha = splashAlpha(p, pop)
                    rotationZ = SPLASH_TILT_DEGREES
                }
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .testTag("super_move_splash"),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawBurst(BURST_OUTER, 1f)
                drawBurst(BURST_INNER, BURST_INNER_SHARE)
            }
            // The outline is drawn as a second copy underneath, which TalkBack skips.
            Text(
                "SUPER MOVE",
                style = words.copy(color = SPLASH_INK, drawStyle = Stroke(width = with(LocalDensity.current) { 5.dp.toPx() }, join = StrokeJoin.Round)),
                modifier = Modifier.clearAndSetSemantics {},
            )
            Text("SUPER MOVE", style = words.copy(color = Color.White))
        }
    }
}

/** Pops in past full size and settles, or with no animation simply stays full size. */
internal fun splashScale(progress: Float, pop: Boolean): Float = when {
    !pop -> 1f
    progress < POP_END -> 0.2f + (POP_SCALE - 0.2f) * progress / POP_END
    progress < SETTLE_END -> POP_SCALE + (1f - POP_SCALE) * (progress - POP_END) / (SETTLE_END - POP_END)
    else -> 1f + 0.05f * (progress - SETTLE_END) / (1f - SETTLE_END)
}

/** Fades in quickly and out at the end. */
internal fun splashAlpha(progress: Float, pop: Boolean): Float {
    val fadeIn = if (pop) 0.04f else 0.1f
    val fadeOut = if (pop) 0.8f else 0.7f
    return when {
        progress < fadeIn -> progress / fadeIn
        progress > fadeOut -> (1f - progress) / (1f - fadeOut)
        else -> 1f
    }.coerceIn(0f, 1f)
}

/** A jagged star filling [share] of the box, wider than it is tall like the box. */
private fun DrawScope.drawBurst(color: Color, share: Float) {
    val path = Path()
    val points = BURST_POINTS * 2
    for (index in 0 until points) {
        val angle = 2.0 * PI * index / points
        val reach = share * if (index % 2 == 0) 1f else BURST_DEPTH
        val x = center.x + cos(angle).toFloat() * size.width / 2f * reach
        val y = center.y + sin(angle).toFloat() * size.height / 2f * reach
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

/**
 * One lightning bolt from the top of the screen to the bottom, in fractions of its width and
 * height, with a fork or two, striking [atMs] into the celebration.
 */
internal class Strike(val trunk: List<Offset>, val forks: List<List<Offset>>, val atMs: Float) {

    /** How bright the bolt is [elapsedMs] into the celebration: it flashes, flickers and fades. */
    fun brightness(elapsedMs: Float): Float {
        val since = elapsedMs - atMs
        return when {
            since < 0f -> 0f
            since < 60f -> 1f
            since < 100f -> 0.25f
            since < 170f -> 1f
            since < STRIKE_MS -> 1f - (since - 170f) / (STRIKE_MS - 170f)
            else -> 0f
        }
    }

    companion object {
        /** The celebration's bolts, one after another, each from somewhere else along the top. */
        fun many(random: Random): List<Strike> = STRIKE_TIMES_MS.mapIndexed { index, atMs ->
            val lane = (index * 0.37f + random.nextFloat() * 0.25f) % 1f
            val top = Offset(0.1f + 0.8f * lane, -0.02f)
            val bottom = Offset((top.x + (random.nextFloat() - 0.5f) * 0.7f).coerceIn(0.05f, 0.95f), 1.02f)
            val trunk = jagged(top, bottom, random, depth = 6, spread = 0.12f)
            val forks = List(1 + random.nextInt(2)) {
                val from = trunk[trunk.size / 4 + random.nextInt(trunk.size / 2)]
                val to = Offset(from.x + (random.nextFloat() - 0.5f) * 0.5f, from.y + 0.15f + random.nextFloat() * 0.2f)
                jagged(from, to, random, depth = 4, spread = 0.1f)
            }
            Strike(trunk, forks, atMs + random.nextFloat() * 60f)
        }

        /** A zigzag from [from] to [to], made by pushing each midpoint sideways, less at each finer step. */
        private fun jagged(from: Offset, to: Offset, random: Random, depth: Int, spread: Float): List<Offset> {
            var points = listOf(from, to)
            var push = spread
            repeat(depth) {
                points = points.zipWithNext { a, b ->
                    val middle = (a + b) / 2f + Offset((random.nextFloat() - 0.5f) * push, 0f)
                    listOf(a, middle)
                }.flatten() + points.last()
                push /= 2f
            }
            return points
        }
    }
}

/** The bolts lit at [elapsedMs], with a white flash over the screen as each one strikes. */
private fun DrawScope.drawStrikes(strikes: List<Strike>, elapsedMs: Float) {
    val flash = strikes.sumOf { strike ->
        val since = elapsedMs - strike.atMs
        if (since < 0f) 0.0 else FLASH_ALPHA * exp(-since / FLASH_DECAY_MS).toDouble()
    }.toFloat().coerceAtMost(FLASH_ALPHA)
    if (flash > 0.01f) drawRect(Color.White.copy(alpha = flash))
    for (strike in strikes) {
        val light = strike.brightness(elapsedMs)
        if (light <= 0f) continue
        for (line in listOf(strike.trunk) + strike.forks) {
            val path = Path()
            line.forEachIndexed { index, point ->
                val x = point.x * size.width
                val y = point.y * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val thin = if (line === strike.trunk) 1f else 0.6f
            drawPath(path, BOLT_GLOW.copy(alpha = 0.35f * light), style = boltStroke(18.dp.toPx() * thin))
            drawPath(path, BOLT_HALO.copy(alpha = 0.75f * light), style = boltStroke(7.dp.toPx() * thin))
            drawPath(path, Color.White.copy(alpha = light), style = boltStroke(3.dp.toPx() * thin))
        }
    }
}

private fun boltStroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** About a second and a half, as the horn's blasts finish and the last bolt fades. */
const val CELEBRATION_MS = 1_500

/** With the Instant animation speed: just the splash, briefly. */
const val SPLASH_ONLY_MS = 900

private val STRIKE_TIMES_MS = listOf(0f, 230f, 520f, 800f)
private const val STRIKE_MS = 300f
private const val FLASH_ALPHA = 0.3f
private const val FLASH_DECAY_MS = 70f
private const val POP_END = 0.12f
private const val SETTLE_END = 0.2f
private const val POP_SCALE = 1.15f
private const val SPLASH_TILT_DEGREES = -7f
private const val SPLASH_WIDTH_SHARE = 0.92f
private const val SPLASH_MAX_WIDTH_DP = 380f
private const val SPLASH_ASPECT = 0.55f
private const val WORDS_SHARE = 0.115f
private const val BURST_POINTS = 18
private const val BURST_DEPTH = 0.8f
private const val BURST_INNER_SHARE = 0.84f
private val BURST_OUTER = Color(0xFFFF3D2E)
private val BURST_INNER = Color(0xFFFFC21A)
private val SPLASH_INK = Color(0xFF2A0B3D)
private val BOLT_GLOW = Color(0xFF8FB8FF)
private val BOLT_HALO = Color(0xFFDDE9FF)
