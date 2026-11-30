package app.offlineothello.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import app.offlineothello.data.Appearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun plainTextIsReadableOnTheBackground() {
        var textColor = Color.Unspecified
        rule.setContent { OfflineOthelloTheme { textColor = LocalContentColor.current } }
        rule.waitForIdle()
        assertTrue("Text luminance ${textColor.luminance()}", textColor.luminance() > 0.5f)
        assertTrue(AppBackground.luminance() < 0.05f)
    }

    @Test
    fun theLightThemeKeepsTextAndAccentsReadable() {
        var scheme: ColorScheme? = null
        var textColor = Color.Unspecified
        rule.setContent {
            OfflineOthelloTheme(Appearance.LIGHT) {
                scheme = MaterialTheme.colorScheme
                textColor = LocalContentColor.current
            }
        }
        rule.waitForIdle()
        val colors = scheme!!
        assertEquals(colors.onSurface, textColor)
        assertTrue(colors.background.luminance() > 0.85f)
        // WCAG AA asks for 4.5:1 for body text; the accent is used for button and link text.
        for ((name, pair) in mapOf(
            "text" to (colors.onSurface to colors.background),
            "secondary text" to (colors.onSurfaceVariant to colors.background),
            "accent" to (colors.primary to colors.background),
            "accent on a card" to (colors.primary to colors.surface),
            "button text" to (colors.onPrimary to colors.primary),
        )) {
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$name contrast $ratio", ratio >= 4.5f)
        }
    }

    @Test
    fun newPlayersGetARandomColorSoTheyMoveFirstHalfTheTime() {
        assertEquals(app.offlineothello.data.PlayAs.RANDOM, app.offlineothello.data.Settings().playAs)
    }

    @Test
    fun theDarkThemeIsStillTheDefault() {
        assertEquals(Appearance.DARK, app.offlineothello.data.Settings().appearance)
        assertEquals(AppBackground, Appearance.DARK.colors().background)
    }

    private fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
