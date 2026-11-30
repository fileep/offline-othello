package app.offlineothello.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.offlineothello.data.BoardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardPaletteTest {

    @Test
    fun overlaysDrawnOnTheBoardStandOutFromIt() {
        for (theme in BoardTheme.entries) {
            val palette = theme.palette()
            val overlays = mapOf(
                "score" to palette.scoreText,
                "bad score" to palette.badScoreText,
                "hint" to palette.hint,
                "played ring" to palette.playedRing,
            )
            for ((name, color) in overlays) {
                val contrast = contrast(color, palette.board)
                assertTrue("$theme $name contrast $contrast", contrast >= MIN_CONTRAST)
            }
        }
    }

    @Test
    fun eachArtThemeDrawsItsOwnDiscs() {
        val art = mapOf(
            BoardTheme.FRUIT to DiscStyle.FRUIT,
            BoardTheme.STARFIELD to DiscStyle.PLANET,
            BoardTheme.NEON to DiscStyle.NEON,
            BoardTheme.SKETCH to DiscStyle.SKETCH,
            BoardTheme.PIXEL to DiscStyle.PIXEL,
        )
        for (theme in BoardTheme.entries) {
            assertEquals(theme.name, art[theme] ?: DiscStyle.FLAT, theme.palette().discStyle)
        }
    }

    @Test
    fun classicGreenHasPlainDiscsAndTheFourDots() {
        val classic = BoardTheme.CLASSIC_GREEN.palette()
        val plain = BoardTheme.DEEP_TIDE.palette()
        assertEquals("Classic green", BoardTheme.CLASSIC_GREEN.label)
        assertEquals(DiscStyle.FLAT, classic.discStyle)
        assertEquals(BoardStyle.CLASSIC, classic.boardStyle)
        assertEquals(plain.blackDisc, classic.blackDisc)
        assertEquals(plain.whiteDisc, classic.whiteDisc)
        assertTrue("green felt", classic.board.green > classic.board.red && classic.board.green > classic.board.blue)
    }

    /** At least as visible as the legal-move dots on the original themes. */
    @Test
    fun legalMoveDotsShowOnTheBoard() {
        for (theme in BoardTheme.entries) {
            val palette = theme.palette()
            val contrast = contrast(palette.legal.compositeOver(palette.board), palette.board)
            assertTrue("$theme legal dots contrast $contrast", contrast >= MIN_LEGAL_CONTRAST)
        }
    }

    /** The last-move dot is drawn in the other side's color, so the two have to stand well apart. */
    @Test
    fun lastMoveDotStandsOutOnEitherDisc() {
        for (theme in BoardTheme.entries.filter { it != BoardTheme.FRUIT }) {
            val palette = theme.palette()
            val contrast = contrast(palette.blackDisc, palette.whiteDisc)
            assertTrue("$theme disc contrast $contrast", contrast >= MIN_DISC_CONTRAST)
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private companion object {
        /** The WCAG minimum for large bold text, which the score labels are. */
        const val MIN_CONTRAST = 3f
        const val MIN_LEGAL_CONTRAST = 2f
        const val MIN_DISC_CONTRAST = 7f
    }
}
