package app.offlineothello

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.ui.AppState
import app.offlineothello.ui.AppViewModel
import app.offlineothello.ui.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.Duration
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Starts the real activity with its real view model and engine wrapper. The native library cannot
 * load on a computer, so this also exercises the path where the engine is unavailable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class AppLaunchTest {

    private val freshInstall = object : ExternalResource() {
        override fun before() {
            ApplicationProvider.getApplicationContext<Context>()
                .getSharedPreferences("offline_othello", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(freshInstall).around(compose)

    private val viewModel: AppViewModel
        get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    private fun inGame(): Boolean = viewModel.state.value is AppState.InGame

    private fun history(): Int = (viewModel.state.value as AppState.InGame).session.game.history.size

    /** Robolectric's clock only moves when told to, and the engine's reply waits a moment before it lands. */
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(20_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        condition()
    }

    @Test
    fun aFreshInstallOpensTheTutorialAndSkippingReachesTheMenu() {
        compose.onNodeWithTag("tutorial_title").assertIsDisplayed()
        compose.onNodeWithTag("tutorial_skip").performClick()
        compose.onNodeWithTag("main_title").assertIsDisplayed()
    }

    @Test
    fun withoutTheEngineTheGameStillPlaysAndSaysSo() {
        compose.onNodeWithTag("tutorial_skip").performClick()
        // A fresh install plays a random color, so pick Black to be the one to move first.
        compose.onNodeWithTag("play_as_black").performScrollTo().performClick()
        compose.onNodeWithTag("new_game").performScrollTo().performClick()
        compose.onNodeWithTag("cell_d3").performClick()
        waitFor { inGame() && history() == 2 }
        compose.onNodeWithTag("engine_warning").assertIsDisplayed()
    }

    @Test
    fun aGameSurvivesRotationBackgroundAndBack() {
        compose.onNodeWithTag("tutorial_skip").performClick()
        compose.onNodeWithTag("play_as_black").performScrollTo().performClick()
        compose.onNodeWithTag("new_game").performScrollTo().performClick()
        compose.onNodeWithTag("cell_d3").performClick()
        waitFor { inGame() && history() == 2 }

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertEquals(2, history())
        compose.onNodeWithTag("score_black").assertIsDisplayed()

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals(Phase.HUMAN_TURN, (viewModel.state.value as AppState.InGame).session.phase)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("continue_game").assertIsDisplayed()
        compose.onNodeWithTag("continue_game").performClick()
        waitFor { inGame() }
        assertEquals(2, history())
    }

    @Test
    fun theTutorialStaysDismissedAfterARestart() {
        compose.onNodeWithTag("tutorial_skip").performClick()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertTrue(viewModel.state.value is AppState.OutOfGame)
    }
}
