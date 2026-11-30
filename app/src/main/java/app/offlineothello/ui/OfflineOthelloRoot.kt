package app.offlineothello.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.offlineothello.data.Appearance
import app.offlineothello.ui.theme.OfflineOthelloTheme

@Composable
fun OfflineOthelloRoot(viewModel: AppViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    SystemBarIcons(light = settings.appearance == Appearance.LIGHT)

    // Looked up again whenever the state changes, as every move does, so a holiday starts without a restart.
    val holiday = if (settings.holidayDiscs) viewModel.holidayToday() else null

    OfflineOthelloTheme(settings.appearance) {
        CompositionLocalProvider(LocalHoliday provides holiday) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                when (val current = state) {
                    is AppState.OutOfGame -> MenuHost(current.screen, settings, viewModel)
                    is AppState.InGame -> GameScreen(current.session, settings, viewModel)
                    is AppState.InReview -> ReviewScreen(current.review, settings, viewModel, current.moveScores[current.review.cursor])
                    is AppState.InPuzzles -> PuzzleScreen(current.puzzles, settings, viewModel)
                    is AppState.InTutorial -> TutorialScreen(current.tutorial, settings, viewModel)
                }
            }
        }
    }
}

/** Dark status and navigation bar icons on the light background, light ones on the dark. */
@Composable
private fun SystemBarIcons(light: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}
