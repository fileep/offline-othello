package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.data.LifetimeStats
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.PlayAs
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.PuzzleStats
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatLine
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.PastTheBank
import app.offlineothello.engine.PuzzleBank
import app.offlineothello.game.Disc
import app.offlineothello.game.Game
import app.offlineothello.game.GameMode
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class MenusAndStatisticsTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var prefs: SharedPreferences
    private lateinit var viewModel: AppViewModel

    // Every square black except an empty a1 and a white b1, so Black's a1 wins 64-0.
    private val wipeoutAhead = Position((Squares.bit(0) or Squares.bit(1)).inv(), Squares.bit(1), Disc.BLACK)

    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("menus-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(playAs = PlayAs.BLACK, tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = LEVEL),
        )
        viewModel = createViewModel()
    }

    private fun createViewModel() = AppViewModel(
        engine = FakeEngine(),
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(1),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        lifetimeStore = LifetimeStatsStore(prefs),
    )

    private fun winOnce() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
    }

    @Test
    fun everyCountedGameIsInTheTotalsButOnlyHardcoreOnesAreByLevel() {
        winOnce()
        assertEquals(1, viewModel.lifetime.value.wins)
        assertTrue(viewModel.stats.value.values.all { it == StatLine() })

        viewModel.updateSettings { it.copy(hardcore = true) }
        winOnce()
        viewModel.startNewGame()
        viewModel.resign()
        assertEquals(StatLine(wins = 1, losses = 1), viewModel.stats.value[LEVEL])
        assertEquals(3, viewModel.lifetime.value.games)
        assertEquals(2, viewModel.lifetime.value.wins)
        assertEquals(StatLine(wins = 1, losses = 1), StatsStore(prefs).load()[LEVEL])
    }

    @Test
    fun playAgainAfterTurningHardcoreOnCountsTheNextGame() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.setHardcoreForGame(true)
        viewModel.restart()
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        assertEquals(StatLine(wins = 1), viewModel.stats.value[LEVEL])
    }

    @Test
    fun aLevelChangedPartWayThroughAHardcoreGameKeepsItOutOfTheTable() {
        viewModel.updateSettings { it.copy(hardcore = true) }
        // Changed before the first move: the whole game is at the new level, so it counts there.
        viewModel.startNewGame()
        viewModel.changeDifficulty(LEVEL + 1)
        viewModel.resign()
        assertEquals(StatLine(losses = 1), viewModel.stats.value[LEVEL + 1])
        // Changed after a move: not one level throughout, so only the totals count it.
        viewModel.startNewGame()
        viewModel.onCellTapped(session.game.position.legalSquares().first())
        viewModel.changeDifficulty(LEVEL + 2)
        viewModel.resign()
        assertEquals(StatLine(), viewModel.stats.value[LEVEL + 2] ?: StatLine())
        assertEquals(2, viewModel.lifetime.value.losses)
    }

    @Test
    fun undoingAFinishedGameAndThenResigningFilesItOnce() {
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        assertEquals(1, viewModel.archive.value.size)
        viewModel.undo()
        assertNull(session.result)
        viewModel.resign()
        assertEquals(1, viewModel.archive.value.size)
        assertEquals(1, viewModel.lifetime.value.games)
    }

    @Test
    fun playAgainDrawsARandomColorAgain() {
        viewModel.updateSettings { it.copy(playAs = PlayAs.RANDOM) }
        viewModel.startNewGame()
        val colors = (1..12).map {
            viewModel.restart()
            session.human
        }
        assertEquals(setOf(Disc.BLACK, Disc.WHITE), colors.toSet())
    }

    @Test
    fun aKeptAnalysisGameCanBeFollowedByAnotherAfterPlayAgain() {
        viewModel.startPlayTest(wipeoutAhead)
        viewModel.onCellTapped(0)
        viewModel.saveAnalysisGame()
        assertTrue(session.analysisSaved)
        viewModel.restart()
        assertFalse(session.analysisSaved)
        viewModel.onCellTapped(0)
        viewModel.saveAnalysisGame()
        assertEquals(2, viewModel.archive.value.size)
    }

    @Test
    fun aGameOnlyCountsAsHardcoreWhenItWasHardcoreFromTheFirstMove() {
        // Switched on part-way through: the hints were there earlier, so the win is not a hardcore one.
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.setHardcoreForGame(true)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        // Switched off and back on: the same.
        viewModel.updateSettings { it.copy(hardcore = true) }
        viewModel.startFromPosition(wipeoutAhead, Disc.BLACK)
        viewModel.setHardcoreForGame(false)
        viewModel.setHardcoreForGame(true)
        assertTrue(session.hardcore)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        assertTrue(viewModel.stats.value.values.all { it == StatLine() })
        assertEquals(2, viewModel.lifetime.value.wins)

        // Hardcore throughout, and through a save and continue. Black's a1 leaves White to pass, then a8 wins 64-0.
        val twoMovesAhead = Position(
            (Squares.bit(0) or Squares.bit(1) or Squares.bit(56) or Squares.bit(57)).inv(),
            Squares.bit(1) or Squares.bit(57),
            Disc.BLACK,
        )
        viewModel.startFromPosition(twoMovesAhead, Disc.BLACK)
        viewModel.onCellTapped(0)
        viewModel.exitToMenu()
        viewModel = createViewModel()
        viewModel.continueSavedGame()
        viewModel.onCellTapped(56)
        assertEquals(StatLine(wins = 1), viewModel.stats.value[LEVEL])
    }

    @Test
    fun resultsFromBeforeTheUpdateFoldIntoTheTotalsOnce() {
        // 1.0 kept results only per level. One game was then played on 1.1, which counted it in both.
        prefs.edit()
            .putInt("stats_wins_46", 3)
            .putInt("stats_wins_12", 1)
            .putInt("stats_losses_80", 2)
            .putInt("stats_draws_5", 1)
            .putInt("lifetime_games", 1)
            .putInt("lifetime_wins", 1)
            .putLong("lifetime_discs_flipped", 9L)
            .commit()
        val loaded = LifetimeStatsStore(prefs).load()
        assertEquals(LifetimeStats(games = 7, wins = 4, losses = 2, draws = 1, discsFlipped = 9L), loaded)
        assertFalse(prefs.all.keys.any { it.startsWith("stats_") })
        assertEquals(loaded, LifetimeStatsStore(prefs).load())
        // The by-level record is hardcore only, so it starts empty.
        assertTrue(StatsStore(prefs).load().values.all { it == StatLine() })
    }

    @Test
    fun everySectionOfTheStatisticsShowsBeforeTheFirstGame() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_statistics").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("stats_record").assertIsDisplayed()
        rule.onNodeWithTag("record_wins").assertTextEquals("0")
        rule.onNodeWithTag("record_games").assertTextEquals("0 games · 0% won")
        rule.onNodeWithTag("lifetime_stats").performScrollTo()
        rule.onNodeWithTag("lifetime_flipped").assertTextEquals("0")
        rule.onNodeWithTag("lifetime_corners").assertTextEquals("0")
        rule.onNodeWithTag("puzzle_stats").performScrollTo()
        rule.onNodeWithTag("puzzles_solved").assertTextEquals("0")
        rule.onNodeWithTag("dailies_solved").assertTextEquals("0")
        rule.onNodeWithTag("puzzle_rating").assertTextEquals("${PuzzleStats.STARTING_RATING}")
        rule.onNodeWithTag("stats_hardcore").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Hardcore wins by level").assertExists()
        // The same table as after hardcore games, with a row of dashes for now.
        rule.onNodeWithTag("stats_header").assertExists()
        rule.onNodeWithTag("stats_empty").assertExists()
    }

    @Test
    fun theStatisticsCountPuzzlesSolvedAndDailyPuzzlesSolved() {
        val store = StatsStore(prefs)
        store.recordPuzzle(solved = true, puzzleRating = 1200)
        store.recordPuzzle(solved = true, puzzleRating = 1200)
        store.recordPuzzle(solved = false, puzzleRating = 1200)
        val today = LocalDate.of(2026, 11, 13).toEpochDay()
        val puzzle = checkNotNull(PuzzleBank.decode(PastTheBank.PUZZLE))
        store.saveDaily(DailyPuzzle(today - 1, puzzle, PuzzleAttempt.SOLVED), today)
        store.saveDaily(DailyPuzzle(today, puzzle, PuzzleAttempt.MISSED), today)
        viewModel = createViewModel()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.STATISTICS) }
        rule.waitForIdle()
        rule.onNodeWithTag("puzzle_stats").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("puzzles_solved").assertTextEquals("2")
        rule.onNodeWithTag("dailies_solved").assertTextEquals("1")
        rule.onNodeWithTag("puzzle_rating").assertTextEquals("${store.loadPuzzles().rating}")
        rule.onNodeWithTag("puzzle_best_streak").assertTextEquals("2")
    }

    @Test
    fun theStatisticsPutTheRecordFirstAndHardcoreLevelsLast() {
        winOnce()
        viewModel.updateSettings { it.copy(hardcore = true) }
        winOnce()
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.STATISTICS) }
        rule.waitForIdle()
        rule.onNodeWithTag("record_wins").assertTextEquals("2")
        rule.onNodeWithTag("record_losses").assertTextEquals("0")
        rule.onNodeWithTag("record_games").assertTextEquals("2 games · 100% won")
        rule.onNodeWithTag("lifetime_games").performScrollTo().assertTextEquals("2")
        rule.onNodeWithTag("stats_$LEVEL").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("stats_header").assertExists()
        rule.onNodeWithTag("stats_empty").assertDoesNotExist()
        val record = rule.onNodeWithTag("stats_record").getUnclippedBoundsInRoot()
        val lifetime = rule.onNodeWithTag("lifetime_stats").getUnclippedBoundsInRoot()
        val hardcore = rule.onNodeWithTag("stats_hardcore").getUnclippedBoundsInRoot()
        assertTrue(record.bottom <= lifetime.top && lifetime.bottom <= hardcore.top)
    }

    @Test
    fun lifetimeTotalsCountEdgesPassesAndTheMostFlippedInAGame() {
        // Black has d1 and a8-f8, White c1 and g8. Black's b1 leaves White no move, then h8 takes g8.
        val black = Squares.bit(3) or (56..61).fold(0L) { bits, square -> bits or Squares.bit(square) }
        val start = Position(black, Squares.bit(2) or Squares.bit(62), Disc.BLACK)
        val game = Game(start).play(Squares.of(1, 0)).pass().play(Squares.of(7, 7))
        assertTrue(game.position.isGameOver)
        val stats = LifetimeStats().plus(game, Disc.BLACK, Outcome.WIN)
        assertEquals(1, stats.edgesTaken)
        assertEquals(1, stats.cornersTaken)
        assertEquals(1, stats.passesForced)
        assertEquals(2, stats.mostFlippedInOneGame)
        assertEquals(1, stats.mostFlippedInOneMove)
        assertEquals(1, stats.wipeouts)
    }

    @Test
    fun otherGamesAddBothSidesMovesToTheTotalsButNothingToTheRecord() {
        // Black's d3, White's c3 and Black's c4 flip a disc each, none on an edge or a corner.
        val game = Game(Position.START).play(Squares.of(3, 2)).play(Squares.of(2, 2)).play(Squares.of(2, 3))
        val stats = LifetimeStats().plusOtherGame(game)
        assertEquals(1, stats.otherGames)
        assertEquals(1, stats.gamesPlayed)
        assertEquals(LifetimeStats().copy(otherGames = 1, movesPlayed = 3, discsFlipped = 3, mostFlippedInOneMove = 1, mostFlippedInOneGame = 2), stats)
        assertEquals(0, stats.winPercent)
    }

    @Test
    fun aFinishedAnalysisGameCanBeSavedToPastGamesAsBlackAgainstWhite() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle {
            viewModel.startPlayTest(wipeoutAhead)
            viewModel.onCellTapped(0)
        }
        rule.waitForIdle()
        // Nothing is kept or counted until it is saved.
        assertEquals(LifetimeStats(), viewModel.lifetime.value)
        assertTrue(viewModel.archive.value.isEmpty())
        rule.onNodeWithTag("save_analysis_game").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("analysis_saved").assertExists()
        rule.onNodeWithTag("save_analysis_game").assertDoesNotExist()

        val archived = viewModel.archive.value.single()
        assertEquals(GameMode.TWO_PLAYER, archived.saved.mode)
        assertEquals(wipeoutAhead, archived.saved.game.start)
        val totals = viewModel.lifetime.value
        assertEquals(1, totals.otherGames)
        assertEquals(1, totals.movesPlayed)
        assertEquals(0, totals.games + totals.wins + totals.losses + totals.draws + totals.wipeouts)
        // Saving again keeps the one game.
        rule.runOnIdle { viewModel.saveAnalysisGame() }
        assertEquals(1, viewModel.archive.value.size)
        assertEquals(1, viewModel.lifetime.value.otherGames)

        // Its review is a two-player one, naming Black and White rather than you and the engine.
        rule.runOnIdle { viewModel.reviewArchived(0) }
        rule.waitForIdle()
        assertEquals(GameMode.TWO_PLAYER, (viewModel.state.value as AppState.InReview).review.mode)
    }

    @Test
    fun aFinishedTwoPlayerGameCountsTowardTheTotalsButNotTheRecord() {
        viewModel.startTwoPlayerGame()
        var turns = 0
        while (session.result == null && turns++ < 200) {
            val legal = session.game.position.legalSquares()
            if (legal.isNotEmpty()) viewModel.onCellTapped(legal.first())
        }
        assertTrue(session.result != null)
        val totals = viewModel.lifetime.value
        assertEquals(1, totals.otherGames)
        assertEquals(session.game.history.count { !it.isPass }, totals.movesPlayed)
        assertEquals(0, totals.games + totals.wins + totals.losses + totals.draws)
    }

    @Test
    fun theTwoPlayerSwitchFadesTheEngineChoicesAndStartsATwoPlayerGame() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("difficulty_slider").assertIsEnabled()
        rule.onNodeWithTag("two_players").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.settings.value.twoPlayer)
        assertTrue(SettingsStore(prefs).load().twoPlayer)
        rule.onNodeWithTag("difficulty_slider").assertIsNotEnabled()
        rule.onNodeWithTag("difficulty_slider_up").assertIsNotEnabled()
        rule.onNodeWithTag("difficulty_slider_down").assertIsNotEnabled()
        rule.onNodeWithTag("play_as_white").assertIsNotEnabled()
        rule.onNodeWithTag("hardcore_mode").assertIsNotEnabled()

        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(GameMode.TWO_PLAYER, session.mode)

        rule.runOnIdle {
            viewModel.onCellTapped(session.game.position.legalSquares().first())
            viewModel.exitToMenu()
            viewModel.updateSettings { it.copy(twoPlayer = false) }
        }
        // The two-player game, a move in, was saved, so New game asks before replacing it.
        rule.onNodeWithTag("new_game").performScrollTo().performClick()
        rule.onNodeWithTag("confirm_yes").performClick()
        rule.waitForIdle()
        assertEquals(GameMode.VS_ENGINE, session.mode)
    }

    @Test
    fun theStartScreenLeavesLearningModeHelpAndAboutToSettings() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        for (gone in listOf("learning_mode", "open_how_to_play", "open_about_main")) {
            rule.onNodeWithTag(gone).assertDoesNotExist()
        }
        for (kept in listOf("open_puzzles", "open_editor", "open_past_games", "open_statistics", "open_settings")) {
            rule.onNodeWithTag(kept).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag("hardcore_mode").assertTextContains("No hints or undo")
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("setting_learning_mode").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("open_tutorial").performScrollTo().assertTextEquals("Replay tutorial")
        rule.onNodeWithTag("open_about").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun settingsDropPositionStatsAndTheColorsHeadingAndPutClassicGreenSecond() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        rule.waitForIdle()
        rule.onNodeWithTag("setting_position_stats").assertDoesNotExist()
        rule.onNodeWithText("App colors").assertDoesNotExist()
        rule.onNodeWithTag("appearance_light").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("setting_eval_bar").assertTextContains("Shows who is ahead on your turn")
        assertEquals(listOf(BoardTheme.DEEP_TIDE, BoardTheme.CLASSIC_GREEN), BoardTheme.entries.take(2))
        val classic = rule.onNodeWithTag("theme_classic_green").getUnclippedBoundsInRoot()
        val walnut = rule.onNodeWithTag("theme_walnut").getUnclippedBoundsInRoot()
        assertTrue(classic.right <= walnut.left)
    }

    @Test
    fun theHolidayDiscsSwitchOnlyShowsOnAHoliday() {
        var day = LocalDate.of(2026, 3, 3)
        viewModel = AppViewModel(
            engine = FakeEngine(),
            settingsStore = SettingsStore(prefs),
            savedGames = SavedGameStore(prefs),
            statsStore = StatsStore(prefs),
            random = Random(1),
            minAiDelayMs = 0L,
            passNoticeMs = 0L,
            today = { day.toEpochDay() },
        )
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        rule.onNodeWithTag("setting_animation_speed").performScrollTo()
        rule.onNodeWithTag("setting_holiday_discs").assertDoesNotExist()

        day = LocalDate.of(2026, 10, 31)
        rule.runOnIdle { viewModel.openScreen(MenuScreen.MAIN) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.SETTINGS) }
        rule.onNodeWithTag("setting_holiday_discs").performScrollTo().assertTextContains("Decorate the discs for Halloween")
        rule.onNodeWithTag("setting_holiday_discs").performClick()
        rule.waitForIdle()
        assertFalse(viewModel.settings.value.holidayDiscs)
        // Still there with the decorations off, so they can be turned back on.
        rule.onNodeWithTag("setting_holiday_discs").assertExists()
    }

    @Test
    fun continueGameSitsRightUnderNewGame() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle {
            viewModel.startNewGame()
            viewModel.onCellTapped(Position.START.legalSquares().first())
            viewModel.exitToMenu()
        }
        val newGame = rule.onNodeWithTag("new_game").performScrollTo().getUnclippedBoundsInRoot()
        val continueGame = rule.onNodeWithTag("continue_game").performScrollTo().getUnclippedBoundsInRoot()
        val puzzles = rule.onNodeWithTag("open_puzzles").performScrollTo().getUnclippedBoundsInRoot()
        assertTrue(newGame.bottom <= continueGame.top && continueGame.bottom <= puzzles.top)
    }

    @Test
    fun hardcoreGreysOutInSettingsWhatItTurnsOffInAGame() {
        viewModel.updateSettings { it.copy(showMoveScores = true, showEvalBar = true, showDiagnostics = true, learningMode = true) }
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.onNodeWithTag("open_settings").performScrollTo().performClick()
        rule.waitForIdle()
        val assists = listOf("setting_learning_mode", "setting_move_scores", "setting_eval_bar", "setting_diagnostics")
        for (tag in assists) rule.onNodeWithTag(tag).performScrollTo().assertIsEnabled().assertIsOn()
        rule.onNodeWithTag("setting_hardcore").performScrollTo().performClick()
        rule.waitForIdle()
        for (tag in assists) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled().assertIsOff().assertTextContains("Off in hardcore mode")
        }
        // The choices are kept, so turning hardcore off brings them back.
        rule.onNodeWithTag("setting_hardcore").performScrollTo().performClick()
        rule.waitForIdle()
        for (tag in assists) rule.onNodeWithTag(tag).performScrollTo().assertIsEnabled().assertIsOn()
    }

    @Test
    fun theEditorWarnsOnlyWhenTheChosenSideMustPass() {
        assertNull(editorWarning(EditorState()))
        // White to move here has no move, but Black does.
        val passing = EditorState(black = wipeoutAhead.black, white = wipeoutAhead.white, sideToMove = Disc.WHITE)
        assertEquals("White has no legal move here, so Black moves first.", editorWarning(passing))
        // Neither side can move: Start explains that instead.
        assertNull(editorWarning(EditorState(black = -1L, white = 0L)))
    }

    @Test
    fun aboutShowsTheReleaseDateBesideTheVersion() {
        assertEquals("Version 1.1 · released 10 November 2026", versionLine("1.1", LocalDate.of(2026, 11, 10), Locale.UK))
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.ABOUT) }
        rule.waitForIdle()
        rule.onNodeWithTag("about_version").performScrollTo().assertTextContains("· released", substring = true)
    }

    /** Pixel 10 Pro: 427 by 952 dp, less the status bar and three-button navigation. */
    @Test
    @Config(qualifiers = "w427dp-h852dp-xxhdpi")
    fun setUpPositionFitsOnAPixelScreenWithoutScrolling() {
        rule.setContent { OfflineOthelloRoot(viewModel) }
        rule.runOnIdle { viewModel.openScreen(MenuScreen.EDITOR) }
        rule.waitForIdle()
        val reset = rule.onNodeWithTag("editor_reset").assertTextEquals("Reset").getUnclippedBoundsInRoot()
        val photo = rule.onNodeWithTag("photo_open").getUnclippedBoundsInRoot()
        assertEquals(reset.top, photo.top)
        assertTrue(reset.right <= photo.left)
        // The last control above the pinned Start button ends above it, so nothing is scrolled out of view.
        val side = rule.onNodeWithTag("side_white").getUnclippedBoundsInRoot()
        val start = rule.onNodeWithTag("editor_start").getUnclippedBoundsInRoot()
        assertTrue("side row ends at ${side.bottom}, Start begins at ${start.top}", side.bottom <= start.top)
        assertTrue(start.bottom <= rule.onRoot().getUnclippedBoundsInRoot().bottom)
        rule.onNodeWithTag("editor_warning").assertDoesNotExist()
    }

    private companion object {
        const val LEVEL = 12
    }
}
