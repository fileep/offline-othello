package app.offlineothello.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.Squares
import java.util.Locale

/** [source] and [played] are null while the engine is still thinking. [bookBest] is set for a book move. */
data class EngineReport(
    val status: SearchStatus?,
    val source: MoveSource? = null,
    val played: Int? = null,
    val bookBest: RankedMove? = null,
)

/** Sources that did no searching of their own now, so the effort shown would be an earlier search's. */
private val REUSED = setOf(MoveSource.SOLVED_EARLIER, MoveSource.REPEATED)

/** Sources whose move came from no search, so any search status alongside belongs to something else. */
private val UNSEARCHED = setOf(MoveSource.RANDOM, MoveSource.FALLBACK, MoveSource.ONLY_MOVE, MoveSource.SLIP)

private const val MAX_LINE_SHOWN = 8
private val PANEL_HEIGHT = 132.dp
private val COMPACT_PANEL_HEIGHT = 84.dp
private val ROW_TEXT = 12.sp
private val ROW_LINE_HEIGHT = 16.sp

internal fun signedScore(score: Int): String = if (score > 0) "+$score" else "$score"

internal fun squareLabel(square: Int?): String = when (square) {
    null -> "–"
    Squares.PASS -> "pass"
    else -> Squares.name(square).uppercase()
}

private fun compact(value: Long): String = when {
    value >= 1_000_000_000L -> String.format(Locale.US, "%.1f G", value / 1e9)
    value >= 1_000_000L -> String.format(Locale.US, "%.1f M", value / 1e6)
    value >= 1_000L -> String.format(Locale.US, "%.1f K", value / 1e3)
    else -> "$value"
}

/** The label and value lines of the panel, in display order. */
internal fun diagnosticRows(report: EngineReport): List<Pair<String, String>> {
    val source = report.source
    val book = report.bookBest
    if (source == MoveSource.BOOK) {
        val rows = mutableListOf("Method" to "Opening book")
        if (book != null) rows += "Best" to variety("${squareLabel(book.square)} · book ${signedScore(book.score)}", book.square, report.played)
        return rows
    }
    val status = report.status.takeUnless { source in UNSEARCHED }
    val rows = mutableListOf("Method" to methodOf(report, status))
    if (status == null || status.depth < 0) return rows

    rows += "Depth" to depthOf(status)
    rows += "Best" to bestOf(report, status)
    if (status.line.isNotEmpty()) {
        val shown = status.line.take(MAX_LINE_SHOWN).joinToString(" ", transform = ::squareLabel)
        rows += "Line" to if (status.line.size > MAX_LINE_SHOWN) "$shown …" else shown
    }
    if (source !in REUSED) {
        val seconds = String.format(Locale.US, "%.1f s", status.timeMs / 1000f)
        rows += "Effort" to "${compact(status.nodes)} positions · ${compact(status.nodesPerSecond)}/s · $seconds"
    }
    rows += "Setup" to "${status.threads} " + (if (status.threads == 1) "thread" else "threads") +
        " · ${compact(1L shl status.hashBits)} hash entries"
    return rows
}

private fun methodOf(report: EngineReport, status: SearchStatus?): String {
    val perfect = if (status?.isExactSolve == true) " (perfect play)" else ""
    return when {
        report.source == MoveSource.RANDOM -> "Random move, no search (level handicap)"
        report.source == MoveSource.SLIP -> "Deliberate slip (level handicap)"
        report.source == MoveSource.ONLY_MOVE -> "Only legal move, no search needed"
        report.source == MoveSource.FALLBACK -> "Simple fallback, engine unavailable"
        report.source == MoveSource.SOLVED_EARLIER -> "Endgame solve reused from an earlier move (perfect play)"
        report.source == MoveSource.REPEATED -> "Same search as before, answer reused$perfect"
        report.source == MoveSource.PONDERED -> "Found while you were thinking$perfect"
        report.source == MoveSource.PONDER_CONTINUED -> "Started while you were thinking$perfect"
        report.source == MoveSource.HURRIED && (status == null || status.depth < 0) -> "Moved now as asked, before any search"
        report.source == MoveSource.HURRIED -> "Moved now as asked, best found so far"
        status == null || status.depth < 0 -> "Starting search"
        status.isExactSolve -> "Exact endgame solve (perfect play)"
        status.reachesGameEnd && status.cutShort -> "Ran out of time while solving"
        status.reachesGameEnd -> "Endgame solve, ${status.confidence}% sure"
        status.targetDepth >= status.empties && status.running -> "Deepening toward an endgame solve"
        status.targetDepth >= status.empties -> "Ran out of time before solving"
        else -> "Midgame search"
    }
}

private fun depthOf(status: SearchStatus): String = if (status.reachesGameEnd) {
    "All ${status.empties} remaining moves"
} else {
    val goal = if (status.depth < status.targetDepth) ", goal ${status.targetDepth}" else ""
    "${status.depth} moves ahead at ${status.confidence}%$goal"
}

private fun bestOf(report: EngineReport, status: SearchStatus): String {
    val best = "${squareLabel(status.move)} · engine ${signedScore(status.score)}"
    return if (report.source == MoveSource.NEAR_BEST) variety(best, status.move, report.played) else best
}

private fun variety(best: String, bestSquare: Int?, played: Int?): String =
    if (played != null && played != bestSquare) "$best · played ${squareLabel(played)} for variety" else best

@Composable
fun EngineDiagnosticsPanel(report: EngineReport?, thinking: Boolean, compact: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .height(if (compact) COMPACT_PANEL_HEIGHT else PANEL_HEIGHT)
            .background(MaterialTheme.colorScheme.surface, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("engine_diagnostics"),
    ) {
        Text(
            text = if (thinking) "Engine · thinking" else "Engine · last search",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        if (report == null) {
            Text(
                text = "Details appear when the engine next moves",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("diagnostics_waiting"),
            )
        } else {
            for ((label, value) in diagnosticRows(report)) DiagnosticRow(label, value)
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().testTag("diagnostic_${label.lowercase()}")) {
        Text(
            text = label,
            fontSize = ROW_TEXT,
            lineHeight = ROW_LINE_HEIGHT,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            // In sp so a larger system font widens the column with its text.
            modifier = Modifier.width(with(LocalDensity.current) { 52.sp.toDp() }),
        )
        Text(
            text = value,
            fontSize = ROW_TEXT,
            lineHeight = ROW_LINE_HEIGHT,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
