package app.flipfield.ui

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.flipfield.data.AnimationSpeed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flipfield.data.Settings
import app.flipfield.engine.RankedMove
import app.flipfield.game.Disc
import app.flipfield.game.GameMode
import app.flipfield.game.GameReview
import app.flipfield.game.MoveQuality
import app.flipfield.game.Ply
import app.flipfield.game.ReviewSummary
import app.flipfield.game.Squares
import app.flipfield.ui.theme.BoardPalette
import app.flipfield.ui.theme.palette
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MIN_CHART_RANGE = 8
private val CHART_HEIGHT = 76.dp

/** Roughly what everything but the board needs, so the board fills what is left without pushing it off screen. */
private val RESERVED_HEIGHT = 396.dp
private val MIN_BOARD_HEIGHT = 240.dp

/** The score chips' row. */
private val CHIPS_HEIGHT = 64.dp

/** How long replay stays on each move. */
internal enum class ReplaySpeed(val label: String, val spoken: String, val intervalMs: Long) {
    QUARTER("0.25×", "quarter", 4800),
    HALF("0.5×", "half", 2400),
    NORMAL("1×", "normal", 1200),
    DOUBLE("2×", "double", 600),
    QUADRUPLE("4×", "4 times", 300);

    /** A flip ends a little before the next move, so the finished position shows for a moment. */
    val flipBudgetMs: Int get() = (intervalMs * 3 / 4).toInt()

    val next: ReplaySpeed get() = entries[(ordinal + 1) % entries.size]
}

/** Below this a flip is too quick to read, so the move just appears. */
private const val MIN_FLIP_MS = 80

/** The flip for [ply], sped up to end within [withinMs]. Null for a pass, the Instant setting or a flip too quick to see. */
internal fun replayFlip(ply: Ply, id: Long, speed: AnimationSpeed, withinMs: Int): FlipAnimation? {
    if (ply.isPass || !speed.animates) return null
    val full = FlipAnimation(id, ply.square, ply.flips, ply.mover, speed.flipMs, speed.staggerMs)
    if (full.totalMs <= withinMs) return full
    val scale = withinMs.toFloat() / full.totalMs
    val flipMs = (speed.flipMs * scale).toInt()
    if (flipMs < MIN_FLIP_MS) return null
    return full.copy(flipMs = flipMs, staggerMs = (speed.staggerMs * scale).toInt())
}

/** A flip that belongs to the board at [cursor], and only shows while the review is there. */
private class ReplayFlip(val cursor: Int, val animation: FlipAnimation)

private val TRANSPORT_PADDING = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
private val PLAY_GLYPH = 12.sp

/** [moveScores] are the scores of every legal move at the cursor, once scored, for the menu's Move scores. */
@Composable
fun ReviewScreen(review: GameReview, settings: Settings, viewModel: AppViewModel, moveScores: List<RankedMove>? = null) {
    BackHandler(onBack = viewModel::exitReview)
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    // Registered after the one above, so while the menu is open back closes it first.
    BackHandler(enabled = menuOpen) { menuOpen = false }
    val assessment = review.currentAssessment
    val played = review.currentPly?.takeIf { !it.isPass }?.square
    val palette = settings.boardTheme.palette()

    var playing by rememberSaveable { mutableStateOf(false) }
    var speed by rememberSaveable { mutableStateOf(ReplaySpeed.NORMAL) }
    var flip by remember { mutableStateOf<ReplayFlip?>(null) }
    var flipCount by remember { mutableLongStateOf(0L) }
    val animation = flip?.takeIf { it.cursor == review.cursor }?.animation
    val clock = rememberFlipClock(animation) { id -> if (flip?.animation?.id == id) flip = null }
    val latest by rememberUpdatedState(review)
    val animationSpeed by rememberUpdatedState(settings.animationSpeed)

    fun step(from: GameReview, withinMs: Int) {
        val ply = from.currentPly ?: return
        viewModel.reviewSeek(from.cursor + 1)
        flip = replayFlip(ply, ++flipCount, animationSpeed, withinMs)?.let { ReplayFlip(from.cursor + 1, it) }
    }

    // Every manual move through the game pauses the replay, so the two never fight over the cursor.
    val seek = { cursor: Int ->
        playing = false
        flip = null
        viewModel.reviewSeek(cursor)
    }

    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        do {
            delay(speed.intervalMs)
            val current = latest
            if (current.isAtEnd) break
            step(current, speed.flipBudgetMs)
        } while (current.cursor + 1 < current.plyCount)
        playing = false
    }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { playing = false }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Room is kept for the chart even when it is off, so turning it on or off never resizes the board.
        val reserved = RESERVED_HEIGHT + CHIPS_HEIGHT
        val boardHeight = (maxHeight - reserved - 86.dp).coerceIn(minOf(MIN_BOARD_HEIGHT, maxWidth), maxWidth)
        val best = assessment?.best?.takeIf { settings.reviewBestMove }
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReviewHeader(review, viewModel, onMenu = { menuOpen = true })
                ReviewScores(review, palette)
                Box(Modifier.fillMaxWidth().height(boardHeight)) {
                    BoardFrame(showCoordinates = settings.showCoordinates) {
                        BoardCanvas(
                            position = review.position,
                            palette = palette,
                            legalMoves = if (settings.reviewLegalMoves) review.position.legalMoves() else 0L,
                            hint = best,
                            played = played?.takeIf { it != best },
                            animation = animation,
                            clock = clock,
                        )
                        // Only the position they were scored for, and never over a flip still under way.
                        if (settings.reviewMoveScores && animation == null && moveScores != null) MoveScoreLabels(moveScores, palette)
                    }
                }
                if (settings.reviewChart) EvaluationChart(review, seek)
                MoveStrip(review, seek)
                MoveDetail(review)
                if (review.analysing) {
                    LinearProgressIndicator(
                        progress = { review.assessments.size / review.realPlies.size.toFloat() },
                        modifier = Modifier.fillMaxWidth().testTag("review_progress"),
                    )
                }
                if (review.failed) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "The engine could not finish this review.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f).testTag("review_failed"),
                        )
                        TextButton(onClick = viewModel::retryAnalysis, modifier = Modifier.testTag("review_try_again")) {
                            Text("Try again")
                        }
                    }
                }
                ReviewControls(review, onSeek = seek, onPause = { playing = false }, viewModel = viewModel)
            }
            // Kept in view below the scrolling part, as the game's own buttons are, so stepping
            // through the game never needs a scroll on a small phone or with large text.
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                TransportRow(
                    review = review,
                    playing = playing,
                    speed = speed,
                    onSeek = seek,
                    onStep = {
                        playing = false
                        step(review, Int.MAX_VALUE)
                    },
                    onPlay = {
                        when {
                            playing -> playing = false
                            review.isAtEnd -> {
                                seek(0)
                                playing = true
                            }
                            else -> {
                                step(review, speed.flipBudgetMs)
                                playing = review.cursor + 1 < review.plyCount
                            }
                        }
                    },
                    onSpeed = { speed = speed.next },
                )
            }
        }
        if (menuOpen) ReviewMenu(review, settings, viewModel, onClose = { menuOpen = false })
    }
}

@Composable
private fun ReviewHeader(review: GameReview, viewModel: AppViewModel, onMenu: () -> Unit) {
    val archive by viewModel.archive.collectAsStateWithLifecycle()
    val archived = review.archivedAt?.let { at -> archive.firstOrNull { it.whenMs == at } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = viewModel::exitReview, modifier = Modifier.testTag("back_button")) { Text("Back") }
        Spacer(Modifier.width(8.dp))
        ScreenTitle("Game review", Modifier.weight(1f))
        if (archived != null) {
            FavoriteStar(
                favorite = archived.favorite,
                onToggle = { viewModel.setFavorite(archived.whenMs, it) },
                modifier = Modifier.testTag("review_favorite"),
            )
        }
        TextButton(onClick = onMenu, modifier = Modifier.testTag("review_menu")) { Text("Menu") }
    }
}

/** Both sides' discs at the cursor, named as in the game, outlining whoever plays the move shown. */
@Composable
private fun ReviewScores(review: GameReview, palette: BoardPalette) {
    val mover = review.currentPly?.mover
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (side in listOf(Disc.BLACK, Disc.WHITE)) {
            ScoreChip(
                side = side,
                count = if (side == Disc.BLACK) review.position.blackCount else review.position.whiteCount,
                who = who(review, side),
                active = side == mover,
                thinkingAhead = false,
                palette = palette,
                tag = if (side == Disc.BLACK) "review_score_black" else "review_score_white",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** What the review shows, kept apart from the game's own settings, and the transcript to copy. */
@Composable
private fun ReviewMenu(review: GameReview, settings: Settings, viewModel: AppViewModel, onClose: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(SCRIM)
            .clickable(interactionSource = null, indication = null, onClick = onClose)
            .testTag("review_menu_scrim"),
    ) {
        Card(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .clickable(interactionSource = null, indication = null) {},
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Review menu", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Reversi moves", review.transcript)))
                            copied = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("copy_moves"),
                ) { Text(if (copied) "Copied" else "Copy moves") }
                OutlinedButton(
                    onClick = viewModel::exitReviewToMainMenu,
                    modifier = Modifier.fillMaxWidth().testTag("review_menu_exit"),
                ) { Text("Return to main menu") }
                SwitchRow(
                    label = "Move scores",
                    description = "Shows the predicted final disc margin of every move in the position shown",
                    checked = settings.reviewMoveScores,
                    tag = "review_menu_scores",
                ) { on -> viewModel.updateSettings { it.copy(reviewMoveScores = on) } }
                SwitchRow(
                    label = "Best move",
                    description = "Rings the engine's best move in gold. Turn it off to guess first",
                    checked = settings.reviewBestMove,
                    tag = "review_menu_best",
                ) { on -> viewModel.updateSettings { it.copy(reviewBestMove = on) } }
                SwitchRow(
                    label = "Legal moves",
                    description = "Marks every move the side to play could have made",
                    checked = settings.reviewLegalMoves,
                    tag = "review_menu_legal",
                ) { on -> viewModel.updateSettings { it.copy(reviewLegalMoves = on) } }
                SwitchRow(
                    label = "Evaluation chart",
                    description = "The line showing who was ahead through the game",
                    checked = settings.reviewChart,
                    tag = "review_menu_chart",
                ) { on -> viewModel.updateSettings { it.copy(reviewChart = on) } }
                TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).testTag("review_menu_close")) { Text("Close") }
            }
        }
    }
}

/** The human's predicted final margin over the game, one line around a zero baseline. Tap or drag to move through it. */
@Composable
private fun EvaluationChart(review: GameReview, onSeek: (Int) -> Unit) {
    val points = review.evaluation
    val range = maxOf(MIN_CHART_RANGE, points.maxOfOrNull { abs(it.second) } ?: 0)
    val line = MaterialTheme.colorScheme.primary
    val baseline = MaterialTheme.colorScheme.outline
    val ring = MaterialTheme.colorScheme.background
    val lastPly = (review.plyCount - 1).coerceAtLeast(1)
    val seek by rememberUpdatedState(onSeek)
    val current = points.firstOrNull { it.first == review.cursor }?.second
    val summary = "Predicted final margin for you over the game" +
        if (current != null) ". At this move: ${signedScore(current)}." else "."

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                text = if (review.mode == GameMode.VS_ENGINE) "Your predicted margin" else "Black's predicted margin",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (current != null) signedScore(current) else "",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag("chart_value"),
            )
        }
        Row(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            Column(Modifier.width(30.dp).height(CHART_HEIGHT), verticalArrangement = Arrangement.SpaceBetween) {
                AxisLabel(signedScore(range))
                AxisLabel("0")
                AxisLabel(signedScore(-range))
            }
            Canvas(
                Modifier
                    .weight(1f)
                    .height(CHART_HEIGHT)
                    .clipToBounds()
                    .semantics { contentDescription = summary }
                    .testTag("evaluation_chart")
                    .pointerInput(lastPly) {
                        detectTapGestures { seek((it.x / size.width * lastPly).roundToInt()) }
                    }
                    .pointerInput(lastPly) {
                        detectHorizontalDragGestures { change, _ ->
                            seek((change.position.x / size.width * lastPly).roundToInt().coerceIn(0, lastPly))
                        }
                    },
            ) {
                val inset = 4.dp.toPx()
                val width = size.width - 2f * inset
                val xOf = { ply: Int -> inset + width * ply / lastPly }
                val yOf = { score: Int -> size.height / 2f - score / range.toFloat() * (size.height / 2f - inset) }

                drawLine(baseline, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.dp.toPx())
                if (points.size >= 2) {
                    val path = Path().apply {
                        moveTo(xOf(points[0].first), yOf(points[0].second))
                        for ((ply, score) in points.drop(1)) lineTo(xOf(ply), yOf(score))
                    }
                    drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                val selectedX = xOf(review.cursor.coerceAtMost(lastPly))
                drawLine(baseline, Offset(selectedX, 0f), Offset(selectedX, size.height), 1.dp.toPx())
                if (current != null) {
                    val centre = Offset(selectedX, yOf(current))
                    drawCircle(ring, 6.dp.toPx(), centre)
                    drawCircle(line, 4.dp.toPx(), centre)
                }
            }
        }
    }
}

@Composable
private fun AxisLabel(text: String) {
    // The chart keeps its height, so this ignores the system font setting to stay inside it.
    val size = with(LocalDensity.current) { 11.dp.toSp() }
    Text(text, fontSize = size, lineHeight = size, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun who(review: GameReview, mover: Disc): String = when {
    review.mode != GameMode.VS_ENGINE -> mover.label
    mover == review.human -> "You"
    else -> "Engine"
}

/** [who] with the color added where the name alone does not say it, as in "You (Black)". */
private fun named(review: GameReview, side: Disc): String =
    if (review.mode == GameMode.VS_ENGINE) "${who(review, side)} (${side.label})" else side.label

/** Every ply as a tappable entry, marked the way a game record marks weak moves. */
@Composable
private fun MoveStrip(review: GameReview, onSeek: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(review.cursor) {
        if (review.plyCount > 0) state.scrollToItem((review.cursor - 2).coerceIn(0, review.plyCount - 1))
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().testTag("move_strip"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(review.game.history) { index, ply ->
            val quality = review.assessments[index]?.quality
            val label = "${index + 1}. ${squareLabel(ply.square)}${quality?.annotation.orEmpty()}"
            val selected = index == review.cursor
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (quality != null && quality >= MoveQuality.MISTAKE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .background(
                        if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable { onSeek(index) }
                    // Tall enough to tap comfortably, though the text itself is small.
                    .padding(horizontal = 10.dp, vertical = 14.dp)
                    .testTag("move_$index"),
            )
        }
    }
}

private fun moveHeadline(review: GameReview): String {
    val ply = review.currentPly ?: return "Final position: Black ${review.position.blackCount}, " +
        "White ${review.position.whiteCount}"
    val number = "Move ${review.cursor + 1}"
    return if (ply.isPass) {
        "$number: ${named(review, ply.mover)} had to pass"
    } else {
        "$number: ${named(review, ply.mover)} played ${Squares.name(ply.square).uppercase()}"
    }
}

private fun moveVerdict(review: GameReview): String? {
    val assessment = review.currentAssessment ?: return if (review.currentPly?.isPass == false && review.analysing) {
        "Analysing…"
    } else {
        null
    }
    val best = "Best was ${Squares.name(assessment.best).uppercase()} (${signedScore(assessment.bestScore)}), " +
        "this scored ${signedScore(assessment.playedScore)}"
    return when {
        assessment.quality == MoveQuality.BEST -> "Best move, predicted ${signedScore(assessment.bestScore)}"
        assessment.easyWin -> "Good, still an easy forced win. $best"
        else -> "${assessment.quality.label}, loses ${assessment.discsLost}. $best"
    }
}

private fun counted(count: Int, noun: String, plural: String): String = "$count ${if (count == 1) noun else plural}"

private fun summaryText(label: String, summary: ReviewSummary): String {
    val blunders = counted(summary.blunders, "blunder", "blunders")
    val mistakes = counted(summary.mistakes, "mistake", "mistakes")
    return "$label: ${summary.accuracy}% accuracy · $blunders · $mistakes"
}

@Composable
private fun MoveDetail(review: GameReview) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = moveHeadline(review),
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("review_headline"),
        )
        moveVerdict(review)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("review_verdict"),
            )
        }
        Text(
            // The chips and the headline give the colors, so these stay short enough for one line.
            text = summaryText(who(review, review.human), review.summaryFor(review.human)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("review_summary"),
        )
        Text(
            text = summaryText(who(review, review.human.opposite), review.summaryFor(review.human.opposite)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** The move-by-move buttons, with Play in the middle and the replay speed at the end. */
@Composable
private fun TransportRow(
    review: GameReview,
    playing: Boolean,
    speed: ReplaySpeed,
    onSeek: (Int) -> Unit,
    onStep: () -> Unit,
    onPlay: () -> Unit,
    onSpeed: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NavButton("«", "First move", "review_first", review.cursor > 0) { onSeek(0) }
        NavButton("‹", "Previous move", "review_back", review.cursor > 0) { onSeek(review.cursor - 1) }
        OutlinedButton(
            onClick = onPlay,
            enabled = review.plyCount > 0,
            contentPadding = TRANSPORT_PADDING,
            modifier = Modifier
                .weight(1.1f)
                .semantics { contentDescription = if (playing) "Pause" else "Play" }
                .testTag("review_play"),
        ) { PlayGlyph(playing) }
        NavButton("›", "Next move", "review_forward", !review.isAtEnd, onStep)
        NavButton("»", "Final position", "review_last", !review.isAtEnd) { onSeek(review.plyCount) }
        OutlinedButton(
            onClick = onSpeed,
            contentPadding = TRANSPORT_PADDING,
            modifier = Modifier
                .weight(1.5f)
                .semantics { contentDescription = "Replay speed: ${speed.spoken}" }
                .testTag("review_speed"),
        ) { FittedLabel(speed.label) }
    }
}

/** A triangle or two bars, drawn rather than typed so no font can turn it into an emoji. */
@Composable
private fun PlayGlyph(playing: Boolean) {
    val color = LocalContentColor.current
    val side = with(LocalDensity.current) { PLAY_GLYPH.toDp() }
    Canvas(Modifier.size(side)) {
        if (playing) {
            val bar = Size(size.width * 0.3f, size.height)
            drawRect(color, Offset(size.width * 0.1f, 0f), bar)
            drawRect(color, Offset(size.width * 0.6f, 0f), bar)
        } else {
            val triangle = Path().apply {
                moveTo(size.width * 0.15f, 0f)
                lineTo(size.width, size.height / 2f)
                lineTo(size.width * 0.15f, size.height)
                close()
            }
            drawPath(triangle, color)
        }
    }
}

@Composable
private fun ReviewControls(review: GameReview, onSeek: (Int) -> Unit, onPause: () -> Unit, viewModel: AppViewModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val previous = review.previousError()
        val next = review.nextError()
        OutlinedButton(
            onClick = { previous?.let(onSeek) },
            enabled = previous != null,
            modifier = Modifier.weight(1f).testTag("review_previous_error"),
        ) { FittedLabel("Previous mistake") }
        OutlinedButton(
            onClick = { next?.let(onSeek) },
            enabled = next != null,
            modifier = Modifier.weight(1f).testTag("review_next_error"),
        ) { FittedLabel("Next mistake") }
    }
    OutlinedButton(
        onClick = {
            onPause()
            viewModel.exploreFromReview()
        },
        enabled = !review.position.isGameOver,
        modifier = Modifier.fillMaxWidth().testTag("review_explore"),
    ) { FittedLabel("Explore from here") }
}

@Composable
private fun RowScope.NavButton(
    symbol: String,
    description: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = TRANSPORT_PADDING,
        modifier = Modifier.weight(1f).semantics { contentDescription = description }.testTag(tag),
    ) { Text(symbol) }
}
