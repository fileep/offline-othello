package app.offlineothello.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.offlineothello.data.BoardTheme
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.AppBackground
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.OfflineOthelloTheme
import app.offlineothello.ui.theme.palette
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every board theme with all its overlays, a flip caught halfway and the score chip
 * icons to `app/build/screens`, so the fruit slices can be looked at next to the other themes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class FruitThemeRenderTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun everyThemeWithOverlaysAndAFlip() {
        var theme by mutableStateOf(BoardTheme.DEEP_TIDE)
        var scene by mutableStateOf(Scene.OVERLAYS)
        rule.setContent { Showcase(theme, scene) }
        for (each in BoardTheme.entries) {
            for (shown in Scene.entries) {
                theme = each
                scene = shown
                rule.waitForIdle()
                val image = rule.onRoot().captureToImage().asAndroidBitmap()
                save("theme-${each.name.lowercase().replace('_', '-')}-${shown.name.lowercase()}", image)
            }
        }
    }

    private fun save(name: String, image: Bitmap) {
        val directory = File("build/screens").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private enum class Scene { OVERLAYS, FLIP, POP, SETTLED }

    @Composable
    private fun Showcase(theme: BoardTheme, scene: Scene) {
        val palette = theme.palette()
        OfflineOthelloTheme {
            Column(
                Modifier.fillMaxSize().background(AppBackground).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (size in listOf(24.dp, 48.dp, 96.dp)) {
                        ChipIcon(Disc.BLACK, palette, size)
                        ChipIcon(Disc.WHITE, palette, size)
                    }
                }
                Box(Modifier.size(BOARD_SIDE)) {
                    when (scene) {
                        Scene.OVERLAYS -> OverlayBoard(palette)
                        Scene.FLIP -> FlipBoard(palette, elapsedMs = 270f)
                        Scene.POP -> FlipBoard(palette, elapsedMs = 60f)
                        Scene.SETTLED -> FlipBoard(palette, elapsedMs = null)
                    }
                }
            }
        }
    }

    @Composable
    private fun ChipIcon(side: Disc, palette: BoardPalette, size: Dp) = DiscIcon(side, palette, Modifier.size(size))

    /** Legal-move dots and scores (one of them bad), a hint ring, a played ring, highlights and the last-move dot. */
    @Composable
    private fun OverlayBoard(palette: BoardPalette) {
        val (position, last) = remember { midgame() }
        val legal = position.legalSquares()
        val scores = legal.mapIndexed { index, square -> RankedMove(square, 8 - 5 * index) }
        val occupied = (0 until Squares.COUNT).filter { position.discAt(it) != null }
        BoardCanvas(
            position = position,
            palette = palette,
            legalMoves = position.legalMoves(),
            lastMove = last,
            hint = legal.first(),
            played = legal.last(),
            highlights = Squares.bit(occupied.first { it != last }) or Squares.bit(Squares.of(0, 7)),
        )
        MoveScoreLabels(scores, palette)
    }

    /**
     * Black has just played a1, flipping b1 to g1 one after another, so at 270 ms the row shows
     * each stage of a turn. At 60 ms the a1 disc is still popping in. Without [elapsedMs] the
     * flips are over and a1 carries the last-move dot.
     */
    @Composable
    private fun FlipBoard(palette: BoardPalette, elapsedMs: Float?) {
        val row = (1..6).fold(0L) { bits, file -> bits or Squares.bit(Squares.of(file, 0)) }
        val before = Position(
            black = Squares.bit(Squares.of(7, 0)) or 0x0000_0018_0C00_0000L,
            white = row or 0x0000_0000_1020_0000L,
            sideToMove = Disc.BLACK,
        )
        val placed = Squares.of(0, 0)
        val animation = FlipAnimation(id = 1, placed = placed, flips = before.flips(placed), mover = Disc.BLACK, flipMs = 300, staggerMs = 60)
        if (elapsedMs == null) {
            BoardCanvas(position = before.play(placed), palette = palette, lastMove = placed)
        } else {
            val clock = remember(elapsedMs) { Animatable(elapsedMs) }
            BoardCanvas(position = before.play(placed), palette = palette, animation = animation, clock = clock)
        }
    }

    private fun midgame(): Pair<Position, Int> {
        var position = Position.START
        var last = -1
        repeat(14) { move ->
            if (position.mustPass) position = position.pass()
            val moves = position.legalSquares()
            if (moves.isEmpty()) return@repeat
            last = moves[(move * 7) % moves.size]
            position = position.play(last)
        }
        return position to last
    }

    private companion object {
        val BOARD_SIDE = 360.dp
    }
}
