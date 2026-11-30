package app.offlineothello.ui

import android.graphics.Bitmap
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
import androidx.compose.runtime.CompositionLocalProvider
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
import app.offlineothello.ui.theme.DiscStyle
import app.offlineothello.ui.theme.OfflineOthelloTheme
import app.offlineothello.ui.theme.palette
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws each holiday's discs to `app/build/screens`, on boards caught mid-flip with every overlay
 * and as score chip icons, and checks from the pixels that black and white stay obvious.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h940dp-xxhdpi", sdk = [35])
class HolidayDiscsTest {

    @get:Rule
    val rule = createComposeRule()

    private val palette = BoardTheme.DEEP_TIDE.palette()

    @Test
    fun everyHolidayOnBoardsAndChips() {
        var holiday by mutableStateOf(Holiday.entries.first())
        rule.setContent { CompositionLocalProvider(LocalHoliday provides holiday) { Showcase(holiday) } }
        for (each in Holiday.entries) {
            holiday = each
            rule.waitForIdle()
            saveScreen("holiday-${slug(each)}", rule.onRoot().captureToImage().asAndroidBitmap())
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h1000dp-xxhdpi")
    fun chipSheets() {
        val sheets = Holiday.entries.chunked(SHEET_ROWS)
        var sheet by mutableStateOf(0)
        rule.setContent { ChipSheet(sheets[sheet]) }
        for (index in sheets.indices) {
            sheet = index
            rule.waitForIdle()
            saveScreen("holiday-chips-${index + 1}", rule.onRoot().captureToImage().asAndroidBitmap())
        }
    }

    /** Most of each disc keeps its own color, all of the ring near its edge does, and black stays far darker than white. */
    @Test
    fun decoratedDiscsStayClearlyBlackOrWhite() {
        var holiday by mutableStateOf(Holiday.entries.first())
        var theme by mutableStateOf(BoardTheme.DEEP_TIDE)
        rule.setContent { CompositionLocalProvider(LocalHoliday provides holiday) { IconPair(theme.palette()) } }
        for (flat in BoardTheme.entries.filter { it.palette().discStyle == DiscStyle.FLAT }) {
            for (each in Holiday.entries) {
                theme = flat
                holiday = each
                rule.waitForIdle()
                val black = measureDisc(capture("icon_black"), flat.palette().blackDisc)
                val white = measureDisc(capture("icon_white"), flat.palette().whiteDisc)
                val name = "$flat $each"
                for ((side, pixels) in listOf("black" to black, "white" to white)) {
                    assertTrue("$name $side keeps ${pixels.baseShare} of its color", pixels.baseShare >= MIN_BASE_SHARE)
                    assertTrue("$name $side edge keeps ${pixels.edgeShare} of its color", pixels.edgeShare >= MIN_EDGE_SHARE)
                }
                val gap = white.luminance - black.luminance
                assertTrue("$name luminance gap $gap (${black.luminance} to ${white.luminance})", gap >= MIN_LUMINANCE_GAP)
            }
        }
    }

    /** Themes with their own disc art are drawn the same on every holiday, while flat discs change. */
    @Test
    fun onlyFlatDiscsAreDecorated() {
        var holiday by mutableStateOf<Holiday?>(null)
        var theme by mutableStateOf(BoardTheme.DEEP_TIDE)
        rule.setContent { CompositionLocalProvider(LocalHoliday provides holiday) { IconPair(theme.palette()) } }
        for (each in BoardTheme.entries) {
            theme = each
            holiday = null
            rule.waitForIdle()
            val plain = capture("icon_black") to capture("icon_white")
            holiday = Holiday.HALLOWEEN
            rule.waitForIdle()
            val decorated = !plain.first.sameAs(capture("icon_black")) && !plain.second.sameAs(capture("icon_white"))
            if (each.palette().discStyle == DiscStyle.FLAT) {
                assertTrue("$each discs are decorated", decorated)
            } else {
                assertFalse("$each discs keep their own art", decorated)
                for (other in Holiday.entries) {
                    holiday = other
                    rule.waitForIdle()
                    assertTrue("$each black on $other", plain.first.sameAs(capture("icon_black")))
                    assertTrue("$each white on $other", plain.second.sameAs(capture("icon_white")))
                }
            }
        }
    }

    private fun capture(tag: String): Bitmap = rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()

    private fun slug(holiday: Holiday) = holiday.name.lowercase().replace('_', '-')

    @Composable
    private fun IconPair(palette: BoardPalette) {
        OfflineOthelloTheme {
            Row(Modifier.background(AppBackground).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiscIcon(Disc.BLACK, palette, Modifier.size(48.dp).testTag("icon_black"))
                DiscIcon(Disc.WHITE, palette, Modifier.size(48.dp).testTag("icon_white"))
            }
        }
    }

    /** Chips on the dark and light cards, a board caught mid-flip and a settled board with every overlay. */
    @Composable
    private fun Showcase(holiday: Holiday) {
        OfflineOthelloTheme {
            Column(
                Modifier.fillMaxSize().background(AppBackground).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chips()
                    OfflineOthelloTheme(Appearance.LIGHT) { Chips() }
                }
                Text("${holiday.label}: ${holiday.greeting}", style = MaterialTheme.typography.labelLarge)
                Box(Modifier.size(BOARD_SIDE)) { FlipScene(palette) }
                Box(Modifier.size(BOARD_SIDE)) { OverlayScene(palette, scores = false) }
            }
        }
    }

    @Composable
    private fun Chips() {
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

    @Composable
    private fun ChipSheet(holidays: List<Holiday>) {
        OfflineOthelloTheme {
            Column(
                Modifier.fillMaxSize().background(AppBackground).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (holiday in holidays) {
                    Text(holiday.label, style = MaterialTheme.typography.labelMedium)
                    CompositionLocalProvider(LocalHoliday provides holiday) {
                        Row(
                            Modifier
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                                .padding(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (size in listOf(24.dp, 48.dp, 96.dp)) {
                                DiscIcon(Disc.BLACK, palette, Modifier.size(size))
                                DiscIcon(Disc.WHITE, palette, Modifier.size(size))
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        val BOARD_SIDE = 360.dp
        const val SHEET_ROWS = 7
        const val MIN_BASE_SHARE = 0.6f
        const val MIN_EDGE_SHARE = 0.97f
        const val MIN_LUMINANCE_GAP = 0.5f
    }
}
