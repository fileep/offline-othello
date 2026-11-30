package app.offlineothello.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.PlayAs
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameExport
import app.offlineothello.game.GameMode
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.Squares
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class ExportGamesTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var viewModel: AppViewModel

    // Every square black except an empty a1 and a white b1, so Black's a1 ends the game.
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("export-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        viewModel = AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
    }

    @Test
    fun theFileHasAHeaderAndOneRowPerGameWithTheStartOnlyWhenUnusual() {
        val opening = SavedGame(Game(Position.START).play(37).play(43), Disc.BLACK, Difficulties.DEFAULT_STOP, true)
        val custom = SavedGame(Game(nearlyOver).play(0), Disc.WHITE, Difficulties.MAX_STOP, true)
        val twoPlayer = SavedGame(Game(Position.START).play(37), Disc.BLACK, Difficulties.DEFAULT_STOP, true, GameMode.TWO_PLAYER)
        val games = listOf(
            ArchivedGame(2 * 86_400_000L, resigned = true, saved = opening, favorite = true),
            ArchivedGame(86_400_000L, resigned = false, saved = custom),
            ArchivedGame(0L, resigned = false, saved = twoPlayer),
        )
        val csv = GameExport.csv(games, ZoneOffset.UTC)
        assertTrue("rows end in CRLF", csv.endsWith("\r\n") && csv.count { it == '\n' } == csv.split("\r\n").size - 1)
        val rows = csv.removeSuffix("\r\n").split("\r\n").map { it.split(",") }
        assertEquals(listOf("Date", "Black", "White", "Black discs", "White discs", "Result", "Moves", "Start position"), rows[0])
        assertEquals(4, rows.size)
        assertTrue("every row has every column", rows.all { it.size == 8 })

        val engine = { stop: Int -> Difficulties.forStop(stop).let { "Engine level ${it.stop} (${it.name})" } }
        // Favorites and the rest of the app's own details are left out.
        assertEquals(listOf("1970-01-03", "You", engine(Difficulties.DEFAULT_STOP), "3", "3", "Black resigned", "f5d6", ""), rows[1])
        val start = "8 " + "-O" + "*".repeat(62) + " *"
        assertEquals(listOf("1970-01-02", engine(Difficulties.MAX_STOP), "You", "64", "0", "Black won", "a1", start), rows[2])
        assertEquals(listOf("1970-01-01", "Player 1", "Player 2", "4", "1", "Black won", "f5", ""), rows[3])
        assertEquals("othello-games-2026-11-09.csv", GameExport.fileName(LocalDate.of(2026, 11, 9)))
        assertEquals("text/csv", GameExport.MIME_TYPE)
    }

    @Test
    fun fieldsAreQuotedOnlyWhenTheyNeedIt() {
        assertEquals("f5d6", GameExport.field("f5d6"))
        assertEquals("\"Black, then White\"", GameExport.field("Black, then White"))
        assertEquals("\"A \"\"quoted\"\" name\"", GameExport.field("A \"quoted\" name"))
        assertEquals("\"two\nlines\"", GameExport.field("two\nlines"))
        assertEquals("", GameExport.field(""))
    }

    @Test
    fun theStartingBoardIsWrittenTheWayGgfWritesIt() {
        assertEquals("8 " + "-".repeat(27) + "O*" + "-".repeat(6) + "*O" + "-".repeat(27) + " *", GameExport.ggfBoard(Position.START))
        val whiteToMove = Position(Position.START.black, Position.START.white, Disc.WHITE)
        assertTrue(GameExport.ggfBoard(whiteToMove).endsWith(" O"))
    }

    @Test
    fun exportAsksWhereToSaveAndWritesEveryGame() {
        repeat(2) {
            viewModel.startFromPosition(nearlyOver, Disc.BLACK)
            viewModel.onCellTapped(0)
            viewModel.exitToMenu()
        }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_past_games").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("export_games").performScrollTo().performClick()
        rule.waitForIdle()

        val request = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("text/csv", request.intent.type)
        assertEquals(GameExport.fileName(LocalDate.now()), request.intent.getStringExtra(Intent.EXTRA_TITLE))

        val file = File.createTempFile("export", ".csv")
        shadowOf(rule.activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
        rule.waitUntil(5_000L) { file.length() > 0L }
        val rows = file.readText().lines().filter { it.isNotEmpty() }
        assertEquals(GameExport.COLUMNS.joinToString(","), rows.first())
        assertEquals(listOf("a1", "a1"), rows.drop(1).map { it.split(",")[6] })
        rule.waitForIdle()
        rule.onNodeWithTag("export_note").assertTextEquals("Saved 2 games.")
    }
}
