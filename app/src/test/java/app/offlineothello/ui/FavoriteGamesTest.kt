package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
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
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameCodec
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.Squares
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class FavoriteGamesTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel
    private var clock = 1_000L

    // Every square black except an empty a1 and a white b1, so Black's a1 ends the game.
    private val nearlyOver = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    private val review get() = (viewModel.state.value as AppState.InReview).review

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("favorites-test", Context.MODE_PRIVATE)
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
            now = { clock++ },
        )
    }

    private fun finishGame() {
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
    }

    @Test
    fun favoritesSurviveTheFiftyGameLimit() {
        val store = SavedGameStore(prefs)
        val saved = SavedGame(Game(nearlyOver).play(0), Disc.BLACK, 13, true)
        store.archive(ArchivedGame(1L, false, saved))
        store.setFavorite(1L, true)
        repeat(60) { store.archive(ArchivedGame(100L + it, false, saved)) }
        val kept = store.loadArchive()
        assertEquals(51, kept.size)
        assertTrue(kept.last().favorite)
        assertEquals(1L, kept.last().whenMs)

        store.setFavorite(1L, false)
        store.archive(ArchivedGame(500L, false, saved))
        assertTrue(store.loadArchive().none { it.whenMs == 1L })
    }

    @Test
    fun theFavoriteFlagIsSavedAndOlderArchivesStillLoad() {
        val saved = SavedGame(Game(nearlyOver).play(0), Disc.BLACK, 13, true)
        val starred = ArchivedGame(42L, resigned = false, saved = saved, favorite = true)
        assertEquals(starred, GameCodec.decodeArchived(GameCodec.encodeArchived(starred)))
        val older = GameCodec.encodeArchived(starred).substringBeforeLast("|")
        assertEquals(starred.copy(favorite = false), GameCodec.decodeArchived(older))
    }

    @Test
    fun aGameCanBeStarredFromPastGamesAndShownAlone() {
        finishGame()
        finishGame()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_past_games").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("favorite_1").assertIsOff().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("favorite_1").assertIsOn()
        assertEquals(listOf(false, true), viewModel.archive.value.map { it.favorite })

        rule.onNodeWithTag("past_filter_favorites").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("past_game_1").assertExists()
        rule.onNodeWithTag("past_game_0").assertDoesNotExist()

        rule.onNodeWithTag("favorite_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("favorites_empty").assertExists()
    }

    @Test
    fun theReviewCanStarTheGameItShows() {
        viewModel.startFromPosition(nearlyOver, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.reviewFinishedGame()
        val archivedAt = review.archivedAt
        assertEquals(viewModel.archive.value.first().whenMs, archivedAt)

        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("review_favorite").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.archive.value.first().favorite)

        viewModel.exitReview()
        viewModel.reviewArchived(0)
        assertEquals(archivedAt, review.archivedAt)
        rule.onNodeWithTag("review_favorite").assertIsOn()
    }
}
