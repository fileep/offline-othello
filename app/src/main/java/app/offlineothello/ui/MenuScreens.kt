package app.offlineothello.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import app.offlineothello.BuildConfig
import app.offlineothello.game.GameExport
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.Appearance
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.LifetimeStats
import app.offlineothello.data.PlayAs
import app.offlineothello.data.PuzzleStats
import app.offlineothello.data.Settings
import app.offlineothello.data.StatLine
import app.offlineothello.data.canPick
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.GameMode
import app.offlineothello.game.Outcome
import app.offlineothello.game.SavedGame
import app.offlineothello.ui.theme.palette
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun MenuHost(screen: MenuScreen, settings: Settings, viewModel: AppViewModel) {
    val backToMain = { viewModel.openScreen(MenuScreen.MAIN) }
    when (screen) {
        MenuScreen.MAIN -> MainMenu(settings, viewModel)
        MenuScreen.EDITOR -> EditorScreen(settings, viewModel, backToMain)
        MenuScreen.SETTINGS -> SettingsScreen(settings, viewModel, backToMain)
        MenuScreen.STATISTICS -> StatisticsScreen(viewModel, backToMain)
        MenuScreen.PAST_GAMES -> PastGamesScreen(viewModel, backToMain)
        MenuScreen.ABOUT -> AboutScreen { viewModel.openScreen(MenuScreen.SETTINGS) }
    }
}

@Composable
private fun MainMenu(settings: Settings, viewModel: AppViewModel) {
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    var confirmReplace by remember { mutableStateOf<(() -> Unit)?>(null) }
    val guarded: (() -> Unit) -> Unit = { action ->
        if (saved != null) {
            confirmReplace = action
        } else {
            action()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlippingTitle(onSecret = viewModel::unlockFruit)
            LocalHoliday.current?.let { holiday ->
                Text(
                    text = holiday.greeting,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("holiday_greeting"),
                )
            }
            ThemeUnlockedNotice(viewModel)

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val difficulty = Difficulties.forStop(settings.difficultyStop)
                    // Two people on one phone leave the engine out, so its choices fade while the switch is on.
                    val vsEngine = !settings.twoPlayer
                    val faded = if (vsEngine) 1f else DISABLED_ALPHA
                    // With very large text the switch drops under the heading rather than splitting the word.
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Difficulty", style = MaterialTheme.typography.labelLarge)
                        TwoPlayerSwitch(settings.twoPlayer) { on -> viewModel.updateSettings { it.copy(twoPlayer = on) } }
                    }
                    Text(
                        text = difficulty.label,
                        style = MaterialTheme.typography.titleLarge,
                        color = LocalContentColor.current.copy(alpha = faded),
                        modifier = Modifier.testTag("difficulty_name"),
                    )
                    DifficultyPicker(
                        stop = settings.difficultyStop,
                        onStopChange = { stop -> viewModel.updateSettings { it.copy(difficultyStop = stop) } },
                        tag = "difficulty_slider",
                        enabled = vsEngine,
                    )
                    Text("Play as", style = MaterialTheme.typography.labelLarge, color = LocalContentColor.current.copy(alpha = faded))
                    ChoiceRow(
                        options = PlayAs.entries,
                        selected = settings.playAs,
                        label = { it.label },
                        tag = { "play_as_${it.name.lowercase()}" },
                        onSelect = { choice -> viewModel.updateSettings { it.copy(playAs = choice) } },
                        enabled = vsEngine,
                    )
                    SwitchRow(
                        label = "Hardcore mode",
                        description = HARDCORE_SHORT_DESCRIPTION,
                        checked = settings.hardcore,
                        tag = "hardcore_mode",
                        enabled = vsEngine,
                    ) { on -> viewModel.updateSettings { it.copy(hardcore = on) } }
                }
            }

            Button(
                onClick = { guarded(if (settings.twoPlayer) viewModel::startTwoPlayerGame else viewModel::startNewGame) },
                modifier = Modifier.fillMaxWidth().testTag("new_game"),
            ) { Text("New game") }
            saved?.let { game ->
                Button(
                    onClick = viewModel::continueSavedGame,
                    modifier = Modifier.fillMaxWidth().testTag("continue_game"),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Continue game")
                        // Centred, so with large text the lines it wraps onto stay inside the rounded button.
                        Text(savedSummary(game), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
            }
            MenuLink("Puzzles", "open_puzzles", viewModel::openPuzzles)
            MenuPair {
                MenuLink("Game Analysis", "open_editor") { viewModel.openScreen(MenuScreen.EDITOR) }
                MenuLink("Past games", "open_past_games") { viewModel.openScreen(MenuScreen.PAST_GAMES) }
            }
            MenuPair {
                MenuLink("Statistics", "open_statistics") { viewModel.openScreen(MenuScreen.STATISTICS) }
                MenuLink("Settings", "open_settings") { viewModel.openScreen(MenuScreen.SETTINGS) }
            }
        }

        confirmReplace?.let { action ->
            BackHandler { confirmReplace = null }
            ConfirmOverlay(
                title = "Replace saved game?",
                body = "Starting a new game discards the game you have in progress.",
                confirm = "Start new game",
                onConfirm = {
                    confirmReplace = null
                    action()
                },
                onDismiss = { confirmReplace = null },
            )
        }
    }
}

/**
 * The main menu's title. Seven quick taps flip its letters over like discs and unlock the Fruit
 * board theme. The taps are not announced as a button, so the secret stays one.
 */
@Composable
private fun FlippingTitle(onSecret: () -> Unit) {
    var taps by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var flips by remember { mutableIntStateOf(0) }
    val turn = remember { Animatable(1f) }
    LaunchedEffect(flips) {
        if (flips == 0) return@LaunchedEffect
        turn.snapTo(0f)
        turn.animateTo(1f, tween(TITLE_FLIP_MS, easing = LinearEasing))
    }
    val style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold)
    val modifier = Modifier
        .testTag("main_title")
        .pointerInput(Unit) {
            detectTapGestures {
                val now = SystemClock.uptimeMillis()
                taps = if (now - lastTapMs <= SECRET_TAP_GAP_MS) taps + 1 else 1
                lastTapMs = now
                if (taps >= SECRET_TAPS) {
                    taps = 0
                    flips++
                    onSecret()
                }
            }
        }
    if (turn.value >= 1f) {
        Text(TITLE, style = style, modifier = modifier)
        return
    }
    val density = LocalDensity.current.density
    val stagger = 1f / TITLE.length
    // Each letter turns a full circle, starting a little after the one before it.
    val letterTurn = { index: Int -> (turn.value * (1f + stagger * (TITLE.length - 1)) - stagger * index).coerceIn(0f, 1f) }
    FlowRow(modifier.semantics { contentDescription = TITLE }) {
        var index = 0
        for (word in TITLE.split(' ')) {
            // A word stays together on one line, as the plain title does.
            Row {
                for (letter in word) {
                    val progress = letterTurn(index++)
                    Text(
                        text = letter.toString(),
                        style = style,
                        modifier = Modifier.graphicsLayer {
                            rotationY = FULL_TURN_DEGREES * progress
                            cameraDistance = TITLE_CAMERA_DISTANCE * density
                        },
                    )
                }
                if (index < TITLE.length) {
                    Text(" ", style = style)
                    index++
                }
            }
        }
    }
}

/** What the result screen says when a game unlocked [themes]. */
internal fun themesUnlockedText(themes: List<BoardTheme>): String =
    if (themes.size == 1) {
        "You unlocked the ${themes.single().label} board theme! It is waiting in Settings → Appearance."
    } else {
        "You unlocked the ${themes.joinToString(" and ") { it.label }} board themes! They are waiting in Settings → Appearance."
    }

/** Tells the player a theme is theirs, wherever it was unlocked. Use it picks the last one unlocked. */
@Composable
private fun ThemeUnlockedNotice(viewModel: AppViewModel) {
    val themes by viewModel.unlockedThemes.collectAsStateWithLifecycle()
    if (themes.isEmpty()) return
    val names = themes.joinToString(" and ") { it.label }
    Card(Modifier.fillMaxWidth().testTag("theme_unlocked")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = if (themes.size == 1) "$names theme unlocked!" else "$names themes unlocked!",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = viewModel::dismissThemeNotice, modifier = Modifier.testTag("theme_later")) { Text("Later") }
                Button(
                    onClick = {
                        viewModel.updateSettings { it.copy(boardTheme = themes.last()) }
                        viewModel.dismissThemeNotice()
                    },
                    modifier = Modifier.testTag("theme_use"),
                ) { Text("Use it") }
            }
        }
    }
}

private const val TITLE = "Offline Othello"
private const val SECRET_TAPS = 7
private const val SECRET_TAP_GAP_MS = 700L
private const val TITLE_FLIP_MS = 1_400
private const val FULL_TURN_DEGREES = 360f
private const val TITLE_CAMERA_DISTANCE = 16f

private fun savedSummary(saved: SavedGame): String {
    val moves = saved.game.history.count { !it.isPass }
    if (saved.mode == GameMode.TWO_PLAYER) return "Two players · $moves moves played"
    if (saved.mode == GameMode.ANALYSIS) return "Analysis · $moves moves played"
    val difficulty = Difficulties.forStop(saved.difficultyStop).label
    return "$difficulty · You are ${saved.human.label} · $moves moves played"
}

/** The start screen's switch beside the Difficulty heading. On, New game is for two people taking turns. */
@Composable
private fun TwoPlayerSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .testTag("two_players"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Two players", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A slider alone makes landing on one level fiddly on a phone, so the buttons move one level at a time. */
@Composable
fun DifficultyPicker(
    stop: Int,
    onStopChange: (Int) -> Unit,
    tag: String,
    onFinished: () -> Unit = {},
    enabled: Boolean = true,
) {
    val nudge = { delta: Int ->
        onStopChange(stop + delta)
        onFinished()
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        StepButton("−", "Easier", enabled && stop > Difficulties.MIN_STOP, "${tag}_down") { nudge(-1) }
        Slider(
            value = stop.toFloat(),
            onValueChange = { value ->
                val next = value.roundToInt()
                if (next != stop) onStopChange(next)
            },
            onValueChangeFinished = onFinished,
            valueRange = Difficulties.MIN_STOP.toFloat()..Difficulties.MAX_STOP.toFloat(),
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = "Difficulty"
                    stateDescription = Difficulties.forStop(stop).label
                }
                .testTag(tag),
        )
        StepButton("+", "Harder", enabled && stop < Difficulties.MAX_STOP, "${tag}_up") { nudge(1) }
    }
}

@Composable
private fun StepButton(symbol: String, description: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = description }
            .testTag(tag),
    ) { Text(symbol) }
}

private val LocalMenuLinkModifier = compositionLocalOf<Modifier> { Modifier.fillMaxWidth() }

/** Lays two [MenuLink]s side by side, half the width each. */
@Composable
private fun MenuPair(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CompositionLocalProvider(LocalMenuLinkModifier provides Modifier.weight(1f), content = content)
    }
}

@Composable
private fun MenuLink(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = LocalMenuLinkModifier.current.testTag(tag),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
    ) { FittedLabel(label) }
}

/**
 * A segmented control for picking one option. Filled buttons are kept for actions, so a chosen
 * option never looks like something to press.
 */
@Composable
fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
) {
    val accent = MaterialTheme.colorScheme.primary
    val colors = SegmentedButtonDefaults.colors(
        activeContainerColor = accent.copy(alpha = 0.22f),
        activeContentColor = accent,
        activeBorderColor = accent,
        inactiveContainerColor = Color.Transparent,
        inactiveContentColor = MaterialTheme.colorScheme.onSurface,
        inactiveBorderColor = MaterialTheme.colorScheme.outline,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                colors = colors,
                enabled = enabled,
                icon = {},
                modifier = Modifier.testTag(tag(option)),
            ) { SteadyLabel { FittedLabel(label(option), minFontSize = SEGMENT_MIN_FONT) } }
        }
    }
}

/**
 * Keeps a shrinking label to its text style's full line height. A label shrunk to fit is shorter,
 * and how far it shrinks depends on the option chosen, so without this another choice at a large
 * font size could change the height of the row or button holding it and move everything below.
 */
@Composable
internal fun SteadyLabel(label: @Composable () -> Unit) {
    val lineHeight = LocalTextStyle.current.lineHeight
    val steady = if (lineHeight.isSp) Modifier.height(with(LocalDensity.current) { lineHeight.toDp() }) else Modifier
    Box(steady, contentAlignment = Alignment.Center) { label() }
}

/** A labelled slider over a fixed list of stops, showing the chosen stop's name beside the label. */
@Composable
fun <T> StepSlider(
    label: String,
    description: String,
    options: List<T>,
    selected: T,
    valueLabel: (T) -> String,
    tag: String,
    onSelect: (T) -> Unit,
) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                text = valueLabel(selected),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("${tag}_value"),
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = index.toFloat(),
            onValueChange = { value ->
                val next = value.roundToInt().coerceIn(0, options.lastIndex)
                if (next != index) onSelect(options[next])
            },
            valueRange = 0f..options.lastIndex.toFloat(),
            steps = (options.size - 2).coerceAtLeast(0),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = label
                    stateDescription = valueLabel(selected)
                }
                .testTag(tag),
        )
    }
}

/** Board themes as a grid of small boards, so a theme is picked by how it looks rather than by its name. */
@Composable
private fun ThemePicker(themes: List<BoardTheme>, selected: BoardTheme, onSelect: (BoardTheme) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in themes.chunked(THEME_COLUMNS)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (theme in row) {
                    ThemeSwatch(theme, theme == selected, Modifier.weight(1f)) { onSelect(theme) }
                }
                repeat(THEME_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ThemeSwatch(theme: BoardTheme, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val palette = theme.palette()
    val shape = RoundedCornerShape(12.dp)
    val edge = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, edge, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(6.dp)
            .testTag("theme_${theme.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The middle of a board at the start: two rows of cells, with the four discs each centred in
        // a cell around the central crossing, as the real board has them.
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(SWATCH_ASPECT)
                .clip(RoundedCornerShape(8.dp))
                .drawBehind {
                    drawRect(palette.board)
                    val cell = size.height / 2f
                    // A line every cell, one of them through the middle.
                    var x = size.width / 2f % cell
                    while (x < size.width) {
                        if (x > 0f) drawLine(palette.line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        x += cell
                    }
                    drawLine(palette.line, Offset(0f, cell), Offset(size.width, cell), 1.dp.toPx())
                },
        ) {
            val cell = maxHeight / 2
            for ((index, side) in SWATCH_DISCS.withIndex()) {
                DiscIcon(
                    side,
                    palette,
                    Modifier
                        .align(Alignment.Center)
                        .offset(x = cell * (index % 2 - 0.5f), y = cell * (index / 2 - 0.5f))
                        .size(cell * SWATCH_DISC_FILL),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = theme.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = MaterialTheme.typography.labelMedium.fontSize),
        )
    }
}

private const val THEME_COLUMNS = 3
private const val SWATCH_ASPECT = 1.6f

/** The share of a cell a disc fills, as on the board. */
private const val SWATCH_DISC_FILL = 0.82f

/** d4, e4, d5 and e5 at the start, row by row. */
private val SWATCH_DISCS = listOf(Disc.WHITE, Disc.BLACK, Disc.BLACK, Disc.WHITE)

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** A screen title that stays on one line, shrinking beside its buttons at large font sizes. */
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
        modifier = modifier,
    )
}

/** Button text that shrinks to fit a narrow button instead of wrapping or clipping at large font sizes. */
@Composable
fun FittedLabel(text: String, minFontSize: TextUnit = 10.sp) {
    Text(
        text = text,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = minFontSize, maxFontSize = LocalTextStyle.current.fontSize),
    )
}

/** A segment of a [ChoiceRow] can be a third of a phone wide, so at the largest text sizes its label may shrink further. */
private val SEGMENT_MIN_FONT = 8.sp

@Composable
internal fun ConfirmOverlay(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            Modifier
                .fillMaxWidth()
                .padding(24.dp)
                .clickable(interactionSource = null, indication = null) {}
                .testTag("confirm_card"),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(body, style = MaterialTheme.typography.bodyMedium)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("confirm_no")) { Text("Cancel") }
                    Button(onClick = onConfirm, modifier = Modifier.testTag("confirm_yes")) { Text(confirm) }
                }
            }
        }
    }
}

/** A scrolling screen with a Back button, and optionally a [bottomBar] that stays in view below the scrolling part. */
@Composable
private fun SubScreen(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("back_button")) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            content()
        }
        if (bottomBar != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = bottomBar,
            )
        }
    }
}

@Composable
private fun EditorScreen(settings: Settings, viewModel: AppViewModel, onBack: () -> Unit) {
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val position = editor.position

    val startBar: @Composable ColumnScope.() -> Unit = {
        editorWarning(editor)?.let { warning ->
            Text(
                text = warning,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("editor_warning"),
            )
        }
        editor.error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("editor_error"),
            )
        }
        Button(
            onClick = viewModel::editorStart,
            modifier = Modifier.fillMaxWidth().testTag("editor_start"),
        ) { Text("Start from this position") }
    }

    // Once a photo's board is put here, Back goes to that photo again to check it, rather than leaving.
    val photo = rememberBoardPhotoFlow()
    val back = { if (photo.used) photo.reopen() else onBack() }

    SubScreen("Game Analysis", back, bottomBar = startBar) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            BoardFrame(showCoordinates = true) {
                BoardCanvas(position = position, palette = settings.boardTheme.palette())
                CellGrid(
                    tagPrefix = "editor",
                    clickLabel = "Paint",
                    isEnabled = { true },
                    describe = { describeSquare(position, it, false) },
                    onCell = viewModel::editorPaint,
                )
            }
        }
        Text("Tap squares to place", style = MaterialTheme.typography.labelLarge)
        ChoiceRow(
            options = Brush.entries,
            selected = editor.brush,
            label = { it.label },
            tag = { "brush_${it.name.lowercase()}" },
            onSelect = viewModel::editorSetBrush,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = viewModel::editorReset,
                modifier = Modifier.weight(1f).testTag("editor_reset"),
            ) { FittedLabel("Reset") }
            // Read a real board, or a screen showing one, from a photo instead of placing every disc by hand.
            BoardPhotoButton(viewModel, photo, Modifier.weight(1f), label = "Read from photo")
        }
        Text("Side to move", style = MaterialTheme.typography.labelLarge)
        ChoiceRow(
            options = Disc.entries,
            selected = editor.sideToMove,
            label = { it.label },
            tag = { "side_${it.name.lowercase()}" },
            onSelect = viewModel::editorSetSide,
        )
    }
}

/**
 * Says so when the side chosen to move has no legal move, since the other side then moves first.
 * Null otherwise. A position where neither side can move gets its error from Start instead.
 */
internal fun editorWarning(editor: EditorState): String? {
    val position = editor.position
    if (position.isGameOver || !position.mustPass) return null
    return "${editor.sideToMove.label} has no legal move here, so ${editor.firstMover.label} moves first."
}

@Composable
private fun SettingsScreen(settings: Settings, viewModel: AppViewModel, onBack: () -> Unit) {
    val update = viewModel::updateSettings
    SubScreen("Settings", onBack) {
        // What hardcore turns off in a game is greyed out here while it is on.
        val assists = !settings.hardcore
        SectionTitle("Game")
        SwitchRow(
            label = "Hardcore mode",
            description = HARDCORE_SHORT_DESCRIPTION,
            checked = settings.hardcore,
            tag = "setting_hardcore",
        ) { on -> update { it.copy(hardcore = on) } }
        TimedGameSetting(settings, viewModel)

        SectionTitle("Training")
        SwitchRow(
            label = "Learning mode",
            description = if (assists) LEARNING_MODE_DESCRIPTION else HARDCORE_LOCKED_NOTE,
            checked = settings.learningMode && assists,
            tag = "setting_learning_mode",
            enabled = assists,
        ) { on -> update { it.copy(learningMode = on) } }
        SwitchRow(
            label = "Move scores",
            description = if (assists) MOVE_SCORES_DESCRIPTION else HARDCORE_LOCKED_NOTE,
            checked = settings.showMoveScores && assists,
            tag = "setting_move_scores",
            enabled = assists,
        ) { on -> update { it.copy(showMoveScores = on) } }
        SwitchRow(
            label = "Evaluation bar",
            description = if (assists) EVAL_BAR_DESCRIPTION else HARDCORE_LOCKED_NOTE,
            checked = settings.showEvalBar && assists,
            tag = "setting_eval_bar",
            enabled = assists,
        ) { on -> update { it.copy(showEvalBar = on) } }
        SwitchRow(
            label = "Engine diagnostics",
            description = if (assists) DIAGNOSTICS_DESCRIPTION else HARDCORE_LOCKED_NOTE,
            checked = settings.showDiagnostics && assists,
            tag = "setting_diagnostics",
            enabled = assists,
        ) { on -> update { it.copy(showDiagnostics = on) } }

        SectionTitle("Appearance")
        ChoiceRow(
            options = Appearance.entries,
            selected = settings.appearance,
            label = { it.label },
            tag = { "appearance_${it.name.lowercase()}" },
            onSelect = { appearance -> update { it.copy(appearance = appearance) } },
        )
        Text("Board theme", style = MaterialTheme.typography.titleSmall)
        ThemePicker(
            // Neon and Fruit stay hidden until they are unlocked.
            themes = BoardTheme.entries.filter { settings.canPick(it) },
            selected = settings.boardTheme,
            onSelect = { theme -> update { it.copy(boardTheme = theme) } },
        )
        StepSlider(
            label = "Animation speed",
            description = "How quickly discs flip. Instant skips the animation",
            options = AnimationSpeed.entries,
            selected = settings.animationSpeed,
            valueLabel = { it.label },
            tag = "setting_animation_speed",
            onSelect = { speed -> update { it.copy(animationSpeed = speed) } },
        )
        // Only on a day whose discs are decorated, when the switch has something to show.
        viewModel.holidayToday()?.let { holiday ->
            SwitchRow(
                label = "Holiday discs",
                description = "Decorate the discs for ${holiday.label}",
                checked = settings.holidayDiscs,
                tag = "setting_holiday_discs",
            ) { on -> update { it.copy(holidayDiscs = on) } }
        }

        SectionTitle("Board")
        SwitchRow(
            label = "Show legal moves",
            description = "Marks every square you can play",
            checked = settings.showLegalMoves,
            tag = "setting_legal_moves",
        ) { on -> update { it.copy(showLegalMoves = on) } }
        SwitchRow(
            label = "Show last move",
            description = "Marks the most recently placed disc",
            checked = settings.showLastMove,
            tag = "setting_last_move",
        ) { on -> update { it.copy(showLastMove = on) } }
        SwitchRow(
            label = "Board coordinates",
            description = "Shows A-H and 1-8 around the board",
            checked = settings.showCoordinates,
            tag = "setting_coordinates",
        ) { on -> update { it.copy(showCoordinates = on) } }

        SectionTitle("Sound and touch")
        SwitchRow(
            label = "Sound",
            description = "A soft knock when a disc is placed",
            checked = settings.sound,
            tag = "setting_sound",
        ) { on -> update { it.copy(sound = on) } }
        SwitchRow(
            label = "Haptics",
            description = "A light tap when you place a disc",
            checked = settings.haptics,
            tag = "setting_haptics",
        ) { on -> update { it.copy(haptics = on) } }

        SectionTitle("Help")
        OutlinedButton(
            onClick = viewModel::openTutorial,
            modifier = Modifier.fillMaxWidth().testTag("open_tutorial"),
        ) { Text("Replay tutorial") }
        OutlinedButton(
            onClick = { viewModel.openScreen(MenuScreen.ABOUT) },
            modifier = Modifier.fillMaxWidth().testTag("open_about"),
        ) { Text("About this app") }
    }
}

const val LEARNING_MODE_DESCRIPTION = "Warns you about mistakes and shows each move's score"
const val HARDCORE_SHORT_DESCRIPTION = "No hints or undo"
const val MOVE_SCORES_DESCRIPTION = "Shows the predicted final disc margin on each legal move"
const val DIAGNOSTICS_DESCRIPTION = "Shows how many moves ahead the engine is looking and what it expects, as it thinks"
const val EVAL_BAR_DESCRIPTION = "Shows who is ahead on your turn"
const val HARDCORE_LOCKED_NOTE = "Off in hardcore mode"
@Composable
fun SwitchRow(
    label: String,
    description: String,
    checked: Boolean,
    tag: String,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val faded = if (enabled) 1f else DISABLED_ALPHA
    // The whole row is the switch, so TalkBack reads the label with it and a tap on the text works too.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = LocalContentColor.current.copy(alpha = faded),
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = faded),
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private const val DISABLED_ALPHA = 0.5f

@Composable
private fun StatisticsScreen(viewModel: AppViewModel, onBack: () -> Unit) {
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val lifetime by viewModel.lifetime.collectAsStateWithLifecycle()
    val puzzles by viewModel.puzzleStats.collectAsStateWithLifecycle()
    val dailiesSolved = remember { viewModel.dailiesSolved() }
    var confirmReset by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        SubScreen("Statistics", onBack) {
            // Every section shows from the first visit, at zero until games are played.
            RecordCard(lifetime)
            LifetimeCard(lifetime)
            PuzzlesCard(puzzles, dailiesSolved)
            HardcoreLevelsCard(stats)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { confirmReset = true },
                modifier = Modifier.fillMaxWidth().testTag("stats_reset"),
            ) { Text("Reset statistics") }
        }
        if (confirmReset) {
            BackHandler { confirmReset = false }
            ConfirmOverlay(
                title = "Reset statistics?",
                body = "Your record, lifetime totals and hardcore wins by level will be cleared. Puzzle progress is kept.",
                confirm = "Reset",
                onConfirm = {
                    confirmReset = false
                    viewModel.resetStatistics()
                },
                onDismiss = { confirmReset = false },
            )
        }
    }
}

/**
 * Saves every past game, starred or not, as a CSV file wherever the player chooses, through the
 * system's own save screen, so the app needs no storage permission.
 */
@Composable
private fun ExportGamesButton(games: List<ArchivedGame>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(EXPORT_TYPE)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = GameExport.csv(games)
        scope.launch {
            note = withContext(Dispatchers.IO) {
                try {
                    val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("No file to write to")
                    stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    "Saved ${games.size} ${if (games.size == 1) "game" else "games"}."
                } catch (failure: IOException) {
                    "Could not save the file."
                } catch (failure: SecurityException) {
                    "Could not save the file."
                }
            }
        }
    }
    OutlinedButton(
        onClick = { save.launch(GameExport.fileName(LocalDate.now())) },
        modifier = Modifier.fillMaxWidth().testTag("export_games"),
    ) { Text("Export all games") }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("export_note")) }
}

private const val EXPORT_TYPE = GameExport.MIME_TYPE

/** Wins, losses and draws over every counted game against the engine, whatever the level or hardcore. */
@Composable
private fun RecordCard(lifetime: LifetimeStats) {
    Card(Modifier.fillMaxWidth().testTag("stats_record")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Against the engine", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth()) {
                RecordCount("Wins", lifetime.wins, "record_wins", Modifier.weight(1f))
                RecordCount("Losses", lifetime.losses, "record_losses", Modifier.weight(1f))
                RecordCount("Draws", lifetime.draws, "record_draws", Modifier.weight(1f))
            }
            val games = if (lifetime.games == 1) "1 game" else "%,d games".format(lifetime.games)
            Text(
                text = "$games · ${lifetime.winPercent}% won",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("record_games"),
            )
        }
    }
}

@Composable
private fun RecordCount(label: String, count: Int, tag: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "%,d".format(count),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = MaterialTheme.typography.headlineMedium.fontSize),
            modifier = Modifier.testTag(tag),
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Totals over every counted game, two-player and saved analysis games included. */
@Composable
private fun LifetimeCard(lifetime: LifetimeStats) {
    Card(Modifier.fillMaxWidth().testTag("lifetime_stats")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Lifetime", style = MaterialTheme.typography.titleSmall)
            LifetimeRow("Games played", "%,d".format(lifetime.gamesPlayed), "lifetime_games")
            LifetimeRow("Win streak", "${lifetime.currentStreak} (best ${lifetime.bestStreak})", "lifetime_streak")
            LifetimeRow("Moves played", "%,d".format(lifetime.movesPlayed), "lifetime_moves")
            LifetimeRow("Discs flipped", "%,d".format(lifetime.discsFlipped), "lifetime_flipped")
            LifetimeRow("Most flipped in one move", "${lifetime.mostFlippedInOneMove}", "lifetime_most_flipped")
            LifetimeRow("Most flipped in one game", "${lifetime.mostFlippedInOneGame}", "lifetime_most_flipped_game")
            LifetimeRow("Corners taken", "%,d".format(lifetime.cornersTaken), "lifetime_corners")
            LifetimeRow("Edge squares taken", "%,d".format(lifetime.edgesTaken), "lifetime_edges")
            LifetimeRow("Times the engine had to pass", "%,d".format(lifetime.passesForced), "lifetime_passes_forced")
            LifetimeRow("Biggest win", if (lifetime.wins > 0) "by ${lifetime.biggestWin} discs" else "–", "lifetime_biggest_win")
            LifetimeRow("Wipeouts", "${lifetime.wipeouts}", "lifetime_wipeouts")
        }
    }
}

/** Puzzles won without the answer shown, and daily puzzles won, kept apart from the games and their reset. */
@Composable
private fun PuzzlesCard(puzzles: PuzzleStats, dailiesSolved: Int) {
    Card(Modifier.fillMaxWidth().testTag("puzzle_stats")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Puzzles", style = MaterialTheme.typography.titleSmall)
            LifetimeRow("Puzzles solved", "%,d".format(puzzles.solved), "puzzles_solved")
            LifetimeRow("Daily puzzles solved", "%,d".format(dailiesSolved), "dailies_solved")
            LifetimeRow("Puzzle rating", "${puzzles.rating}", "puzzle_rating")
            LifetimeRow("Best first-try streak", "${puzzles.bestStreak}", "puzzle_best_streak")
        }
    }
}

/**
 * Wins, losses and draws at each level played, from hardcore games only. The table looks the same
 * from the first visit, with a row of dashes until a hardcore game is played.
 */
@Composable
private fun HardcoreLevelsCard(stats: Map<Int, StatLine>) {
    val played = Difficulties.all.filter { (stats[it.stop] ?: StatLine()) != StatLine() }
    Card(Modifier.fillMaxWidth().testTag("stats_hardcore")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Hardcore wins by level", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Games played in hardcore mode from the first move",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatRow("Level", "W", "L", "D", header = true, modifier = Modifier.testTag("stats_header"))
            if (played.isEmpty()) {
                StatRow("None yet", "–", "–", "–", header = false, modifier = Modifier.testTag("stats_empty"))
            }
            for (difficulty in played) {
                val line = stats[difficulty.stop] ?: StatLine()
                StatRow(
                    label = difficulty.label,
                    wins = "${line.wins}",
                    losses = "${line.losses}",
                    draws = "${line.draws}",
                    header = false,
                    modifier = Modifier.testTag("stats_${difficulty.stop}"),
                )
            }
        }
    }
}

@Composable
private fun LifetimeRow(label: String, value: String, tag: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.testTag(tag))
    }
}

private fun archivedTitle(archived: ArchivedGame): String {
    val result = archived.result
    val score = "${result.black}–${result.white}"
    val timedOut = archived.saved.timedOut
    return when {
        // A game lost on time is settled by the clock, not by the discs on the board.
        timedOut != null && archived.saved.mode == GameMode.TWO_PLAYER -> "${timedOut.opposite.label} won on time $score"
        timedOut != null -> "Out of time at $score"
        archived.saved.mode == GameMode.TWO_PLAYER && result.black > result.white -> "Black won $score"
        archived.saved.mode == GameMode.TWO_PLAYER && result.white > result.black -> "White won $score"
        archived.resigned -> "Resigned at $score"
        result.outcome == Outcome.WIN -> "Won $score"
        result.outcome == Outcome.LOSS -> "Lost $score"
        else -> "Draw $score"
    }
}

private fun archivedDetail(archived: ArchivedGame): String {
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(archived.whenMs))
    if (archived.saved.mode == GameMode.TWO_PLAYER) return "Two players · $date"
    return "${Difficulties.forStop(archived.saved.difficultyStop).label} · as ${archived.saved.human.label} · $date"
}

@Composable
private fun PastGamesScreen(viewModel: AppViewModel, onBack: () -> Unit) {
    val games by viewModel.archive.collectAsStateWithLifecycle()
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }
    // Indices stay those of the whole list, which is what reviewArchived expects.
    val shown = games.withIndex().filter { !onlyFavorites || it.value.favorite }
    SubScreen("Past games", onBack) {
        if (games.isEmpty()) {
            Text("Finished games appear here.", modifier = Modifier.testTag("past_games_empty"))
        } else {
            ChoiceRow(
                options = listOf(false, true),
                selected = onlyFavorites,
                label = { if (it) "Favorites" else "All games" },
                tag = { if (it) "past_filter_favorites" else "past_filter_all" },
                onSelect = { onlyFavorites = it },
            )
            Text(
                text = "Your last 50 games are kept. Star a game to keep it for good",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ExportGamesButton(games)
        }
        if (onlyFavorites && shown.isEmpty()) {
            Text("No favorites yet. Tap the star beside a game to add it.", modifier = Modifier.testTag("favorites_empty"))
        }
        for ((index, archived) in shown) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { viewModel.reviewArchived(index) },
                    modifier = Modifier.weight(1f).testTag("past_game_$index"),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(archivedTitle(archived), style = MaterialTheme.typography.titleSmall)
                        Text(archivedDetail(archived), style = MaterialTheme.typography.labelMedium)
                    }
                }
                FavoriteStar(
                    favorite = archived.favorite,
                    onToggle = { viewModel.setFavorite(archived.whenMs, it) },
                    modifier = Modifier.testTag("favorite_$index"),
                )
            }
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    wins: String,
    losses: String,
    draws: String,
    header: Boolean,
    modifier: Modifier = Modifier,
) {
    val textWeight = if (header) FontWeight.Bold else FontWeight.Normal
    Row(modifier.fillMaxWidth()) {
        Text(label, fontWeight = textWeight, modifier = Modifier.weight(3f))
        Text(wins, fontWeight = textWeight, modifier = Modifier.weight(1f))
        Text(losses, fontWeight = textWeight, modifier = Modifier.weight(1f))
        Text(draws, fontWeight = textWeight, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val style = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    val link: AnnotatedString.Builder.(String, String) -> Unit = { label, url ->
        withLink(LinkAnnotation.Url(url, style) { openInBrowser(context, url) }) { append(label) }
    }
    SubScreen("About", onBack) {
        LinkedParagraph("about_author") {
            append("Offline Othello was created by Filip Jander using Claude. It is independent, and not affiliated with or endorsed by MegaHouse, which owns the Othello trademark. More at ")
            link("filipjander.com", WEBSITE)
            append(".")
        }
        LinkedParagraph("about_privacy") {
            append("It collects no personal information and has no internet access. Read the ")
            link("privacy policy", PRIVACY_URL)
            append(".")
        }
        LinkedParagraph("about_engine") {
            append("The opponent is powered by ")
            link("Edax", EDAX_URL)
            append(", a game engine by Richard Delorme, with the ")
            link("optimized version", EDAX_OPTIMIZED_URL)
            append(" by Toshihiko Okuhara.")
        }
        LinkedParagraph("about_book") {
            append("The opening book comes from ")
            link("Egaroucid", EGAROUCID_URL)
            append(" by Takuto Yamana, also licensed under the GNU General Public License, version 3.")
        }
        LinkedParagraph("about_photos") {
            append("Boards in photos are found with the help of ")
            link("BoofCV", BOOFCV_URL)
            append(" by Peter Abeles, licensed under the ")
            link("Apache License 2.0", APACHE_URL)
            append(".")
        }
        LinkedParagraph("about_license") {
            append("Edax is free software licensed under the ")
            link("GNU General Public License, version 3", GPL_URL)
            append(
                ". Because it includes Edax, this app is also licensed under GPL-3.0. The complete " +
                    "source code is available at no charge, and the link is in this app's Google Play listing.",
            )
        }
        LinkedParagraph("about_warranty") {
            append("This program comes with absolutely no warranty, to the extent permitted by applicable law. See ")
            link("the license", GPL_URL)
            append(" for details.")
        }
        Text(
            text = versionLine(BuildConfig.VERSION_NAME, LocalDate.parse(BuildConfig.RELEASE_DATE)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("about_version"),
        )
    }
}

/** The version and the day it was released, the date written the way the phone's language writes dates. */
internal fun versionLine(version: String, released: LocalDate, locale: Locale = Locale.getDefault()): String =
    "Version $version · released ${DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(released)}"

internal const val WEBSITE = "https://filipjander.com"
/** Google Play requires the policy to be linked in the app as well as in its listing. */
internal const val PRIVACY_URL = "https://fileep.github.io/offline-othello/store/privacy-policy.html"
internal const val EDAX_URL = "https://github.com/abulmo/edax-reversi"
internal const val EDAX_OPTIMIZED_URL = "https://github.com/okuhara/edax-reversi-AVX"
internal const val EGAROUCID_URL = "https://github.com/Nyanyan/Egaroucid"
internal const val GPL_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
internal const val BOOFCV_URL = "https://boofcv.org"
internal const val APACHE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

/** Opens [url] in the user's default browser, and does nothing on a phone that has none. */
internal fun openInBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (ignored: ActivityNotFoundException) {
        // Nothing can show a web page, so the tap does nothing.
    }
}

@Composable
private fun LinkedParagraph(tag: String, build: AnnotatedString.Builder.() -> Unit) {
    Text(
        text = buildAnnotatedString(build),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(tag),
    )
}
