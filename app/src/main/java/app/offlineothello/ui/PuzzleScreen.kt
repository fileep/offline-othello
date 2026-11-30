package app.offlineothello.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.Settings
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.palette
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * The daily puzzle first, with practice a tap away. Above the board, the choice between the two,
 * then the day and the daily streak or the kind and difficulty of practice puzzle, then the stats
 * and each side's discs. All of that keeps its height whatever the puzzle shows, and so does the
 * board, so nothing that comes or goes around it ever moves it.
 */
@Composable
fun PuzzleScreen(puzzles: PuzzleSession, settings: Settings, viewModel: AppViewModel) {
    val pastDays = puzzles.pastDays
    BackHandler(onBack = if (pastDays != null) viewModel::closePastDailies else viewModel::exitPuzzles)
    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (pastDays != null) {
            PastDays(pastDays, puzzles.day, viewModel)
        } else {
            BoardBetween(
                top = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GAP)) {
                        PuzzleTopBar(puzzles.level, viewModel)
                        OneOfTwo(
                            showFirst = puzzles.level == PuzzleLevel.DAILY,
                            first = { DailyHeader(puzzles.day, viewModel) },
                            second = { PracticeHeader(puzzles.level, viewModel) },
                        )
                        PuzzleStatsLine(viewModel)
                        PuzzleScores(puzzles, settings.boardTheme.palette())
                    }
                },
                board = { PuzzleBoard(puzzles, settings, viewModel) },
                bottom = { PuzzleStatus(puzzles, viewModel) },
            )
        }
    }
}

/** The daily puzzle, or puzzles to practise on by kind and difficulty. */
private enum class PuzzleMode(val label: String) {
    DAILY("Daily"),
    PRACTICE("Practice"),
}

/** Back, and the choice between the daily puzzle and practice, which stands in for the screen's title. */
@Composable
private fun PuzzleTopBar(level: PuzzleLevel, viewModel: AppViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = viewModel::exitPuzzles, modifier = Modifier.testTag("back_button")) { Text("Back") }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            ChoiceRow(
                options = PuzzleMode.entries,
                selected = if (level == PuzzleLevel.DAILY) PuzzleMode.DAILY else PuzzleMode.PRACTICE,
                label = { it.label },
                tag = { "puzzle_mode_${it.name.lowercase()}" },
                onSelect = { mode ->
                    // Daily again, from a past day, goes back to today's.
                    when (mode) {
                        PuzzleMode.DAILY -> viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
                        PuzzleMode.PRACTICE -> viewModel.openPractice()
                    }
                },
            )
        }
    }
}

/**
 * Shows [first] or [second], keeping room for the taller of the two, so switching between them never
 * moves what comes after. The one not shown is measured for its height but never placed, so it is
 * neither drawn nor tapped, and its semantics are cleared so accessibility services skip it too.
 */
@Composable
private fun OneOfTwo(showFirst: Boolean, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    val hidden = Modifier.clearAndSetSemantics {}
    Layout(
        contents = listOf(
            { Box(if (showFirst) Modifier else hidden) { first() } },
            { Box(if (showFirst) hidden else Modifier) { second() } },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) { (one, two), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val firstParts = one.map { it.measure(loose) }
        val secondParts = two.map { it.measure(loose) }
        val height = maxOf(firstParts.sumOf { it.height }, secondParts.sumOf { it.height })
        layout(constraints.maxWidth, height) {
            (if (showFirst) firstParts else secondParts).forEach { it.place(0, 0) }
        }
    }
}

/**
 * The day on show with the daily streak and Past days, which lists every day back to the first,
 * then the last week's puzzles, each a tap away and filled in once solved.
 */
@Composable
private fun DailyHeader(day: Long?, viewModel: AppViewModel) {
    val stats by viewModel.puzzleStats.collectAsStateWithLifecycle()
    val week by viewModel.dailyWeek.collectAsStateWithLifecycle()
    // The week starts with today, so the streak is counted to then.
    val streak = week.firstOrNull()?.let { stats.dailyStreakOn(it.day) } ?: stats.dailyStreak
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GAP)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // Hidden behind practice there is no day, but today's keeps the same room.
                Text(
                    text = (day ?: week.firstOrNull()?.day)?.let(::dayName).orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.titleMedium.fontSize),
                    modifier = Modifier.testTag("puzzle_day"),
                )
                Text(
                    text = "Daily streak $streak",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (streak > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
                    modifier = Modifier.testTag("puzzle_daily_streak"),
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = viewModel::openPastDailies,
                modifier = Modifier.testTag("puzzle_past_days"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) { FittedLabel("Past days") }
        }
        WeekStrip(week, day, viewModel::playDaily)
    }
}

/** The last [DAILY_WEEK] days' puzzles, oldest first so today's is on the right. */
@Composable
private fun WeekStrip(week: List<DailyDay>, showing: Long?, onDay: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // Only in the first week of daily puzzles are there fewer days than slots.
        repeat(DAILY_WEEK - week.size) { Spacer(Modifier.weight(1f)) }
        for (index in week.indices.reversed()) {
            val entry = week[index]
            DayButton(entry, entry.day == showing, onDay, Modifier.weight(1f).testTag("daily_week_$index"))
        }
    }
}

/** A day of the month: filled once solved, shaded once tried, and outlined boldly while on show. */
@Composable
private fun DayButton(entry: DailyDay, showing: Boolean, onDay: (Long) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val won = entry.attempt?.won == true
    val tried = !won && entry.attempt != null && entry.attempt != PuzzleAttempt.UNTRIED
    val shape = RoundedCornerShape(10.dp)
    val description = "${dayName(entry.day)}, ${outcome(entry.attempt).lowercase()}"
    Box(
        modifier
            .height(DAY_BUTTON_HEIGHT)
            .clip(shape)
            .background(if (won) colors.primary else if (tried) colors.surfaceVariant else Color.Transparent)
            .border(if (showing) 2.dp else 1.dp, if (showing) colors.onSurface else colors.outline, shape)
            .clickable(onClickLabel = "Play", role = Role.Button) { onDay(entry.day) }
            .semantics {
                contentDescription = description
                selected = showing
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "${LocalDate.ofEpochDay(entry.day).dayOfMonth}",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (showing) FontWeight.Bold else FontWeight.Normal,
            color = if (won) colors.onPrimary else if (tried) colors.onSurfaceVariant else colors.onSurface,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
        )
    }
}

private val DAY_BUTTON_HEIGHT = 40.dp

/** How a day's puzzle went, as the list of past days and the week above the board name it. */
private fun outcome(attempt: PuzzleAttempt?): String = when (attempt) {
    PuzzleAttempt.SOLVED, PuzzleAttempt.RECOVERED -> "Solved"
    PuzzleAttempt.MISSED -> "Tried"
    PuzzleAttempt.SHOWN -> "Answer seen"
    PuzzleAttempt.UNTRIED, null -> "Not tried"
}

/**
 * The kind of puzzle and its difficulty, as two segmented rows, with a button for a new puzzle
 * beside the difficulty. When the labels would not fit their segments, at large font sizes, each
 * row becomes a menu button instead.
 */
@Composable
private fun PracticeHeader(level: PuzzleLevel, viewModel: AppViewModel) {
    // While the daily puzzle is on show this is hidden, only keeping its room, so any level will do.
    val shown = if (level == PuzzleLevel.DAILY) PuzzleLevel.of(PuzzleKind.ENDGAME) else level
    val levels = practiceLevels(shown.kind)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        // A segment's label can shrink to 10 sp, and is clipped if even that is too wide.
        val smallest = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp)
        val density = LocalDensity.current
        val fits = { labels: List<String>, width: Dp ->
            val room = with(density) { (width / labels.size - SEGMENT_PADDING).toPx() }
            labels.all { measurer.measure(it, smallest, maxLines = 1).size.width <= room }
        }
        val roomy = fits(PuzzleKind.entries.map { it.label }, maxWidth) &&
            fits(levels.map { it.label }, maxWidth - RELOAD_ROOM)
        val kindTag = { kind: PuzzleKind -> "puzzle_kind_${kind.name.lowercase()}" }
        val levelTag = { option: PuzzleLevel -> "puzzle_level_${option.name.lowercase()}" }
        if (roomy) {
            Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
                ChoiceRow(PuzzleKind.entries, shown.kind, { it.label }, kindTag, viewModel::setPuzzleKind)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        ChoiceRow(levels, shown, { it.label }, levelTag, viewModel::setPuzzleLevel)
                    }
                    Spacer(Modifier.width(8.dp))
                    ReloadButton(onClick = viewModel::nextPuzzle)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
                MenuChoice(PuzzleKind.entries, shown.kind, { it.label }, kindTag, "puzzle_kind_menu", viewModel::setPuzzleKind, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MenuChoice(levels, shown, { it.label }, levelTag, "puzzle_level_menu", viewModel::setPuzzleLevel, Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    ReloadButton(onClick = viewModel::nextPuzzle)
                }
            }
        }
    }
}

/** A segment's padding and border either side of its label. */
private val SEGMENT_PADDING = 26.dp

/** The new-puzzle button beside the difficulty, and the gap before it. */
private val RELOAD_ROOM = 56.dp

/** A button naming the current choice, which opens a menu of all of them. */
@Composable
private fun <T> MenuChoice(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    tag: (T) -> String,
    menuTag: String,
    onSelect: (T) -> Unit,
    modifier: Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().testTag(menuTag),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) { SteadyLabel { FittedLabel("${label(selected)} ▾") } }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label(option),
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (option == selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                    modifier = Modifier.testTag(tag(option)),
                )
            }
        }
    }
}

/** A circular arrow that swaps the puzzle on show for a new one, drawn here as the app carries no icon set. */
@Composable
private fun ReloadButton(onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    IconButton(
        onClick = onClick,
        modifier = Modifier.testTag("puzzle_reload").semantics { contentDescription = "New puzzle" },
    ) {
        Canvas(Modifier.size(24.dp)) {
            val stroke = 2.5.dp.toPx()
            val radius = size.minDimension / 2 - 4.dp.toPx()
            drawArc(
                color = color,
                startAngle = RELOAD_START,
                sweepAngle = RELOAD_SWEEP,
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(2 * radius, 2 * radius),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            // An arrowhead at the end of the arc, pointing on round it.
            val end = Math.toRadians((RELOAD_START + RELOAD_SWEEP).toDouble())
            val tip = Offset(center.x + radius * cos(end).toFloat(), center.y + radius * sin(end).toFloat())
            val along = Offset(-sin(end).toFloat(), cos(end).toFloat())
            val across = Offset(-along.y, along.x)
            val head = 4.dp.toPx()
            drawPath(
                Path().apply {
                    moveTo(tip.x + along.x * head, tip.y + along.y * head)
                    lineTo(tip.x + across.x * head, tip.y + across.y * head)
                    lineTo(tip.x - across.x * head, tip.y - across.y * head)
                    close()
                },
                color,
            )
        }
    }
}

private const val RELOAD_START = -40f
private const val RELOAD_SWEEP = 290f

/** The rating and the counts every puzzle adds to, kept to one line so it never changes height. */
@Composable
private fun PuzzleStatsLine(viewModel: AppViewModel) {
    val stats by viewModel.puzzleStats.collectAsStateWithLifecycle()
    Text(
        text = "Rating ${stats.rating} · Solved ${stats.solved} · First-try streak ${stats.streak}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelMedium.fontSize),
        modifier = Modifier.testTag("puzzle_stats"),
    )
}

/**
 * Each side's discs, as on the game screen, with the solver's side outlined and named. The other
 * side goes unnamed, as no name for it fits beside the count on a small phone.
 */
@Composable
private fun PuzzleScores(puzzles: PuzzleSession, palette: BoardPalette) {
    val position = puzzles.puzzle?.position
    val solver = position?.sideToMove
    // Without a puzzle the chips keep their room, so the board does not jump when one arrives.
    val hidden = if (position == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier
    Row(Modifier.fillMaxWidth().then(hidden), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (side in listOf(Disc.BLACK, Disc.WHITE)) {
            ScoreChip(
                side = side,
                count = when {
                    position == null -> 0
                    side == Disc.BLACK -> position.blackCount
                    else -> position.whiteCount
                },
                who = if (side == solver) "You" else "",
                active = side == solver,
                thinkingAhead = false,
                palette = palette,
                tag = "puzzle_score_${side.name.lowercase()}",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * The controls, the board and the status, scrolling together. The board's size depends only on the
 * screen and on the controls above it, which keep one height whatever the puzzle shows, and never on
 * the status: [STATUS_ROOM] is kept for that under the board, and a longer status scrolls rather than
 * squeezing the board. Nor does the board shrink below [MIN_BOARD]; on a small phone or at large font
 * sizes the page scrolls instead.
 */
@Composable
private fun BoardBetween(top: @Composable () -> Unit, board: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = with(LocalDensity.current) { maxHeight.roundToPx() }
        Layout(
            contents = listOf(top, board, bottom),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) { (above, middle, below), constraints ->
            val width = constraints.maxWidth
            val loose = Constraints(maxWidth = width)
            val topParts = above.map { it.measure(loose) }
            val bottomParts = below.map { it.measure(loose) }
            val gap = GAP.roundToPx()
            val topHeight = topParts.sumOf { it.height }
            val bottomHeight = bottomParts.sumOf { it.height }
            val side = (viewport - topHeight - STATUS_ROOM.roundToPx() - 2 * gap)
                .coerceAtMost(width)
                .coerceAtLeast(minOf(MIN_BOARD.roundToPx(), width))
            val boardParts = middle.map { it.measure(Constraints.fixed(width, side)) }
            layout(width, topHeight + side + bottomHeight + 2 * gap) {
                var y = 0
                topParts.forEach { it.place(0, y); y += it.height }
                y += gap
                boardParts.forEach { it.place(0, y) }
                y += side + gap
                bottomParts.forEach { it.place(0, y); y += it.height }
            }
        }
    }
}

private val GAP = 8.dp
private val MIN_BOARD = 240.dp

/** Room under the board for two lines of prompt, the rating change and a row of buttons, at the default text size. */
private val STATUS_ROOM = 132.dp

@Composable
private fun PuzzleBoard(puzzles: PuzzleSession, settings: Settings, viewModel: AppViewModel) {
    val puzzle = puzzles.puzzle
    val position = puzzle?.position ?: EMPTY_BOARD
    // Open for another try after any move but the winning one, the answer on show or not.
    val canAnswer = puzzle != null && !puzzles.solved
    val legal = if (canAnswer) position.legalMoves() else 0L
    val palette = settings.boardTheme.palette()
    val winning = if (puzzle != null && puzzles.finished) puzzle.winning.fold(0L) { bits, move -> bits or Squares.bit(move.square) } else 0L
    Box(Modifier.fillMaxSize()) {
        BoardFrame(showCoordinates = settings.showCoordinates) {
            BoardCanvas(
                position = position,
                palette = palette,
                // A score on a square already says it can be played, and a dot behind it would only hide the score.
                legalMoves = if (settings.showLegalMoves && !puzzles.finished) legal else 0L,
                played = puzzles.guess?.takeIf { !puzzles.solved },
                hint = if (puzzles.solved) puzzles.guess else puzzle?.best?.square?.takeIf { puzzles.revealed },
                highlights = winning,
            )
            if (puzzle != null && puzzles.finished) PuzzleScoreLabels(puzzle, palette)
            CellGrid(
                tagPrefix = "puzzle",
                clickLabel = "Answer here",
                isEnabled = { legal and Squares.bit(it) != 0L },
                describe = { describeSquare(position, it, legal and Squares.bit(it) != 0L) },
                onCell = viewModel::onPuzzleTapped,
            )
        }
    }
}

private val EMPTY_BOARD = Position(0L, 0L, Disc.BLACK)
private const val BOARD_CELLS = 8

/** Every move's score on its square: winning moves in the hint color, the rest in the warning color. */
@Composable
private fun PuzzleScoreLabels(puzzle: Puzzle, palette: BoardPalette) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cell = maxWidth / BOARD_CELLS
        // Sized from the cell so a larger system font cannot push it out of the square.
        val fontSize = with(LocalDensity.current) { (cell * 0.34f).toSp() }
        for (move in puzzle.moves) {
            Box(
                Modifier
                    .offset(cell * Squares.file(move.square), cell * Squares.rank(move.square))
                    .size(cell)
                    .testTag("score_${Squares.name(move.square)}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = signedScore(move.score),
                    color = if (move.score > 0) palette.hint else palette.badScoreText,
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** What to do or how it went, then the buttons, then once the puzzle is over the lesson of its theme. */
@Composable
private fun PuzzleStatus(puzzles: PuzzleSession, viewModel: AppViewModel) {
    val puzzle = puzzles.puzzle
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(GAP),
    ) {
        when {
            puzzles.loading -> Building(puzzles)
            puzzle == null -> {
                Text(
                    text = "Couldn't find a puzzle this time.",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("puzzle_failed"),
                )
                Button(onClick = viewModel::nextPuzzle, modifier = Modifier.testTag("puzzle_next")) { FittedLabel("Try again") }
            }
            else -> Answered(puzzles, puzzle, viewModel)
        }
    }
}

@Composable
private fun Building(puzzles: PuzzleSession) {
    Row(Modifier.testTag("puzzle_loading"), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text("Building a puzzle…")
    }
    val progress = puzzles.progress
    if (progress != null && progress.positions > 0) {
        Text(
            text = "Position ${progress.positions} · ${progress.step.label}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("puzzle_progress"),
        )
    }
}

@Composable
private fun Answered(puzzles: PuzzleSession, puzzle: Puzzle, viewModel: AppViewModel) {
    Text(
        text = prompt(puzzles, puzzle),
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag("puzzle_prompt"),
    )
    ratingNote(puzzles)?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("puzzle_rating_change"),
        )
    }
    PuzzleButtons(puzzles, viewModel)
    // The daily puzzle keeps to the board and the result, without the lesson underneath.
    if (puzzles.finished && puzzles.level != PuzzleLevel.DAILY) {
        puzzle.theme?.let { theme ->
            Text(
                text = "${theme.label}: ${puzzle.note ?: theme.lesson}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("puzzle_theme"),
            )
        }
    }
}

/**
 * One row: once a move has been tried or the answer shown, Try again and Play it out, then Show
 * answer until the puzzle is over, or Next puzzle after. A finished daily puzzle has no next one.
 */
@Composable
private fun PuzzleButtons(puzzles: PuzzleSession, viewModel: AppViewModel) {
    val next = puzzles.finished && puzzles.level != PuzzleLevel.DAILY
    if (!puzzles.canPlayOut && !puzzles.canReveal && !next) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (puzzles.canPlayOut) {
            OutlinedButton(
                onClick = viewModel::retryPuzzle,
                modifier = Modifier.weight(1f).testTag("puzzle_retry"),
                contentPadding = BUTTON_PADDING,
            ) { FittedLabel("Try again") }
            OutlinedButton(
                onClick = viewModel::playOutPuzzle,
                modifier = Modifier.weight(1f).testTag("puzzle_play_out"),
                contentPadding = BUTTON_PADDING,
            ) { FittedLabel("Play it out") }
        }
        if (puzzles.canReveal) {
            // Only after a first guess, so the answer is never one tap away.
            OutlinedButton(
                onClick = viewModel::revealPuzzle,
                modifier = Modifier.weight(1f).testTag("puzzle_reveal"),
                contentPadding = BUTTON_PADDING,
            ) { FittedLabel("Show answer") }
        } else if (next) {
            Button(
                onClick = viewModel::nextPuzzle,
                modifier = Modifier.weight(1f).testTag("puzzle_next"),
                contentPadding = BUTTON_PADDING,
            ) { FittedLabel("Next puzzle") }
        }
    }
}

/** Three buttons share a row on the smallest phone, so they keep their labels close. */
private val BUTTON_PADDING = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

private fun moveName(square: Int): String = Squares.name(square).uppercase()

/** "A1", "A1 and B2", or "A1, B2 and C3", as an easy puzzle can have up to three winning moves. */
private fun listed(names: List<String>): String =
    if (names.size <= 2) names.joinToString(" and ") else names.dropLast(1).joinToString(", ") + " and " + names.last()

/** What to do, or how the move just tried turned out. Margins are extra detail; winning is what counts. */
internal fun prompt(puzzles: PuzzleSession, puzzle: Puzzle): String {
    val side = puzzle.position.sideToMove.label
    val guess = puzzles.guess
    val winning = puzzle.winning
    val others = winning.filter { it.square != guess }.map { moveName(it.square) }
    return when {
        puzzles.solved -> {
            val move = moveName(guess!!)
            val score = puzzle.moves.first { it.square == guess }.score
            val result = if (puzzle.exact) "$move wins by $score." else "$move keeps a clear lead, about ${signedScore(score)}."
            val verb = when {
                puzzle.exact -> if (others.size == 1) "also wins" else "also win"
                else -> if (others.size == 1) "also does" else "also do"
            }
            val also = if (others.isEmpty()) "" else " ${listed(others)} $verb."
            "Correct! $result$also"
        }
        puzzles.revealed -> {
            val names = listed(winning.map { "${moveName(it.square)} (${signedScore(it.score)})" })
            when {
                puzzle.exact -> "${if (winning.size == 1) "The winning move" else "The winning moves"} for $side: $names."
                winning.size == 1 -> "The move that keeps $side clearly ahead: $names."
                else -> "The moves that keep $side clearly ahead: $names."
            }
        }
        guess != null -> {
            val move = moveName(guess)
            val score = puzzle.moves.firstOrNull { it.square == guess }?.score ?: 0
            val why = when {
                !puzzle.exact -> "$move gives the lead away, about ${signedScore(score)}."
                score == 0 -> "$move only draws."
                else -> "$move loses by ${-score}."
            }
            "$why Try another move."
        }
        puzzle.exact -> "$side to move. Find a move that wins."
        else -> "$side to move. Find a move that keeps a clear lead."
    }
}

/** The rating change so far, and what can still change it. */
internal fun ratingNote(puzzles: PuzzleSession): String? {
    val change = puzzles.ratingChange ?: return null
    val replaying = puzzles.attempt.settled && puzzles.guess == null && !puzzles.revealed
    if (replaying) return "Replays of this puzzle are not rated."
    val note = when (puzzles.attempt) {
        PuzzleAttempt.UNTRIED -> return null
        PuzzleAttempt.SOLVED -> "solved first try"
        PuzzleAttempt.MISSED -> "solve it to win half back"
        PuzzleAttempt.RECOVERED -> "half won back"
        PuzzleAttempt.SHOWN -> "answer seen"
    }
    return "Rating ${if (change >= 0) "+$change" else "$change"} · $note"
}

/** A day with its year and without its weekday, the way the phone's language writes dates: Nov 12, 2026 in US English. */
internal fun dayName(day: Long, locale: Locale = Locale.getDefault()): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.ofEpochDay(day))

/** Every day's puzzle, newest first, each marked with how it went. Back closes the list. */
@Composable
private fun PastDays(days: List<DailyDay>, showing: Long?, viewModel: AppViewModel) {
    val stats by viewModel.puzzleStats.collectAsStateWithLifecycle()
    val solved = days.count { it.attempt?.won == true }
    val streak = days.firstOrNull()?.let { stats.dailyStreakOn(it.day) } ?: stats.dailyStreak
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(GAP)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // As the system back does: the list closes, staying in Puzzles.
            TextButton(onClick = viewModel::closePastDailies, modifier = Modifier.testTag("back_button")) { Text("Back") }
            Spacer(Modifier.width(8.dp))
            ScreenTitle("Daily puzzles", Modifier.weight(1f))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Text(
                text = "Solved $solved of ${days.size} ${if (days.size == 1) "day" else "days"} · Daily streak $streak",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("past_days_summary"),
            )
            Text(
                text = "Past days count toward your rating once, but not your daily streak",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("past_days_list")) {
            itemsIndexed(days, key = { _, entry -> entry.day }) { index, entry ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(onClickLabel = "Play") { viewModel.playDaily(entry.day) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("daily_day_$index"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = dayName(entry.day),
                            fontWeight = if (entry.day == showing) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.bodyLarge.fontSize),
                        )
                        if (index == 0) {
                            Text(
                                text = "Today",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = outcome(entry.attempt),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (entry.attempt?.won == true) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                HorizontalDivider()
            }
        }
    }
}
