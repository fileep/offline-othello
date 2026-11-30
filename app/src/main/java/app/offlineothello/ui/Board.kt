package app.offlineothello.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Disc
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.BoardStyle
import app.offlineothello.ui.theme.DiscStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val BOARD_SIZE = 8
private const val POP_MS = 120f
private const val WAVE_LIFT = 0.12f
private val OUTLINE_WIDTH = 4.dp
private const val HIGHLIGHT_ALPHA = 0.35f
private val FILE_LABELS = "ABCDEFGH"

// Fruit slices are drawn on a disc of radius 1 around the origin, then scaled into place.
private const val KIWI_SEEDS = 18
private const val KIWI_RAYS = 18
private const val KIWI_FLESH_RADIUS = 0.9f
private const val KIWI_CORE_RADIUS = 0.2f
private const val ORANGE_SEGMENTS = 10
private const val ORANGE_PITH_RADIUS = 0.87f
private const val ORANGE_FLESH_RADIUS = 0.79f
private const val ORANGE_MEMBRANE = 0.06f
private const val ORANGE_CORNER = 0.1f
private const val ORANGE_CENTRE_RADIUS = 0.08f

/** How far along each axis a cubic's control points sit for it to follow a quarter of an ellipse. */
private const val QUARTER_ELLIPSE = 0.5523f
private val TURN = 2f * PI.toFloat()

private val KIWI_SKIN = Color(0xFF7A5934)
private val KIWI_SEED = Color(0xFF2A1E12)
private val KIWI_RAY = Color(0x38FFFFF0)
private val KIWI_CORE = Color(0xFFF4F1D0)
private val ORANGE_RIND = Color(0xFFEF7D12)
private val ORANGE_PITH = Color(0xFFFFF3DA)
private val ORANGE_JUICE = Color(0x66FFF0C0)

private val KiwiFlesh = Brush.radialGradient(
    0.2f to Color(0xFFE4EFB4),
    0.45f to Color(0xFFAED662),
    0.75f to Color(0xFF86BF3C),
    1f to Color(0xFF6DA62E),
    center = Offset.Zero,
    radius = KIWI_FLESH_RADIUS,
)
private val OrangeFlesh = Brush.radialGradient(
    0f to Color(0xFFFFC560),
    1f to Color(0xFFFF9A22),
    center = Offset.Zero,
    radius = ORANGE_FLESH_RADIUS,
)

/** Sizes a square board inside the space available, with optional A-H and 1-8 labels. */
@Composable
fun BoardFrame(
    showCoordinates: Boolean,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = alignment) {
        val labelSize = if (showCoordinates) 16.dp else 0.dp
        val side = minOf(maxWidth - labelSize, maxHeight - labelSize)
        Column(Modifier.width(side + labelSize)) {
            if (showCoordinates) {
                Row(Modifier.fillMaxWidth().height(labelSize)) {
                    Spacer(Modifier.width(labelSize))
                    repeat(BOARD_SIZE) { file ->
                        BoardLabel(FILE_LABELS[file].toString(), Modifier.weight(1f))
                    }
                }
            }
            Row(Modifier.height(side)) {
                if (showCoordinates) {
                    Column(Modifier.width(labelSize).fillMaxHeight()) {
                        repeat(BOARD_SIZE) { rank ->
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                BoardLabel("${rank + 1}", Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Box(Modifier.size(side).testTag("board_square")) { content() }
            }
        }
    }
}

@Composable
private fun BoardLabel(text: String, modifier: Modifier) {
    // The label strip keeps its size, so this ignores the system font setting to stay inside it.
    val size = with(LocalDensity.current) { 11.dp.toSp() }
    Text(
        text = text,
        modifier = modifier,
        textAlign = TextAlign.Center,
        fontSize = size,
        lineHeight = size,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Runs [animation] once from its start, then reports its id to [onFinished]. */
@Composable
fun rememberFlipClock(animation: FlipAnimation?, onFinished: (Long) -> Unit): Animatable<Float, AnimationVector1D>? {
    val clock = remember(animation?.id) { animation?.let { Animatable(0f) } }
    LaunchedEffect(animation?.id) {
        if (animation != null && clock != null) {
            clock.animateTo(
                targetValue = animation.totalMs.toFloat(),
                animationSpec = tween(animation.totalMs, easing = LinearEasing),
            )
            onFinished(animation.id)
        }
    }
    return clock
}

/** How much of [turn] is still to go: 1 as it starts, easing to 0, then its id goes to [onFinished]. */
@Composable
fun rememberBoardTurn(turn: BoardTurn?, onFinished: (Long) -> Unit): Animatable<Float, AnimationVector1D>? {
    val remaining = remember(turn?.id) { turn?.let { Animatable(1f) } }
    LaunchedEffect(turn?.id) {
        if (turn != null && remaining != null) {
            remaining.animateTo(0f, tween(BOARD_TURN_MS, easing = FastOutSlowInEasing))
            onFinished(turn.id)
        }
    }
    return remaining
}

/**
 * Shows the board as it was before [turn] and swings it into place: back a quarter turn for a
 * rotation, or a half turn about the upright axis for a mirror, edge-on halfway. Only the layer
 * redraws as it moves.
 */
fun Modifier.turning(turn: BoardTurn?, remaining: Animatable<Float, AnimationVector1D>?): Modifier =
    if (turn == null || remaining == null) {
        this
    } else {
        graphicsLayer {
            when (turn.symmetry) {
                BoardSymmetry.ROTATE -> {
                    val degrees = -90f * remaining.value
                    rotationZ = degrees
                    // Shrunk just enough that the turning square stays inside its own place.
                    val radians = degrees * PI.toFloat() / 180f
                    val fit = 1f / (abs(cos(radians)) + abs(sin(radians)))
                    scaleX = fit
                    scaleY = fit
                }
                BoardSymmetry.MIRROR -> {
                    rotationY = 180f * remaining.value
                    cameraDistance = MIRROR_CAMERA_DISTANCE * density
                }
            }
        }
    }

private const val BOARD_TURN_MS = 250
private const val MIRROR_CAMERA_DISTANCE = 32f

/** Only reads [clock] while [animation] is set, so an idle board never redraws. */
@Composable
fun BoardCanvas(
    position: Position,
    palette: BoardPalette,
    modifier: Modifier = Modifier,
    legalMoves: Long = 0L,
    lastMove: Int? = null,
    hint: Int? = null,
    played: Int? = null,
    highlights: Long = 0L,
    animation: FlipAnimation? = null,
    clock: Animatable<Float, AnimationVector1D>? = null,
    wave: DiscWave? = null,
    /** A border drawn around the board, which marks a play test. */
    outline: Color? = null,
) {
    val holiday = LocalHoliday.current
    Canvas(modifier.fillMaxSize()) {
        val cell = size.width / BOARD_SIZE
        drawBoard(cell, palette)
        for (square in Squares.list(highlights)) {
            drawRect(
                color = palette.hint.copy(alpha = HIGHLIGHT_ALPHA),
                topLeft = Offset(Squares.file(square) * cell, Squares.rank(square) * cell),
                size = Size(cell, cell),
            )
        }
        val elapsed = if (animation != null && clock != null) clock.value else null

        for (square in Squares.list(legalMoves)) {
            drawCircle(palette.legal, cell * 0.14f, centerOf(square, cell))
        }
        for (square in 0 until Squares.COUNT) {
            val disc = position.discAt(square) ?: continue
            val marked = square == lastMove
            if (animation != null && elapsed != null && animation.isFlipping(square)) {
                val progress = animation.progress(square, elapsed)
                val face = if (progress < 0.5f) disc.opposite else disc
                drawDisc(square, face, abs(1f - 2f * progress), 1f, cell, palette, holiday, marked)
            } else if (animation != null && elapsed != null && animation.placed == square) {
                val pop = (elapsed / POP_MS).coerceIn(0f, 1f)
                drawDisc(square, disc, 1f, 0.6f + 0.4f * pop, cell, palette, holiday, marked)
            } else if (wave?.turnAt(square) != null) {
                // A full turn: the other face shows through the middle half, and the disc lifts a little.
                val turn = wave.turnAt(square) ?: 0f
                val face = if (turn > 0.25f && turn < 0.75f) disc.opposite else disc
                val lift = 1f + WAVE_LIFT * sin(PI.toFloat() * turn)
                drawDisc(square, face, abs(cos(2f * PI.toFloat() * turn)), lift, cell, palette, holiday, marked)
            } else {
                drawDisc(square, disc, 1f, 1f, cell, palette, holiday, marked)
            }
        }
        if (lastMove != null) {
            val onDisc = position.discAt(lastMove)
            if (onDisc != null) {
                drawCircle(palette.disc(onDisc.opposite), cell * 0.07f, centerOf(lastMove, cell))
            }
        }
        if (played != null) {
            drawCircle(
                color = palette.playedRing,
                radius = cell * 0.38f,
                center = centerOf(played, cell),
                style = Stroke(width = 3.dp.toPx()),
            )
        }
        if (hint != null) {
            drawCircle(
                color = palette.hint,
                radius = cell * 0.38f,
                center = centerOf(hint, cell),
                style = Stroke(width = 3.dp.toPx()),
            )
        }
        drawOutline(outline)
    }
}

/** A border just inside the board's edge, drawn over everything else. Nothing when [outline] is null. */
private fun DrawScope.drawOutline(outline: Color?) {
    if (outline == null) return
    val width = OUTLINE_WIDTH.toPx()
    drawRoundRect(
        color = outline,
        topLeft = Offset(width / 2f, width / 2f),
        size = Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(size.width / BOARD_SIZE * 0.12f),
        style = Stroke(width = width),
    )
}

/** Each scored square's predicted final margin, the best in the hint color. */
@Composable
fun MoveScoreLabels(scores: List<RankedMove>, palette: BoardPalette, modifier: Modifier = Modifier) {
    val best = scores.firstOrNull()?.score ?: return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val cell = maxWidth / BOARD_SIZE
        // Sized from the cell so a larger system font cannot push it out of the square.
        val fontSize = with(LocalDensity.current) { (cell * 0.34f).toSp() }
        for (move in scores) {
            val color = when {
                move.score == best -> palette.hint
                best - move.score >= MoveQuality.MISTAKE_DISCS -> palette.badScoreText
                else -> palette.scoreText
            }
            Box(
                Modifier
                    .offset(cell * Squares.file(move.square), cell * Squares.rank(move.square))
                    .size(cell)
                    .testTag("score_${Squares.name(move.square)}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = signedScore(move.score),
                    color = color,
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun centerOf(square: Int, cell: Float): Offset =
    Offset((Squares.file(square) + 0.5f) * cell, (Squares.rank(square) + 0.5f) * cell)

private fun DrawScope.drawBoard(cell: Float, palette: BoardPalette) {
    val corner = if (palette.boardStyle == BoardStyle.PIXEL) CornerRadius.Zero else CornerRadius(cell * 0.12f)
    drawRoundRect(color = palette.board, cornerRadius = corner)
    when (palette.boardStyle) {
        BoardStyle.PLAIN -> drawGrid(cell, palette.line, 1.dp.toPx())
        BoardStyle.CLASSIC -> {
            drawGrid(cell, palette.line, 1.dp.toPx())
            for (x in listOf(2, 6)) {
                for (y in listOf(2, 6)) drawCircle(palette.line, cell * 0.075f, Offset(cell * x, cell * y))
            }
        }
        BoardStyle.STARFIELD -> {
            for (star in Stars) {
                drawCircle(star.color, cell * star.radius, Offset(star.x * size.width, star.y * size.height))
            }
            drawGrid(cell, palette.line, 1.dp.toPx())
        }
        // A wide faint line under a thin bright one reads as a glow. The frame keeps the dark board apart from the dark screen.
        BoardStyle.NEON -> {
            val glow = palette.line.copy(alpha = NEON_GLOW_ALPHA)
            drawGrid(cell, glow, 5.dp.toPx())
            drawGrid(cell, palette.line, 1.dp.toPx())
            val inset = 1.5.dp.toPx()
            for ((color, width) in listOf(glow to 5.dp.toPx(), palette.line to 1.5.dp.toPx())) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - 2 * inset, size.height - 2 * inset),
                    cornerRadius = corner,
                    style = Stroke(width),
                )
            }
        }
        BoardStyle.SKETCH -> withTransform({ scale(size.width, size.height, pivot = Offset.Zero) }) {
            drawPath(SketchGrid, palette.line, style = Stroke(1.3.dp.toPx() / size.width, cap = StrokeCap.Round))
        }
        BoardStyle.PIXEL -> {
            for (square in 0 until Squares.COUNT) {
                if ((Squares.file(square) + Squares.rank(square)) % 2 == 1) {
                    drawRect(PIXEL_CHECKER, Offset(Squares.file(square) * cell, Squares.rank(square) * cell), Size(cell, cell))
                }
            }
            drawGrid(cell, palette.line, 1.5.dp.toPx())
        }
    }
}

private fun DrawScope.drawGrid(cell: Float, color: Color, width: Float) {
    for (line in 1 until BOARD_SIZE) {
        val offset = cell * line
        drawLine(color, Offset(offset, 0f), Offset(offset, size.height), width)
        drawLine(color, Offset(0f, offset), Offset(size.width, offset), width)
    }
}

private fun DrawScope.drawDisc(
    square: Int,
    disc: Disc,
    xScale: Float,
    scale: Float,
    cell: Float,
    palette: BoardPalette,
    holiday: Holiday?,
    /** Carries the last-move dot, which the holiday emblem leaves room for. */
    marked: Boolean,
) {
    val center = centerOf(square, cell)
    val halfHeight = cell * 0.41f * scale
    val halfWidth = halfHeight * xScale
    val shadowDrop = cell * 0.03f
    drawOval(
        color = palette.discShadow,
        topLeft = Offset(center.x - halfWidth, center.y - halfHeight + shadowDrop),
        size = Size(halfWidth * 2f, halfHeight * 2f),
    )
    when (palette.discStyle) {
        DiscStyle.FLAT -> {
            val base = palette.disc(disc)
            drawOval(
                color = base,
                topLeft = Offset(center.x - halfWidth, center.y - halfHeight),
                size = Size(halfWidth * 2f, halfHeight * 2f),
            )
            // Squashed with the disc, so the emblem turns with it like the fruit slices do.
            if (holiday != null) drawHolidayEmblem(holiday, disc, base, center, halfWidth, halfHeight, clearCentre = marked)
            if (disc == Disc.BLACK) {
                drawOval(
                    color = palette.blackDiscRim,
                    topLeft = Offset(center.x - halfWidth, center.y - halfHeight),
                    size = Size(halfWidth * 2f, halfHeight * 2f),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }
        // Squashing the whole slice keeps it turning like a coin.
        DiscStyle.FRUIT -> if (halfWidth > 0f) drawFruitSlice(disc, center, halfWidth, halfHeight)
        DiscStyle.PLANET, DiscStyle.NEON, DiscStyle.SKETCH, DiscStyle.PIXEL ->
            drawDiscArt(palette.discStyle, disc, center, halfWidth, halfHeight)
    }
}

/** A disc as the board draws it, without the shadow, for small places like the score chips. */
@Composable
fun DiscIcon(side: Disc, palette: BoardPalette, modifier: Modifier = Modifier) {
    // A black disc needs its rim on a dark card and a white disc needs one on a light card.
    val rim = if (side == Disc.BLACK) palette.blackDiscRim else MaterialTheme.colorScheme.outline
    val holiday = LocalHoliday.current
    Canvas(modifier) {
        when (palette.discStyle) {
            DiscStyle.FLAT -> {
                val radius = size.minDimension / 2
                drawCircle(palette.disc(side))
                if (holiday != null) drawHolidayEmblem(holiday, side, palette.disc(side), center, radius, radius)
                drawCircle(rim, style = Stroke(1.dp.toPx()))
            }
            DiscStyle.FRUIT -> drawFruitSlice(side, center, size.minDimension / 2, size.minDimension / 2)
            DiscStyle.PLANET, DiscStyle.NEON, DiscStyle.SKETCH, DiscStyle.PIXEL ->
                drawDiscArt(palette.discStyle, side, center, size.minDimension / 2, size.minDimension / 2)
        }
    }
}

/** Black is a kiwi slice and white an orange slice, filling the oval around [center]. */
private fun DrawScope.drawFruitSlice(side: Disc, center: Offset, radiusX: Float, radiusY: Float) {
    withTransform({
        translate(center.x, center.y)
        scale(radiusX, radiusY, pivot = Offset.Zero)
    }) {
        if (side == Disc.BLACK) {
            drawCircle(KIWI_SKIN, radius = 1f, center = Offset.Zero)
            drawCircle(KiwiFlesh, radius = KIWI_FLESH_RADIUS, center = Offset.Zero)
            drawPath(KiwiRays, KIWI_RAY)
            drawPath(KiwiSeeds, KIWI_SEED)
            drawCircle(KIWI_CORE, radius = KIWI_CORE_RADIUS, center = Offset.Zero)
        } else {
            drawCircle(ORANGE_RIND, radius = 1f, center = Offset.Zero)
            drawCircle(ORANGE_PITH, radius = ORANGE_PITH_RADIUS, center = Offset.Zero)
            drawPath(OrangeSegments, OrangeFlesh)
            drawPath(OrangeJuice, ORANGE_JUICE)
            drawCircle(ORANGE_PITH, radius = ORANGE_CENTRE_RADIUS, center = Offset.Zero)
        }
    }
}

// Built once on first use, in the slices' radius-1 space.
private val KiwiSeeds: Path by lazy {
    Path().apply {
        repeat(KIWI_SEEDS) { seed ->
            val distance = if (seed % 2 == 0) 0.38f else 0.47f
            addRadialOval(TURN * seed / KIWI_SEEDS, distance, halfLength = 0.075f, halfWidth = 0.034f)
        }
    }
}

private val KiwiRays: Path by lazy {
    Path().apply {
        repeat(KIWI_RAYS) { ray ->
            addRadialOval(TURN * (ray + 0.5f) / KIWI_RAYS, 0.56f, halfLength = 0.32f, halfWidth = 0.014f)
        }
    }
}

/** Wedges with rounded outer corners, a membrane's width apart. */
private val OrangeSegments: Path by lazy {
    Path().apply {
        val step = TURN / ORANGE_SEGMENTS
        val inset = ORANGE_MEMBRANE / 2
        val outer = ORANGE_FLESH_RADIUS
        val reach = sqrt(outer * outer - inset * inset)
        val cornerAngle = atan2(inset, reach)
        val roundAngle = ORANGE_CORNER / outer
        val rim = Rect(-outer, -outer, outer, outer)
        repeat(ORANGE_SEGMENTS) { segment ->
            val start = step * segment
            val end = start + step
            // Each straight side runs beside a spoke, half a membrane into the segment.
            fun side(spoke: Float, inward: Float, along: Float) =
                polar(along, spoke) + polar(inset, spoke + inward * TURN / 4)
            val apex = polar(inset / sin(step / 2), start + step / 2)
            val firstStraight = side(start, 1f, reach - ORANGE_CORNER)
            val firstCorner = side(start, 1f, reach)
            val lastCorner = side(end, -1f, reach)
            val lastStraight = side(end, -1f, reach - ORANGE_CORNER)
            val arcStart = start + cornerAngle + roundAngle
            val arcEnd = end - cornerAngle - roundAngle
            val arcFrom = polar(outer, arcStart)
            moveTo(apex.x, apex.y)
            lineTo(firstStraight.x, firstStraight.y)
            quadraticTo(firstCorner.x, firstCorner.y, arcFrom.x, arcFrom.y)
            arcTo(rim, degrees(arcStart), degrees(arcEnd - arcStart), forceMoveTo = false)
            quadraticTo(lastCorner.x, lastCorner.y, lastStraight.x, lastStraight.y)
            close()
        }
    }
}

private val OrangeJuice: Path by lazy {
    Path().apply {
        repeat(ORANGE_SEGMENTS) { segment ->
            val middle = TURN * (segment + 0.5f) / ORANGE_SEGMENTS
            addRadialOval(middle - 0.06f, 0.5f, halfLength = 0.17f, halfWidth = 0.035f)
        }
    }
}

private fun polar(distance: Float, angle: Float) = Offset(cos(angle) * distance, sin(angle) * distance)

private fun degrees(radians: Float) = radians * 360f / TURN

/** Adds an oval [distance] from the origin whose long axis points at the origin. */
private fun Path.addRadialOval(angle: Float, distance: Float, halfLength: Float, halfWidth: Float) {
    val along = polar(1f, angle)
    val across = Offset(-along.y, along.x)
    val middle = along * distance
    fun at(a: Float, b: Float) = middle + along * (halfLength * a) + across * (halfWidth * b)
    val k = QUARTER_ELLIPSE
    val quarters = listOf(
        listOf(at(1f, k), at(k, 1f), at(0f, 1f)),
        listOf(at(-k, 1f), at(-1f, k), at(-1f, 0f)),
        listOf(at(-1f, -k), at(-k, -1f), at(0f, -1f)),
        listOf(at(k, -1f), at(1f, -k), at(1f, 0f)),
    )
    val start = at(1f, 0f)
    moveTo(start.x, start.y)
    for ((first, second, end) in quarters) cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
    close()
}

// Board themes' own disc art, drawn on a disc of radius 1 around the origin like the fruit slices.
// Each keeps its middle plain enough for the last-move dot and its edge for the hint and played rings.

/** Draws [style]'s art for [side], squashed into the oval around [center] so it turns like a coin. */
private fun DrawScope.drawDiscArt(style: DiscStyle, side: Disc, center: Offset, radiusX: Float, radiusY: Float) {
    if (radiusX <= 0f || radiusY <= 0f) return
    withTransform({
        translate(center.x, center.y)
        scale(radiusX, radiusY, pivot = Offset.Zero)
    }) {
        when (style) {
            DiscStyle.FLAT, DiscStyle.FRUIT -> Unit
            DiscStyle.PLANET -> if (side == Disc.BLACK) drawPlanet() else drawMoon()
            DiscStyle.NEON -> if (side == Disc.BLACK) drawNeonRing() else drawNeonLight()
            DiscStyle.SKETCH -> if (side == Disc.BLACK) drawInkedDisc() else drawHollowDisc()
            DiscStyle.PIXEL -> drawPixelDisc(side)
        }
    }
}

/** A dark planet lit from the top left, with faint bands and a thin atmosphere against the night board. */
private fun DrawScope.drawPlanet() {
    drawCircle(PlanetSurface, radius = 1f, center = Offset.Zero)
    drawPath(PlanetBands, PLANET_BAND)
    drawCircle(PLANET_ATMOSPHERE, radius = 0.955f, center = Offset.Zero, style = Stroke(0.07f))
}

/** A pale moon with a few craters, kept clear of the middle. */
private fun DrawScope.drawMoon() {
    drawCircle(MoonSurface, radius = 1f, center = Offset.Zero)
    drawPath(MoonCraters, MOON_CRATER)
    drawPath(MoonCraterFloors, MOON_CRATER_FLOOR)
}

/** A dark disc with a glowing pink ring well inside its edge. */
private fun DrawScope.drawNeonRing() {
    drawCircle(NEON_DARK, radius = 1f, center = Offset.Zero)
    drawCircle(NEON_PINK.copy(alpha = NEON_GLOW_ALPHA), radius = NEON_RING, center = Offset.Zero, style = Stroke(0.3f))
    drawCircle(NEON_PINK, radius = NEON_RING, center = Offset.Zero, style = Stroke(0.12f))
    drawCircle(NEON_PINK_CORE, radius = NEON_RING, center = Offset.Zero, style = Stroke(0.04f))
    drawCircle(NEON_PINK.copy(alpha = 0.45f), radius = 0.97f, center = Offset.Zero, style = Stroke(0.04f))
}

/** A bright disc in a cyan glow. */
private fun DrawScope.drawNeonLight() {
    drawCircle(NEON_CYAN.copy(alpha = 0.3f), radius = 1f, center = Offset.Zero, style = Stroke(0.16f))
    drawCircle(NeonLightFace, radius = 0.96f, center = Offset.Zero)
    drawCircle(NEON_CYAN, radius = 0.88f, center = Offset.Zero, style = Stroke(0.1f))
    drawCircle(Color.White, radius = 0.88f, center = Offset.Zero, style = Stroke(0.03f))
}

/** Filled in with ink, the pen's hatching showing faintly through, round a pencilled outline that also shows on a dark card. */
private fun DrawScope.drawInkedDisc() {
    drawPath(InkBlot, INK)
    drawPath(InkHatching, INK_HATCHING, style = Stroke(0.035f, cap = StrokeCap.Round))
    drawPath(PenLoop, PENCIL, style = PEN_STROKE)
}

/** A hollow pen circle drawn twice round, on a page a shade lighter than the board. */
private fun DrawScope.drawHollowDisc() {
    drawPath(InkBlot, PAGE)
    drawPath(PenLoop, INK, style = PEN_STROKE)
    drawPath(PenEcho, INK.copy(alpha = 0.5f), style = Stroke(0.045f, cap = StrokeCap.Round))
}

/** A 12-pixel disc: black with a pale outline and a dull shine, white with a dark outline and a shaded side. */
private fun DrawScope.drawPixelDisc(side: Disc) {
    // A 12 by 12 image scaled up unsmoothed keeps the pixels square and seamless on every Android
    // version. A path of the pixels drew nothing in tests run as Android 8.
    drawImage(
        if (side == Disc.BLACK) DarkPixelDisc else LightPixelDisc,
        dstOffset = IntOffset(-1, -1),
        dstSize = IntSize(2, 2),
        filterQuality = FilterQuality.None,
    )
}

private val PlanetSurface = Brush.radialGradient(
    0f to Color(0xFF5E5689),
    0.5f to Color(0xFF302A4C),
    1f to Color(0xFF15121F),
    center = Offset(-0.38f, -0.42f),
    radius = 1.55f,
)
private val PLANET_BAND = Color(0x30B7A6FF)
private val PLANET_ATMOSPHERE = Color(0xFF7F8BC9)

private val PlanetBands: Path by lazy {
    val bands = Path().apply {
        addOval(Rect(-1.2f, -0.46f, 1.2f, -0.24f))
        addOval(Rect(-1.2f, 0.16f, 1.2f, 0.46f))
    }
    Path.combine(PathOperation.Intersect, bands, Path().apply { addOval(Rect(Offset.Zero, 0.93f)) })
}

private val MoonSurface = Brush.radialGradient(
    0f to Color(0xFFFFFEF8),
    0.55f to Color(0xFFE9E6DC),
    1f to Color(0xFFC6C1B1),
    center = Offset(-0.32f, -0.38f),
    radius = 1.6f,
)
private val MOON_CRATER = Color(0xFFC4BEAD)
private val MOON_CRATER_FLOOR = Color(0xFFD9D4C6)

/** Each crater's middle and radius. */
private val MOON_CRATER_SPOTS = listOf(
    Offset(0.4f, -0.28f) to 0.2f,
    Offset(-0.42f, 0.3f) to 0.17f,
    Offset(0.2f, 0.52f) to 0.12f,
    Offset(-0.28f, -0.54f) to 0.1f,
    Offset(0.64f, 0.24f) to 0.09f,
)

private val MoonCraters: Path by lazy {
    Path().apply { for ((middle, radius) in MOON_CRATER_SPOTS) addOval(Rect(middle, radius)) }
}

/** Lit on the far side from the light, which makes the rim above read as a shadowed wall. */
private val MoonCraterFloors: Path by lazy {
    Path().apply { for ((middle, radius) in MOON_CRATER_SPOTS) addOval(Rect(middle + Offset(0.3f, 0.3f) * radius, radius * 0.72f)) }
}

private const val NEON_GLOW_ALPHA = 0.22f
private const val NEON_RING = 0.7f
private val NEON_DARK = Color(0xFF15111F)
private val NEON_PINK = Color(0xFFFF3DCB)
private val NEON_PINK_CORE = Color(0xFFFFC7F2)
private val NEON_CYAN = Color(0xFF33E1FF)
private val NeonLightFace = Brush.radialGradient(
    0f to Color.White,
    0.6f to Color(0xFFE8FBFF),
    1f to Color(0xFFA6F0FF),
    center = Offset.Zero,
    radius = 0.96f,
)

private val INK = Color(0xFF262A36)
private val PENCIL = Color(0xFF6A7084)
private val INK_HATCHING = Color(0x30FFFFFF)
private val PAGE = Color(0xFFFBF8EF)
private val PEN_STROKE = Stroke(0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** A disc a little out of round, as a pen fills it. */
private val InkBlot: Path by lazy {
    val points = List(SKETCH_STEPS) { step ->
        val angle = TURN * step / SKETCH_STEPS
        polar(0.92f + 0.02f * sin(3 * angle + 0.7f) + 0.012f * sin(7 * angle + 2.1f), angle)
    }
    Path().apply {
        val start = (points.last() + points.first()) / 2f
        moveTo(start.x, start.y)
        for ((index, point) in points.withIndex()) {
            val next = (point + points[(index + 1) % points.size]) / 2f
            quadraticTo(point.x, point.y, next.x, next.y)
        }
        close()
    }
}

private val InkHatching: Path by lazy {
    Path().apply {
        val along = polar(1f, -TURN / 8)
        val across = polar(1f, TURN / 8)
        for (line in -4..4) {
            val offset = line * 0.17f
            val half = sqrt(0.74f - offset * offset)
            val start = across * offset - along * half
            val end = across * offset + along * half
            moveTo(start.x, start.y)
            lineTo(end.x, end.y)
        }
    }
}

/** Once round and a little past where it began, drifting outwards as a quick pen circle does. */
private val PenLoop: Path by lazy { penStroke(Offset.Zero, from = -2.3f, sweep = TURN + 0.6f, radius = 0.88f, drift = 0.06f) }

private val PenEcho: Path by lazy { penStroke(Offset(0.025f, -0.02f), from = 1.2f, sweep = TURN * 0.55f, radius = 0.84f, drift = 0.03f) }

private const val SKETCH_STEPS = 48

private fun penStroke(middle: Offset, from: Float, sweep: Float, radius: Float, drift: Float): Path {
    val steps = (SKETCH_STEPS * sweep / TURN).toInt()
    val points = List(steps + 1) { step ->
        val done = step.toFloat() / steps
        val angle = from + sweep * done
        middle + polar(radius + drift * done + 0.012f * sin(5 * angle), angle)
    }
    return Path().apply {
        moveTo(points.first().x, points.first().y)
        for (index in 1 until points.size - 1) {
            val next = (points[index] + points[index + 1]) / 2f
            quadraticTo(points[index].x, points[index].y, next.x, next.y)
        }
        lineTo(points.last().x, points.last().y)
    }
}

/** Grid lines that wander and bow a little, each drawn on its own, and a frame whose corners overshoot. */
private val SketchGrid: Path by lazy {
    val random = Random(SKETCH_SEED)
    fun wobble() = (random.nextFloat() - 0.5f) * 0.008f
    Path().apply {
        fun stroke(from: Offset, to: Offset) {
            val bow = (from + to) / 2f + Offset(wobble(), wobble())
            moveTo(from.x, from.y)
            quadraticTo(bow.x, bow.y, to.x, to.y)
        }
        for (line in 1 until BOARD_SIZE) {
            val at = line / BOARD_SIZE.toFloat()
            stroke(Offset(at + wobble(), 0.012f), Offset(at + wobble(), 0.988f))
            stroke(Offset(0.012f, at + wobble()), Offset(0.988f, at + wobble()))
        }
        val edge = 0.012f
        stroke(Offset(0.004f, edge + wobble()), Offset(0.996f, edge + wobble()))
        stroke(Offset(0.004f, 1f - edge + wobble()), Offset(0.996f, 1f - edge + wobble()))
        stroke(Offset(edge + wobble(), 0.004f), Offset(edge + wobble(), 0.996f))
        stroke(Offset(1f - edge + wobble(), 0.004f), Offset(1f - edge + wobble(), 0.996f))
    }
}

private const val SKETCH_SEED = 7

private class Star(val x: Float, val y: Float, val radius: Float, val color: Color)

/** Scattered over the board in board widths, with radii in cells so a small preview keeps the look. */
private val Stars: List<Star> by lazy {
    val random = Random(STAR_SEED)
    val tints = listOf(Color.White, Color.White, Color(0xFFCFE0FF), Color(0xFFFFF1C9))
    List(STAR_COUNT) {
        val bright = random.nextFloat()
        Star(
            x = random.nextFloat(),
            y = random.nextFloat(),
            radius = 0.012f + 0.02f * bright * bright,
            color = tints[random.nextInt(tints.size)].copy(alpha = 0.35f + 0.55f * bright),
        )
    }
}

private const val STAR_SEED = 42
private const val STAR_COUNT = 90

private val PIXEL_CHECKER = Color(0x14FFFFFF)
private val PIXEL_DARK = Color(0xFF1C1C28)
private val PIXEL_DARK_SHINE = Color(0xFF45455F)
private val PIXEL_DARK_EDGE = Color(0xFF8C99B8)
private val PIXEL_LIGHT = Color(0xFFF2F2EE)
private val PIXEL_LIGHT_SHADE = Color(0xFFBCC1D2)
private val PIXEL_LIGHT_EDGE = Color(0xFF141420)
private const val PIXELS = 12

/** Whether the pixel in [column] and [row] of the 12 by 12 grid is part of the disc. */
private fun pixelInside(column: Int, row: Int): Boolean {
    if (column !in 0 until PIXELS || row !in 0 until PIXELS) return false
    val x = (column + 0.5f) * 2f / PIXELS - 1f
    val y = (row + 0.5f) * 2f / PIXELS - 1f
    return x * x + y * y <= 0.97f
}

private fun pixelEdge(column: Int, row: Int) = pixelInside(column, row) &&
    listOf(column - 1 to row, column + 1 to row, column to row - 1, column to row + 1).any { (c, r) -> !pixelInside(c, r) }

/** A short bright stroke up and to the left. */
private fun pixelShine(column: Int, row: Int) = (column to row) in listOf(3 to 2, 4 to 2, 2 to 3, 2 to 4, 3 to 3)

/** The inner pixels along the lower right. */
private fun pixelShade(column: Int, row: Int) = pixelInside(column, row) && !pixelEdge(column, row) &&
    (pixelEdge(column + 1, row) || pixelEdge(column, row + 1) || pixelEdge(column + 1, row + 1)) &&
    column + row >= PIXELS - 1

/** The 12 by 12 disc with each pixel's [color], transparent where it gives none. */
private fun pixelImage(color: (column: Int, row: Int) -> Color?): ImageBitmap {
    val colors = IntArray(PIXELS * PIXELS) { (color(it % PIXELS, it / PIXELS) ?: Color.Transparent).toArgb() }
    return Bitmap.createBitmap(colors, PIXELS, PIXELS, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val DarkPixelDisc: ImageBitmap by lazy {
    pixelImage { column, row ->
        when {
            pixelEdge(column, row) -> PIXEL_DARK_EDGE
            pixelShine(column, row) -> PIXEL_DARK_SHINE
            pixelInside(column, row) -> PIXEL_DARK
            else -> null
        }
    }
}

private val LightPixelDisc: ImageBitmap by lazy {
    pixelImage { column, row ->
        when {
            pixelEdge(column, row) -> PIXEL_LIGHT_EDGE
            pixelShade(column, row) -> PIXEL_LIGHT_SHADE
            pixelInside(column, row) -> PIXEL_LIGHT
            else -> null
        }
    }
}

/** 64 transparent tap targets laid over the canvas, tagged like `cell_d3`. */
@Composable
fun CellGrid(
    tagPrefix: String,
    clickLabel: String,
    isEnabled: (Int) -> Boolean,
    describe: (Int) -> String,
    onCell: (Int) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        repeat(BOARD_SIZE) { rank ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                repeat(BOARD_SIZE) { file ->
                    val square = Squares.of(file, rank)
                    val description = describe(square)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("${tagPrefix}_${Squares.name(square)}")
                            .semantics { contentDescription = description }
                            .clickable(
                                interactionSource = null,
                                indication = null,
                                enabled = isEnabled(square),
                                onClickLabel = clickLabel,
                                role = Role.Button,
                                onClick = { onCell(square) },
                            ),
                    )
                }
            }
        }
    }
}

fun describeSquare(position: Position, square: Int, isLegalMove: Boolean): String {
    val name = Squares.name(square).uppercase()
    val contents = when (position.discAt(square)) {
        Disc.BLACK -> "black disc"
        Disc.WHITE -> "white disc"
        null -> if (isLegalMove) "empty, legal move" else "empty"
    }
    return "$name, $contents"
}
