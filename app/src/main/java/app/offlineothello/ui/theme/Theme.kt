package app.offlineothello.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.offlineothello.data.Appearance
import app.offlineothello.data.BoardTheme
import app.offlineothello.game.Disc

val AppBackground = Color(0xFF080B0E)
private val AppSurface = Color(0xFF14191F)
private val AppAccent = Color(0xFF6CCFC4)
private val AppOnSurface = Color(0xFFE6EAEE)

private val DarkColors = darkColorScheme(
    primary = AppAccent,
    onPrimary = Color(0xFF04211E),
    secondary = Color(0xFF9DB4C4),
    onSecondary = Color(0xFF0E1A22),
    secondaryContainer = Color(0xFF243B3A),
    onSecondaryContainer = Color(0xFFC4ECE7),
    background = AppBackground,
    onBackground = AppOnSurface,
    surface = AppSurface,
    onSurface = AppOnSurface,
    surfaceVariant = Color(0xFF232B33),
    onSurfaceVariant = Color(0xFFAEB8C1),
    outline = Color(0xFF47535E),
    outlineVariant = Color(0xFF39434C),
)

val LightBackground = Color(0xFFF3F5F6)
private val LightOnSurface = Color(0xFF151B20)

// The accent is a deeper teal here, since the dark theme's would be too pale to read on white.
private val LightColors = lightColorScheme(
    primary = Color(0xFF00695F),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF46606C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE7E3),
    onSecondaryContainer = Color(0xFF0B2B28),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = Color(0xFFFFFFFF),
    onSurface = LightOnSurface,
    surfaceVariant = Color(0xFFDDE4E8),
    onSurfaceVariant = Color(0xFF4A565F),
    outline = Color(0xFF76838C),
    outlineVariant = Color(0xFFBCC7CE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FA),
    surfaceContainer = Color(0xFFEFF3F5),
    surfaceContainerHigh = Color(0xFFE9EEF1),
    surfaceContainerHighest = Color(0xFFE2E8EC),
)

fun Appearance.colors(): ColorScheme = if (this == Appearance.LIGHT) LightColors else DarkColors

@Composable
fun OfflineOthelloTheme(appearance: Appearance = Appearance.DARK, content: @Composable () -> Unit) {
    val colors = appearance.colors()
    MaterialTheme(colorScheme = colors) {
        // Text outside a Card or Button takes this color, which would otherwise be black.
        CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
    }
}

/**
 * How discs are drawn: plain [BoardPalette.blackDisc] and [BoardPalette.whiteDisc] circles, which
 * alone take holiday decorations, or a theme's own art: fruit slices, a dark planet and a pale
 * moon, glowing neon rings, ink and hollow pen circles, or 8-bit pixels.
 */
enum class DiscStyle { FLAT, FRUIT, PLANET, NEON, SKETCH, PIXEL }

/**
 * What the board shows under the discs: its color and grid lines, plus the four dots at the
 * corners of the central 4x4 on [CLASSIC], scattered stars on [STARFIELD], glowing lines on
 * [NEON], wobbly pen lines on [SKETCH], or square corners and a checker of cells on [PIXEL].
 */
enum class BoardStyle { PLAIN, CLASSIC, STARFIELD, NEON, SKETCH, PIXEL }

/**
 * [blackDisc] and [whiteDisc] also fill the evaluation bar and the last-move dot, so a palette
 * with its own disc art sets them to the art's main colors. [scoreText], [badScoreText] and
 * [playedRing] are drawn straight on the board, so they have to read against [board].
 */
data class BoardPalette(
    val board: Color,
    val line: Color,
    val legal: Color,
    val hint: Color,
    val blackDisc: Color = Color(0xFF15181C),
    val blackDiscRim: Color = Color(0xFF6E7B87),
    val whiteDisc: Color = Color(0xFFF2F4F6),
    val discShadow: Color = Color(0x55000000),
    val discStyle: DiscStyle = DiscStyle.FLAT,
    val boardStyle: BoardStyle = BoardStyle.PLAIN,
    val scoreText: Color = Color(0xFFF2F4F6),
    val badScoreText: Color = Color(0xFFFFB4A8),
    val playedRing: Color = Color(0xFFFF8A75),
) {
    fun disc(side: Disc): Color = if (side == Disc.BLACK) blackDisc else whiteDisc
}

fun BoardTheme.palette(): BoardPalette = when (this) {
    BoardTheme.DEEP_TIDE -> BoardPalette(
        board = Color(0xFF1E4D5E),
        line = Color(0xFF143845),
        legal = Color(0x9926C6B4),
        hint = Color(0xFFFFC857),
    )
    // The tournament look: felt green, dark lines and plain discs.
    BoardTheme.CLASSIC_GREEN -> BoardPalette(
        board = Color(0xFF1A6E3F),
        line = Color(0xFF0B3A20),
        legal = Color(0x8CB9F2CF),
        hint = Color(0xFFFFD54F),
        boardStyle = BoardStyle.CLASSIC,
        playedRing = Color(0xFFFFA494),
    )
    BoardTheme.WALNUT -> BoardPalette(
        board = Color(0xFF5B4031),
        line = Color(0xFF412C20),
        legal = Color(0x99E8B66B),
        hint = Color(0xFF7FE0D4),
    )
    BoardTheme.DUSK -> BoardPalette(
        board = Color(0xFF3B3963),
        line = Color(0xFF2A284B),
        legal = Color(0x99B79CFF),
        hint = Color(0xFFFFC857),
    )
    // Dark planets against pale moons, in a night sky.
    BoardTheme.STARFIELD -> BoardPalette(
        board = Color(0xFF0E1630),
        line = Color(0xFF223057),
        legal = Color(0x99A8B8FF),
        hint = Color(0xFFFFC857),
        blackDisc = Color(0xFF2C2645),
        whiteDisc = Color(0xFFE9E6DC),
        discShadow = Color(0x80000000),
        discStyle = DiscStyle.PLANET,
        boardStyle = BoardStyle.STARFIELD,
    )
    // Dark discs ringed in pink against bright glowing ones, on a glowing grid.
    BoardTheme.NEON -> BoardPalette(
        board = Color(0xFF0D0A18),
        line = Color(0xFFC27BFF),
        legal = Color(0x9933E1FF),
        hint = Color(0xFFFFE45C),
        blackDisc = Color(0xFF15111F),
        whiteDisc = Color(0xFFE8FBFF),
        discShadow = Color(0x00000000),
        discStyle = DiscStyle.NEON,
        boardStyle = BoardStyle.NEON,
        playedRing = Color(0xFFFF9A3C),
    )
    // Inked discs against hollow pen circles, on a hand-drawn grid.
    BoardTheme.SKETCH -> BoardPalette(
        board = Color(0xFFF2ECDC),
        line = Color(0xFF4F5466),
        legal = Color(0xA65A6378),
        hint = Color(0xFF1E5FD0),
        blackDisc = Color(0xFF262A36),
        whiteDisc = Color(0xFFFBF8EF),
        discShadow = Color(0x22000000),
        discStyle = DiscStyle.SKETCH,
        boardStyle = BoardStyle.SKETCH,
        scoreText = Color(0xFF2B2E38),
        badScoreText = Color(0xFFB3261E),
        playedRing = Color(0xFFC2185B),
    )
    // 8-bit discs on a checker of cells.
    BoardTheme.PIXEL -> BoardPalette(
        board = Color(0xFF2A3F66),
        line = Color(0xFF16243F),
        legal = Color(0x99FFE08A),
        hint = Color(0xFFFFE066),
        blackDisc = Color(0xFF1C1C28),
        whiteDisc = Color(0xFFF2F2EE),
        discShadow = Color(0x66000000),
        discStyle = DiscStyle.PIXEL,
        boardStyle = BoardStyle.PIXEL,
    )
    // Black is a kiwi slice and white an orange slice, on a pale tan board.
    BoardTheme.FRUIT -> BoardPalette(
        board = Color(0xFFEBDDBC),
        line = Color(0xFFCDB98F),
        legal = Color(0x997A6440),
        hint = Color(0xFF1E5FD0),
        blackDisc = Color(0xFF5E9E2A),
        whiteDisc = Color(0xFFF28C1E),
        discShadow = Color(0x40553C1C),
        discStyle = DiscStyle.FRUIT,
        scoreText = Color(0xFF4A3A22),
        badScoreText = Color(0xFFB3261E),
        playedRing = Color(0xFFC2185B),
    )
}
