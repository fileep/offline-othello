package app.offlineothello.ui

import app.offlineothello.data.PlayAs
import app.offlineothello.data.AnimationSpeed
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.R
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchStatus
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws each screen and the store graphics to `app/build/screens`, so they can be looked at
 * without a device. The screen shape is the tallest Google Play takes for screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xxhdpi", sdk = [35])
class ScreenRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val engine = FakeEngine()
    private lateinit var viewModel: AppViewModel

    private val session: GameSession
        get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("render-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(Settings(playAs = PlayAs.BLACK, holidayDiscs = false, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT))
        viewModel = AppViewModel(
            engine = engine,
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
    }

    private fun render(name: String) {
        rule.waitForIdle()
        // Google Play rejects screenshots that have an alpha channel.
        val image = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        image.setHasAlpha(false)
        save(name, image)
    }

    private fun save(name: String, image: Bitmap) {
        val directory = File("build/screens").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun playMoves(count: Int) {
        rule.runOnIdle { viewModel.startNewGame() }
        repeat(count) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
    }

    @Test
    fun launcherIcon() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icon = context.getDrawable(R.mipmap.ic_launcher)!!
        val image = Bitmap.createBitmap(ICON_PIXELS, ICON_PIXELS, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, ICON_PIXELS, ICON_PIXELS)
        icon.draw(Canvas(image))
        save("launcher-icon", image)
    }

    @Test
    fun storeIcon() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val image = Bitmap.createBitmap(STORE_ICON_PIXELS, STORE_ICON_PIXELS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        // A launcher only shows the middle two thirds of an adaptive icon, and Play rounds the square itself.
        canvas.scale(1.5f, 1.5f, STORE_ICON_PIXELS / 2f, STORE_ICON_PIXELS / 2f)
        for (layer in listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
            context.getDrawable(layer)!!.apply {
                setBounds(0, 0, STORE_ICON_PIXELS, STORE_ICON_PIXELS)
                draw(canvas)
            }
        }
        save("store-icon", image)
    }

    @Test
    fun featureGraphic() {
        val image = Bitmap.createBitmap(FEATURE_WIDTH, FEATURE_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(BOARD)

        val line = fill(GRID).apply { strokeWidth = 4f }
        for (x in 0..FEATURE_WIDTH step CELL) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), FEATURE_HEIGHT.toFloat(), line)
        for (y in -6..FEATURE_HEIGHT step CELL) canvas.drawLine(0f, y.toFloat(), FEATURE_WIDTH.toFloat(), y.toFloat(), line)

        val disc = RectF(DISC_X - DISC_RADIUS, DISC_Y - DISC_RADIUS, DISC_X + DISC_RADIUS, DISC_Y + DISC_RADIUS)
        canvas.drawArc(disc, 90f, 180f, true, fill(BLACK_DISC))
        canvas.drawArc(disc, -90f, 180f, true, fill(WHITE_DISC))

        val arrow = fill(ACCENT)
        val swing = arrow.apply { style = Paint.Style.STROKE; strokeWidth = 23f; strokeCap = Paint.Cap.ROUND }
        val arc = RectF(DISC_X - ARC_RADIUS, ARC_Y - ARC_RADIUS, DISC_X + ARC_RADIUS, ARC_Y + ARC_RADIUS)
        canvas.drawArc(arc, -131.8f, 83.6f, false, swing)
        val head = Path().apply {
            moveTo(949.5f, 68f)
            lineTo(933.25f, 133f)
            lineTo(884.5f, 87.5f)
            close()
        }
        canvas.drawPath(head, fill(ACCENT))

        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Offline", 64f, 200f, fill(TEXT).apply { textSize = 104f; typeface = bold })
        canvas.drawText("Othello", 64f, 300f, fill(ACCENT).apply { textSize = 104f; typeface = bold })
        canvas.drawText("30 levels. No internet, no ads.", 64f, 370f, fill(TEXT).apply { textSize = 36f })

        image.setHasAlpha(false)
        save("feature-graphic", image)
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    @Test
    fun mainMenu() = render("main-menu")

    @Test
    fun newGame() {
        rule.runOnIdle { viewModel.startNewGame() }
        render("board-start")
    }

    @Test
    fun midGame() {
        playMoves(8)
        render("board-midgame")
    }

    @Test
    fun walnutAndDuskBoards() {
        playMoves(8)
        rule.runOnIdle { viewModel.updateSettings { it.copy(boardTheme = BoardTheme.WALNUT) } }
        render("board-walnut")
        rule.runOnIdle { viewModel.updateSettings { it.copy(boardTheme = BoardTheme.DUSK) } }
        render("board-dusk")
    }

    @Test
    fun blunderCard() {
        engine.review = { _, _ -> MoveReview(Squares.of(2, 3), 4, -5) }
        rule.runOnIdle { viewModel.updateSettings { it.copy(learningMode = true) } }
        rule.runOnIdle { viewModel.startFromPosition(Position.START.play(19).play(18), Disc.BLACK) }
        rule.onNodeWithTag("cell_b3").performClick()
        rule.waitForIdle()
        render("blunder")
        // The card's Take back is the one way back while it is up, so Undo below waits.
        rule.onNodeWithTag("undo_button").assertIsNotEnabled()
        rule.onNodeWithTag("show_better_move").performClick()
        render("blunder-better-move")
        rule.onNodeWithTag("keep_blunder").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("undo_button").assertIsEnabled()
    }

    private fun demoStatus(depth: Int, confidence: Int, empties: Int, running: Boolean) = SearchStatus(
        running = running,
        depth = depth,
        confidence = confidence,
        score = 6,
        move = Squares.of(2, 3),
        nodes = 2_431_000L,
        timeMs = 1_240L,
        empties = empties,
        threads = 2,
        hashBits = 22,
        targetDepth = maxOf(depth, 18),
        targetConfidence = 87,
        line = listOf(Squares.of(2, 3), Squares.of(4, 2), Squares.of(5, 5), Squares.of(2, 5), Squares.of(6, 3), Squares.PASS, Squares.of(1, 4), Squares.of(5, 1), Squares.of(3, 1)),
    )

    @Test
    fun moveScores() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, 8 - 5 * index) }
        }
        rule.runOnIdle { viewModel.updateSettings { it.copy(showMoveScores = true) } }
        playMoves(8)
        render("move-scores")
    }

    @Test
    fun engineDiagnostics() {
        engine.status = demoStatus(depth = 16, confidence = 87, empties = 44, running = false)
        rule.runOnIdle { viewModel.updateSettings { it.copy(showDiagnostics = true, showMoveScores = true) } }
        playMoves(8)
        render("diagnostics-midgame")
    }

    @Test
    fun engineDiagnosticsWhileThinkingAndSolving() {
        engine.status = demoStatus(depth = 16, confidence = 100, empties = 16, running = true)
        rule.runOnIdle { viewModel.updateSettings { it.copy(showDiagnostics = true) } }
        rule.runOnIdle { viewModel.startNewGame() }
        engine.gate = CompletableDeferred()
        rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
        render("diagnostics-exact")
    }

    private fun playToTheEnd() {
        rule.runOnIdle { viewModel.startNewGame() }
        var guard = 0
        while (session.phase != Phase.GAME_OVER && guard++ < 70) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
    }

    @Test
    fun gameReview() {
        var index = 0
        val pattern = listOf(4 to 4, 2 to 0, 6 to -4, -2 to -2, -6 to -9, 3 to 3, 10 to 6, 8 to 8)
        engine.review = { position, square ->
            val (best, played) = pattern[index++ % pattern.size]
            MoveReview(position.legalSquares().first { it != square || position.legalSquares().size == 1 }, best, played)
        }
        playToTheEnd()
        rule.onNodeWithTag("review_game_button").performClick()
        rule.runOnIdle { viewModel.reviewSeek((viewModel.state.value as AppState.InReview).review.nextError() ?: 0) }
        render("game-review")
    }

    @Test
    fun puzzles() {
        // One move wins and the rest lose, as the daily puzzle the screen opens on needs.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 12 else -2 - 6 * index) }
        }
        rule.runOnIdle { viewModel.openPuzzles() }
        render("puzzle")
        val state = { (viewModel.state.value as AppState.InPuzzles).puzzles }
        rule.runOnIdle { viewModel.onPuzzleTapped(state().puzzle!!.moves.last().square) }
        render("puzzle-wrong")
        rule.runOnIdle { viewModel.revealPuzzle() }
        render("puzzle-answer")
    }

    @Test
    fun tutorialSteps() {
        rule.runOnIdle { viewModel.openTutorial() }
        render("tutorial-welcome")
        rule.runOnIdle { viewModel.tutorialNext() }
        render("tutorial-tap")
        rule.onNodeWithTag("tutorial_d3").performClick()
        render("tutorial-tapped")
        rule.runOnIdle {
            viewModel.tutorialNext()
            viewModel.tutorialTap(Squares.of(4, 4))
            viewModel.tutorialNext()
            viewModel.tutorialNext()
            viewModel.tutorialNext()
            viewModel.tutorialTap(Squares.of(7, 0))
            viewModel.tutorialNext()
        }
        render("tutorial-danger")
        rule.runOnIdle { viewModel.tutorialNext() }
        render("tutorial-mobility")
    }

    @Test
    fun evaluationBarAndAnalysisBoard() {
        engine.status = demoStatus(depth = 12, confidence = 73, empties = 46, running = false)
        rule.runOnIdle { viewModel.editorReset(); viewModel.editorStart() }
        repeat(6) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
        render("analysis-board")
    }

    @Test
    fun twoPlayerGame() {
        rule.runOnIdle { viewModel.updateSettings { it.copy(showEvalBar = true) } }
        rule.runOnIdle { viewModel.startTwoPlayerGame() }
        repeat(5) {
            rule.runOnIdle { viewModel.onCellTapped(session.game.position.legalSquares().last()) }
            rule.waitForIdle()
        }
        render("two-player")
    }

    @Test
    fun pastGamesAndAPastGameReviewed() {
        var index = 0
        val pattern = listOf(4 to 4, 2 to 0, 6 to -4, -2 to -2, -6 to -9, 3 to 3, 10 to 6, 8 to 8)
        engine.review = { position, square ->
            val (best, played) = pattern[index++ % pattern.size]
            MoveReview(position.legalSquares().first { it != square || position.legalSquares().size == 1 }, best, played)
        }
        playToTheEnd()
        rule.onNodeWithTag("result_menu_button").performClick()
        rule.runOnIdle { viewModel.openScreen(MenuScreen.PAST_GAMES) }
        render("past-games")
        rule.onNodeWithTag("past_game_0").performClick()
        rule.runOnIdle { viewModel.reviewSeek((viewModel.state.value as AppState.InReview).review.nextError() ?: 0) }
        render("past-game-review")
    }

    @Test
    fun resignConfirmation() {
        playMoves(2)
        rule.onNodeWithTag("menu_button").performClick()
        rule.onNodeWithTag("menu_resign").performScrollTo().performClick()
        render("resign-confirm")
        rule.onNodeWithTag("confirm_yes").performClick()
        render("resigned")
    }

    @Test
    fun gameMenu() {
        playMoves(2)
        rule.onNodeWithTag("menu_button").performClick()
        render("game-menu")
    }

    @Test
    fun resultAndStatistics() {
        // A close finish: black's only move is a1, which flips b1.
        val white = 0x3C7E1E0FC3E17802L
        val black = (white or Squares.bit(0)).inv()
        rule.runOnIdle { viewModel.startFromPosition(Position(black, white, Disc.BLACK), Disc.BLACK) }
        rule.onNodeWithTag("cell_a1").performClick()
        render("result")
        rule.runOnIdle { viewModel.exitToMenu() }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.STATISTICS) }
        render("statistics")
    }

    @Test
    fun settingsScreen() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        render("settings")
    }

    @Test
    fun editorScreen() {
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        render("editor")
    }

    private companion object {
        const val ICON_PIXELS = 432
        const val STORE_ICON_PIXELS = 512
        const val FEATURE_WIDTH = 1024
        const val FEATURE_HEIGHT = 500
        const val CELL = 128
        const val DISC_X = 800f
        const val DISC_Y = 250f
        const val DISC_RADIUS = 130f
        const val ARC_Y = 224.8f
        const val ARC_RADIUS = 175.5f
        const val BOARD = 0xFF1E4D5E.toInt()
        const val GRID = 0xFF2A6276.toInt()
        const val BLACK_DISC = 0xFF15181C.toInt()
        const val WHITE_DISC = 0xFFF2F4F6.toInt()
        const val ACCENT = 0xFF6CCFC4.toInt()
        const val TEXT = 0xFFE6EAEE.toInt()
    }
}
