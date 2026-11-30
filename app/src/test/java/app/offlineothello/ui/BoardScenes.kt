package app.offlineothello.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.offlineothello.engine.RankedMove
import app.offlineothello.game.Disc
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

// Boards and pixel checks shared by the render tests that look at disc art.

/** Black to move; a1 turns the white run b1 to g1 and nothing else. */
internal val FLIP_BEFORE: Position = boardOf(
    ".WWWWWWB",
    "B..WB...",
    ".WBBW...",
    "..WWBB..",
    ".BBWBW..",
    "..WBW...",
    "...B.W..",
    "........",
)

/** Rank 1 first, files A to H left to right. */
internal fun boardOf(vararg ranks: String): Position {
    var black = 0L
    var white = 0L
    for ((rank, row) in ranks.withIndex()) {
        for ((file, mark) in row.withIndex()) {
            when (mark) {
                'B' -> black = black or Squares.bit(Squares.of(file, rank))
                'W' -> white = white or Squares.bit(Squares.of(file, rank))
            }
        }
    }
    return Position(black = black, white = white, sideToMove = Disc.BLACK)
}

/** Black has just played a1, turning b1 to g1 one after another, so the row shows each stage of a flip. */
@Composable
internal fun FlipScene(palette: BoardPalette) {
    val placed = Squares.of(0, 0)
    val animation = FlipAnimation(id = 1, placed = placed, flips = FLIP_BEFORE.flips(placed), mover = Disc.BLACK, flipMs = 300, staggerMs = 60)
    val clock = remember { Animatable(270f) }
    BoardCanvas(position = FLIP_BEFORE.play(placed), palette = palette, lastMove = placed, animation = animation, clock = clock)
}

/**
 * White's reply carries the last-move dot, a1 the played ring, the hint ring an empty square and
 * one disc a highlight. With [scores], half the legal squares show scores, one of them bad.
 */
@Composable
internal fun OverlayScene(palette: BoardPalette, scores: Boolean) {
    val afterBlack = FLIP_BEFORE.play(Squares.of(0, 0))
    val reply = afterBlack.legalSquares().first()
    val position = afterBlack.play(reply)
    val legal = position.legalSquares()
    val scored = if (scores) legal.filterIndexed { index, _ -> index % 2 == 0 } else emptyList()
    val dots = scored.fold(position.legalMoves()) { bits, square -> bits and Squares.bit(square).inv() }
    BoardCanvas(
        position = position,
        palette = palette,
        legalMoves = dots,
        lastMove = reply,
        hint = legal.last(),
        played = Squares.of(0, 0),
        highlights = Squares.bit(Squares.of(4, 3)),
    )
    // The best, a fair one and then mistakes.
    val values = scored.indices.map { index -> if (index < 2) 6 - 2 * index else 6 - MoveQuality.MISTAKE_DISCS - index }
    MoveScoreLabels(scored.zip(values) { square, score -> RankedMove(square, score) }, palette)
}

internal fun saveScreen(name: String, image: Bitmap) {
    val directory = File("build/screens").apply { mkdirs() }
    File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

internal class DiscPixels(val baseShare: Float, val edgeShare: Float, val luminance: Float)

/**
 * Looks at a disc filling [image], short of the rim drawn round its edge: the share of it within
 * reach of [base], the same share in the ring beyond holiday emblems, and its mean luminance.
 */
internal fun measureDisc(image: Bitmap, base: Color): DiscPixels {
    val radius = minOf(image.width, image.height) / 2f
    val centreX = image.width / 2f
    val centreY = image.height / 2f
    var inside = 0
    var onBase = 0
    var edge = 0
    var edgeOnBase = 0
    var luminance = 0.0
    for (y in 0 until image.height) {
        for (x in 0 until image.width) {
            val distance = hypot(x + 0.5f - centreX, y + 0.5f - centreY) / radius
            if (distance > 0.94f) continue
            val pixel = Color(image.getPixel(x, y))
            val near = abs(pixel.red - base.red) < 0.08f && abs(pixel.green - base.green) < 0.08f &&
                abs(pixel.blue - base.blue) < 0.08f
            inside++
            luminance += pixel.luminance()
            if (near) onBase++
            if (distance > EMBLEM_REACH + 0.04f) {
                edge++
                if (near) edgeOnBase++
            }
        }
    }
    return DiscPixels(onBase.toFloat() / inside, edgeOnBase.toFloat() / edge, (luminance / inside).toFloat())
}
