package app.offlineothello.ui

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.offlineothello.data.Appearance
import app.offlineothello.data.BoardTheme
import app.offlineothello.game.Disc
import app.offlineothello.ui.theme.AppBackground
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.OfflineOthelloTheme
import app.offlineothello.ui.theme.palette
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every board theme to `app/build/screens/board-theme-*.png`: its score chip icons on the
 * dark and light cards, a flip caught midway, and a settled board with every overlay.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h940dp-xxhdpi", sdk = [35])
class BoardThemesTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun everyThemeWithOverlaysAFlipAndIcons() {
        var theme by mutableStateOf(BoardTheme.entries.first())
        rule.setContent { Showcase(theme) }
        for (each in BoardTheme.entries) {
            theme = each
            rule.waitForIdle()
            saveScreen("board-theme-${each.name.lowercase().replace('_', '-')}", rule.onRoot().captureToImage().asAndroidBitmap())
        }
    }

    /** Fruit tells its kiwi and orange apart by color; every other theme keeps black far darker than white. */
    @Test
    fun blackStaysFarDarkerThanWhite() {
        var theme by mutableStateOf(BoardTheme.entries.first())
        rule.setContent {
            OfflineOthelloTheme {
                Row(Modifier.background(AppBackground).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiscIcon(Disc.BLACK, theme.palette(), Modifier.size(48.dp).testTag("icon_black"))
                    DiscIcon(Disc.WHITE, theme.palette(), Modifier.size(48.dp).testTag("icon_white"))
                }
            }
        }
        for (each in BoardTheme.entries.filter { it != BoardTheme.FRUIT }) {
            theme = each
            rule.waitForIdle()
            val black = measureDisc(rule.onNodeWithTag("icon_black").captureToImage().asAndroidBitmap(), each.palette().blackDisc)
            val white = measureDisc(rule.onNodeWithTag("icon_white").captureToImage().asAndroidBitmap(), each.palette().whiteDisc)
            val gap = white.luminance - black.luminance
            assertTrue("$each luminance gap $gap (${black.luminance} to ${white.luminance})", gap >= MIN_LUMINANCE_GAP)
        }
    }

    @Composable
    private fun Showcase(theme: BoardTheme) {
        val palette = theme.palette()
        OfflineOthelloTheme {
            Column(
                Modifier.fillMaxSize().background(AppBackground).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chips(palette)
                    OfflineOthelloTheme(Appearance.LIGHT) { Chips(palette) }
                }
                Text(theme.label, style = MaterialTheme.typography.labelLarge)
                Box(Modifier.size(BOARD_SIDE)) { FlipScene(palette) }
                Box(Modifier.size(BOARD_SIDE)) { OverlayScene(palette, scores = true) }
            }
        }
    }

    @Composable
    private fun Chips(palette: BoardPalette) {
        Row(
            Modifier
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (size in listOf(24.dp, 48.dp)) {
                DiscIcon(Disc.BLACK, palette, Modifier.size(size))
                DiscIcon(Disc.WHITE, palette, Modifier.size(size))
            }
        }
    }

    private companion object {
        val BOARD_SIDE = 360.dp
        const val MIN_LUMINANCE_GAP = 0.45f
    }
}
