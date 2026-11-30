package app.offlineothello.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.offlineothello.data.Settings
import app.offlineothello.game.Disc
import app.offlineothello.game.GameClock
import app.offlineothello.game.GameMode

/** Below this a clock turns red, so the player sees their time running out. */
const val LOW_TIME_MS = 30_000L

/** Practice boards, analysis and play tests, never have a clock. */
val GameSession.canBeTimed: Boolean get() = mode != GameMode.ANALYSIS && !isPlayTest

/**
 * Whose clock runs now: the player to move, on their own turn, while nothing holds the game up. It
 * stops while the engine works for them or for itself, while discs flip, while the game menu is
 * open and while the app is away.
 */
fun GameSession.clockRunsFor(paused: Boolean): Disc? {
    val position = game.position
    val held = paused || menuOpen || phase != Phase.HUMAN_TURN || animation != null || result != null ||
        blunder != null || reviewing || hintLoading || scoringMoves || position.isGameOver || position.mustPass
    return position.sideToMove.takeIf { !held && (isFreePlay || it == human) }
}

/** This session with its clock running for [clockRunsFor], reading [now] only when that changes anything. */
fun GameSession.withClockSynced(paused: Boolean, now: () -> Long): GameSession {
    val clock = clock ?: return this
    val side = clockRunsFor(paused)
    if (clock.running == side) return this
    val time = now()
    return copy(clock = if (side == null) clock.stopped(time) else clock.runningFor(side, time))
}

/** The result card's title for a game [side] lost on time. */
fun GameSession.outOfTimeTitle(side: Disc): String =
    if (isFreePlay) "${side.opposite.label} wins on time" else "Out of time"

/**
 * The clocks under the score chips: the player's under theirs, or one under each side's in a
 * two-player game. Nothing for a game that is not timed.
 */
@Composable
fun TimedClocks(session: GameSession) {
    val clock = session.clock ?: return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (side in Disc.entries) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (session.isFreePlay || side == session.human) {
                    val owner = if (session.isFreePlay) "${side.label}'s time" else "Your time"
                    ClockPill(owner, side, clock.shownMs(side), running = clock.running == side)
                }
            }
        }
    }
}

@Composable
private fun ClockPill(owner: String, side: Disc, ms: Long, running: Boolean) {
    val low = ms < LOW_TIME_MS
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val content = when {
        low -> colors.onErrorContainer
        running -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val edge = when {
        low -> colors.error
        running -> colors.primary
        else -> colors.outline
    }
    val description = "$owner: ${spokenTime(ms)} left" + if (low) ", running low" else ""
    Row(
        Modifier
            .background(if (low) colors.errorContainer else colors.surface, shape)
            .border(if (running || low) 2.dp else 1.dp, edge, shape)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .testTag("clock_${side.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClockGlyph(content, Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = GameClock.format(ms),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = if (running || low) FontWeight.Bold else FontWeight.Medium,
            color = content,
        )
    }
}

/** A small clock face with its hands at ten past twelve. */
@Composable
private fun ClockGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val radius = size.minDimension / 2f - stroke / 2f
        drawCircle(color, radius, style = Stroke(stroke))
        drawLine(color, center, center + Offset(0f, -radius * 0.6f), stroke, StrokeCap.Round)
        drawLine(color, center, center + Offset(radius * 0.45f, radius * 0.1f), stroke, StrokeCap.Round)
    }
}

/** [ms] as TalkBack should read it, rounded up to the second like the clock. */
internal fun spokenTime(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0L) + 999L) / 1_000L
    if (seconds == 0L) return "no time"
    val parts = listOf(seconds / 3_600 to "hour", seconds / 60 % 60 to "minute", seconds % 60 to "second")
    return parts.filter { it.first > 0 }.joinToString(" ") { (count, unit) -> "$count $unit" + if (count == 1L) "" else "s" }
}

/**
 * The game menu's Timed game switch, with the minutes once it is on. It changes this game, giving
 * full time from now, and the setting for the games after it. Analysis boards have no clock.
 */
@Composable
fun TimedGameSwitch(session: GameSession, settings: Settings, viewModel: AppViewModel) {
    if (!session.canBeTimed) return
    val clock = session.clock
    val whose = if (session.isFreePlay) "Each player's clock runs only on their turn" else "Your clock runs only on your turn"
    SwitchRow(
        label = "Timed game",
        description = if (clock != null) {
            "$whose and stops while this menu is open. Changing the minutes starts it again"
        } else {
            "$whose. Run out of time and you lose. Turning it on gives full time from now"
        },
        checked = clock != null,
        tag = "menu_timed",
        onChange = viewModel::setTimedGame,
    )
    if (clock != null) {
        val seconds = (clock.limitMs / GameClock.MS_PER_SECOND).toInt().takeIf { it > 0 } ?: settings.timedSeconds
        TimedMinutesField(seconds, "menu_timed_minutes", viewModel::setTimedSeconds)
    }
}

/** The Settings screen's switch for timed games, with the minutes once it is on. */
@Composable
fun TimedGameSetting(settings: Settings, viewModel: AppViewModel) {
    SwitchRow(
        label = "Timed games",
        description = TIMED_GAMES_DESCRIPTION,
        checked = settings.timedGame,
        tag = "setting_timed",
        onChange = viewModel::setTimedGame,
    )
    if (settings.timedGame) TimedMinutesField(settings.timedSeconds, "setting_timed_minutes", viewModel::setTimedSeconds)
}

const val TIMED_GAMES_DESCRIPTION = "Run out of time and you lose"

/**
 * Minutes for each player, with decimals such as 1.5, passed on in seconds as soon as they make a
 * valid time.
 */
@Composable
fun TimedMinutesField(seconds: Int, tag: String, onSeconds: (Int) -> Unit) {
    var text by remember { mutableStateOf(GameClock.minutesText(seconds)) }
    // A time set elsewhere shows here, unless the text already says it, as "1." does on the way to "1.5".
    LaunchedEffect(seconds) { if (GameClock.secondsOf(text) != seconds) text = GameClock.minutesText(seconds) }
    val valid = GameClock.secondsOf(text)?.let { it in GameClock.MIN_SECONDS..GameClock.MAX_SECONDS } == true
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = minutesInput(typed)
            GameClock.secondsOf(text)
                ?.takeIf { it in GameClock.MIN_SECONDS..GameClock.MAX_SECONDS && it != seconds }
                ?.let(onSeconds)
        },
        label = { Text("Minutes per player") },
        suffix = { Text("min") },
        singleLine = true,
        isError = !valid,
        supportingText = if (valid) null else {
            { Text("From ${GameClock.minutesText(GameClock.MIN_SECONDS)} to ${GameClock.minutesText(GameClock.MAX_SECONDS)} minutes") }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        modifier = Modifier.widthIn(max = MINUTES_FIELD_WIDTH).fillMaxWidth().testTag(tag),
    )
}

private val MINUTES_FIELD_WIDTH = 240.dp

private const val MINUTES_DIGITS = 3
private const val MINUTES_DECIMALS = 2

/** What the minutes field keeps of [typed]: up to three digits, then at most one point and two decimals. */
internal fun minutesInput(typed: String): String {
    val kept = typed.filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
    val point = kept.indexOf('.')
    if (point < 0) return kept.take(MINUTES_DIGITS)
    val decimals = kept.substring(point + 1).filter(Char::isDigit).take(MINUTES_DECIMALS)
    return kept.substring(0, point).take(MINUTES_DIGITS) + "." + decimals
}
