package app.offlineothello.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val GOLD_ON_DARK = Color(0xFFFFC857)
private val GOLD_ON_LIGHT = Color(0xFFB06A00)
private const val STAR_POINTS = 5
private const val INNER_RADIUS = 0.45f

/** A star that marks a past game as a favorite, drawn rather than taken from a font so it never shows as an emoji. */
@Composable
fun FavoriteStar(favorite: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val gold = if (light) GOLD_ON_LIGHT else GOLD_ON_DARK
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    IconToggleButton(
        checked = favorite,
        onCheckedChange = onToggle,
        modifier = modifier.semantics { contentDescription = "Favorite" },
    ) {
        Canvas(Modifier.size(24.dp)) {
            val star = starPath(center, size.minDimension / 2f)
            if (favorite) {
                drawPath(star, gold)
            } else {
                drawPath(star, outline, style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round))
            }
        }
    }
}

private fun starPath(center: Offset, radius: Float): Path = Path().apply {
    for (point in 0 until STAR_POINTS * 2) {
        val reach = if (point % 2 == 0) radius else radius * INNER_RADIUS
        val angle = -PI / 2 + point * PI / STAR_POINTS
        val x = center.x + reach * cos(angle).toFloat()
        val y = center.y + reach * sin(angle).toFloat()
        if (point == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
