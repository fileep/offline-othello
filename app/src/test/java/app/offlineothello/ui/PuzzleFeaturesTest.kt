package app.offlineothello.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.offlineothello.FakeEngine
import app.offlineothello.data.AnimationSpeed
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.data.PlayAs
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.PuzzleStats
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.PuzzleMaker
import app.offlineothello.engine.PuzzleTheme
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.Tier
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.GameMode
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Past daily puzzles, the kinds of puzzle and their themes, and playing a puzzle out, against the fake engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PuzzleFeaturesTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var engine: FakeEngine
    private lateinit var viewModel: AppViewModel
    private var day = 21_000L

    private val puzzles: PuzzleSession get() = (viewModel.state.value as AppState.InPuzzles).puzzles
    private val session: GameSession get() = (viewModel.state.value as AppState.InGame).session

    private fun createViewModel(): AppViewModel = AppViewModel(
        engine = engine,
        settingsStore = SettingsStore(prefs),
        savedGames = SavedGameStore(prefs),
        statsStore = StatsStore(prefs),
        random = Random(3),
        minAiDelayMs = 0L,
        passNoticeMs = 0L,
        today = { day },
        now = { 1_000L },
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("puzzle-features-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SettingsStore(prefs).save(
            Settings(tutorialSeen = true, animationSpeed = AnimationSpeed.INSTANT, difficultyStop = 13, playAs = PlayAs.BLACK),
        )
        engine = FakeEngine()
        // The lowest legal square wins by 10 and every other move loses, which suits every endgame level.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -2 * index) }
        }
        viewModel = createViewModel()
    }

    private fun openDaily() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
    }

    private fun stored(): List<DailyPuzzle> = StatsStore(prefs).loadDailies()

    // Past daily puzzles

    @Test
    fun pastDaysListEveryDayBackToTheFirstNewestFirstWithWhatHappened() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        viewModel.playDaily(day - 2)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        viewModel.playDaily(DailyPuzzle.FIRST_DAY)
        viewModel.openPastDailies()
        val days = puzzles.pastDays!!
        assertEquals((day downTo DailyPuzzle.FIRST_DAY).toList(), days.map { it.day })
        assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), days.last().day)
        assertEquals(PuzzleAttempt.SOLVED, days[0].attempt)
        assertNull(days[1].attempt)
        assertEquals(PuzzleAttempt.MISSED, days[2].attempt)
        // The very first day's puzzle, opened but not tried, is still kept a year and a half on.
        assertEquals(PuzzleAttempt.UNTRIED, days.last().attempt)
        viewModel.closePastDailies()
        assertNull(puzzles.pastDays)
    }

    @Test
    fun theWeekAboveTheDailyPuzzleShowsHowEachDayWent() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        viewModel.playDaily(day - 3)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        val week = viewModel.dailyWeek.value
        assertEquals((day downTo day - 6).toList(), week.map { it.day })
        assertEquals(PuzzleAttempt.SOLVED, week[0].attempt)
        assertEquals(PuzzleAttempt.MISSED, week[3].attempt)
        assertNull(week[6].attempt)
    }

    @Test
    fun daysAreNamedWithTheirYearAndWithoutTheirWeekday() {
        assertEquals("Nov 12, 2026", dayName(LocalDate.of(2026, 11, 12).toEpochDay(), Locale.US))
        assertEquals("Jan 1, 2026", dayName(DailyPuzzle.FIRST_DAY, Locale.US))
    }

    @Test
    fun aLapsedDailyStreakShowsAsNone() {
        val stats = PuzzleStats(dailyStreak = 4, dailySolvedDay = day - 1)
        assertEquals(4, stats.dailyStreakOn(day - 1))
        assertEquals(4, stats.dailyStreakOn(day))
        assertEquals(0, stats.dailyStreakOn(day + 1))
    }

    @Test
    fun aDayNeverOpenedIsBuiltFromItsDateAndKept() {
        viewModel.openPuzzles()
        viewModel.playDaily(day - 5)
        val puzzle = puzzles.puzzle!!
        assertEquals(day - 5, puzzles.day)
        assertEquals(PuzzleLevel.DAILY, puzzles.level)
        assertEquals(puzzle, stored().single { it.day == day - 5 }.puzzle)

        // Built again from nothing, the same date gives the same puzzle.
        prefs.edit().remove("daily_puzzles").commit()
        viewModel = createViewModel()
        viewModel.openPuzzles()
        viewModel.playDaily(day - 5)
        assertEquals(puzzle, puzzles.puzzle)
    }

    @Test
    fun solvingAPastDayRatesItButLeavesTheDailyStreakAlone() {
        openDaily()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
        val rating = viewModel.puzzleStats.value.rating

        viewModel.playDaily(day - 1)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertTrue(puzzles.solved)
        assertTrue(viewModel.puzzleStats.value.rating > rating)
        assertEquals(1, viewModel.puzzleStats.value.dailyStreak)
        assertEquals(day, viewModel.puzzleStats.value.dailySolvedDay)
        assertEquals(2, viewModel.puzzleStats.value.streak)
    }

    @Test
    fun aPastDayWonOnlyThenStillStartsNoStreak() {
        viewModel.openPuzzles()
        viewModel.playDaily(day - 1)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(0, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun aPastDayIsRatedOnceHoweverOftenItIsOpened() {
        viewModel.openPuzzles()
        viewModel.playDaily(day - 3)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        val stats = viewModel.puzzleStats.value
        viewModel.exitPuzzles()

        viewModel = createViewModel()
        viewModel.openPuzzles()
        viewModel.playDaily(day - 3)
        assertTrue(puzzles.solved)
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        assertEquals(stats, viewModel.puzzleStats.value)
    }

    @Test
    fun daysOutsideTheListCannotBeOpened() {
        viewModel.openPuzzles()
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        viewModel.playDaily(day + 1)
        viewModel.playDaily(DailyPuzzle.FIRST_DAY - 1)
        assertEquals(PuzzleLevel.MEDIUM, puzzles.level)
        assertNull(puzzles.day)
    }

    @Test
    fun storageKeepsEveryDayBackToTheFirst() {
        val store = StatsStore(prefs)
        val puzzle = Puzzle(Position.START, Position.START.legalSquares().mapIndexed { i, s -> RankedMove(s, if (i == 0) 4 else -4) })
        val first = DailyPuzzle.FIRST_DAY
        for (kept in listOf(day, day - 1, day - 400, first, first - 1, day + 1)) {
            store.saveDaily(DailyPuzzle(kept, puzzle), today = day)
        }
        // Nothing is kept from before the first daily puzzle, nor from after today.
        assertEquals(listOf(day, day - 1, day - 400, first), store.loadDailies().map { it.day })
    }

    @Test
    fun everythingAboutADayIsKept() {
        val store = StatsStore(prefs)
        val puzzle = Puzzle(
            Position.START,
            Position.START.legalSquares().mapIndexed { i, s -> RankedMove(s, if (i == 0) 8 else -6) },
            exact = false,
            theme = PuzzleTheme.QUIET,
        )
        val daily = DailyPuzzle(day - 4, puzzle, PuzzleAttempt.RECOVERED, -3)
        store.saveDaily(daily, today = day)
        assertEquals(daily, store.loadDaily(day - 4))
    }

    @Test
    fun theSingleDailyOfEarlierVersionsMovesIntoTheList() {
        // Black to move at the start: d3 wins in this made-up entry, and the stats say it was solved.
        val entry = "${day - 1};810000000;1008000000;BLACK;19:4,26:-2,37:-2,44:-2"
        prefs.edit()
            .putString("daily_puzzle", entry)
            .putLong("daily_solved_day", day - 1)
            .putLong("daily_attempt_day", day - 1)
            .putInt("daily_streak", 3)
            .commit()
        viewModel = createViewModel()
        viewModel.openPuzzles()
        viewModel.playDaily(day - 1)
        assertEquals(Position.START, puzzles.puzzle!!.position)
        assertEquals(PuzzleAttempt.SOLVED, puzzles.attempt)
        assertTrue(puzzles.solved)
        assertFalse(prefs.contains("daily_puzzle"))
        assertEquals(PuzzleAttempt.SOLVED, stored().single { it.day == day - 1 }.attempt)
        assertEquals(3, viewModel.puzzleStats.value.dailyStreak)
    }

    @Test
    fun anOldDailyMissedOnItsDayComesBackAsMissed() {
        prefs.edit()
            .putString("daily_puzzle", "$day;810000000;1008000000;BLACK;19:4,26:-2,37:-2,44:-2")
            .putLong("daily_attempt_day", day)
            .commit()
        viewModel = createViewModel()
        openDaily()
        assertEquals(PuzzleAttempt.MISSED, puzzles.attempt)
        assertNull(puzzles.guess)
    }

    @Test
    fun anOldDailyThatCannotBeWonIsBuiltAgain() {
        prefs.edit().putString("daily_puzzle", "$day;810000000;1008000000;BLACK;19:-4,26:-6,37:-6,44:-6").commit()
        viewModel = createViewModel()
        openDaily()
        assertTrue(puzzles.puzzle!!.winning.isNotEmpty())
        assertTrue(puzzles.puzzle!!.position != Position.START)
    }

    // Kinds of puzzle and themes

    /** A clear win for the lowest legal square and clear losses for the rest, which a deeper look confirms. */
    private fun clearEstimates() {
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 10 else -6 - index) }
        }
        engine.nearBest = { position -> listOf(RankedMove(position.legalSquares().first(), 10)) }
        engine.review = { position, _ -> MoveReview(position.legalSquares().first(), 12, -8) }
    }

    @Test
    fun midgameAndOpeningPuzzlesComeFromTheirStageAndAreCheckedDeeper() {
        clearEstimates()
        viewModel.openPuzzles()
        for (kind in listOf(PuzzleKind.MIDGAME, PuzzleKind.OPENING)) {
            viewModel.setPuzzleKind(kind)
            val level = PuzzleLevel.of(kind)
            assertEquals(level, puzzles.level)
            val puzzle = puzzles.puzzle!!
            assertFalse(puzzle.exact)
            assertTrue("${puzzle.empties} empties for $kind", puzzle.empties in level.empties)
            // The deeper search's scores replace the first two.
            assertEquals(12, puzzle.best.score)
            assertEquals(-8, puzzle.moves[1].score)
            assertEquals(1, puzzle.winning.size)
            assertTrue(puzzle.moves.drop(1).all { it.score <= level.clearLoss })
            assertTrue(engine.reviewRequests.last().level > engine.scoreRequests.last().level)
        }
    }

    @Test
    fun anEstimateTheDeeperSearchDoesNotConfirmIsDropped() {
        clearEstimates()
        engine.review = { position, _ -> MoveReview(position.legalSquares().last(), 12, -8) }
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        assertNull(puzzles.puzzle)
        assertTrue(puzzles.failed)
    }

    @Test
    fun anEstimateThatIsOnlyANarrowWinIsDropped() {
        clearEstimates()
        engine.review = { position, _ -> MoveReview(position.legalSquares().first(), 3, -8) }
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.OPENING)
        assertNull(puzzles.puzzle)
    }

    @Test
    fun anEstimatedPuzzleSaysItsScoresAreEstimates() {
        clearEstimates()
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        assertTrue(prompt(puzzles, puzzles.puzzle!!).endsWith("Find a move that keeps a clear lead."))
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        assertTrue(prompt(puzzles, puzzles.puzzle!!).contains("about"))
    }

    @Test
    fun unusualPuzzlesAlwaysHaveAThemeThatBreaksARuleOfThumbOrIsARareTactic() {
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.UNUSUAL)
        for (level in listOf(PuzzleLevel.UNUSUAL_EASY, PuzzleLevel.UNUSUAL, PuzzleLevel.UNUSUAL_HARD)) {
            viewModel.setPuzzleLevel(level)
            repeat(3) {
                val puzzle = puzzles.puzzle!!
                val theme = puzzle.theme!!
                assertTrue(puzzle.exact)
                assertTrue("${puzzle.empties} empties at $level", puzzle.empties in level.empties)
                assertTrue("$theme at $level", theme.unusual)
                assertTrue(PuzzleMaker.suits(level, puzzle.position, puzzle.moves))
                assertTrue(puzzle.winning.all { theme.fits(puzzle.position, it.square, it.score) })
                // Nothing names the theme until the puzzle is over.
                assertFalse(prompt(puzzles, puzzle).contains(theme.label))
                viewModel.nextPuzzle()
            }
        }
    }

    @Test
    fun everyKindComesInThreeDifficultiesAndEndgamesAlsoHaveTheDaily() {
        val labels = PuzzleKind.entries.associateWith { kind -> PuzzleLevel.entries.filter { it.kind == kind }.map { it.label } }
        assertEquals(listOf("Easy", "Medium", "Hard", "Daily"), labels[PuzzleKind.ENDGAME])
        for (kind in listOf(PuzzleKind.MIDGAME, PuzzleKind.OPENING, PuzzleKind.UNUSUAL)) {
            assertEquals(listOf("Easy", "Medium", "Hard"), labels[kind])
            assertEquals("Medium", PuzzleLevel.of(kind).label)
        }
        // Each kind's levels are the beginner's, the club player's and the expert's, and harder levels ask
        // for more moves that fail, fewer that win and, for an easy one, winning moves that stand out.
        for (kind in PuzzleKind.entries) {
            val (easy, medium, hard) = PuzzleLevel.entries.filter { it.kind == kind }
            assertEquals(listOf(Tier.EASY, Tier.MEDIUM, Tier.HARD), listOf(easy.tier, medium.tier, hard.tier))
            assertTrue(easy.maxWinning > medium.maxWinning && hard.maxWinning == 1)
            assertTrue(easy.minGap > 0)
            assertTrue(hard.minFailing > medium.minFailing)
        }
    }

    @Test
    fun theDailyPuzzleFavoursATheme() {
        openDaily()
        val puzzle = puzzles.puzzle!!
        assertNotNull(puzzle.theme)
        assertEquals(1, puzzle.winning.size)
        assertNull(puzzles.progress)
    }

    @Test
    fun progressIsReportedWhileAPuzzleIsBuilt() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.openPuzzles()
        assertTrue(puzzles.loading)
        assertNotNull(puzzles.progress)
        engine.gate = null
        gate.complete(Unit)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(puzzles.loading)
    }

    @Test
    fun forcedPassWedgeParitySqueezeAndCornerSquaresAreRecognised() {
        // Black a1 and white b1, b2: c1 leaves White without a move, c3 leaves White only b3.
        val passOrSqueeze = Position(Squares.bit(0), Squares.bit(1) or Squares.bit(9), Disc.BLACK)
        assertTrue(PuzzleTheme.FORCED_PASS.fits(passOrSqueeze, Squares.of(2, 0), 2))
        assertFalse(PuzzleTheme.FORCED_PASS.fits(passOrSqueeze, Squares.of(2, 2), 2))
        assertTrue(PuzzleTheme.SQUEEZE.fits(passOrSqueeze, Squares.of(2, 2), 2))
        assertFalse(PuzzleTheme.QUIET.fits(passOrSqueeze, Squares.of(2, 0), 2))

        // White c1 and e1 on the edge with d1 between: black d1, flipping d2 from d3, is a wedge.
        val wedge = Position(Squares.bit(19), Squares.bit(2) or Squares.bit(4) or Squares.bit(11), Disc.BLACK)
        assertTrue(PuzzleTheme.WEDGE.fits(wedge, Squares.of(3, 0), 2))

        // a1 with b1, a2 and b2 all filled is a lone hole.
        val hole = Position(Squares.bit(18), Squares.bit(1) or Squares.bit(8) or Squares.bit(9), Disc.BLACK)
        assertTrue(PuzzleTheme.PARITY.fits(hole, 0, 2))
        assertFalse(PuzzleTheme.PARITY.fits(Position.START, Squares.of(3, 2), 2))

        // Black b2 flips c3 from d4, and white e5 can then take a1 back down the diagonal.
        val gift = Position(Squares.bit(27), Squares.bit(18) or Squares.bit(36), Disc.BLACK)
        assertTrue(PuzzleTheme.X_SQUARE.fits(gift, 9, 2))
        assertFalse(PuzzleTheme.C_SQUARE.fits(gift, 9, 2))
        assertTrue(PuzzleTheme.CORNER_GIFT.fits(gift, 9, 2))
        assertFalse(PuzzleTheme.SAFE_CORNER.fits(gift, 9, 2))

        // Without e5, nothing of White's is left to reach a1 with.
        val safe = Position(Squares.bit(27), Squares.bit(18) or Squares.bit(45), Disc.BLACK)
        assertTrue(PuzzleTheme.SAFE_CORNER.fits(safe, 9, 2))
        assertFalse(PuzzleTheme.CORNER_GIFT.fits(safe, 9, 2))

        // Black b1 flips c1 from d1 beside an empty a1.
        val edge = Position(Squares.bit(3), Squares.bit(2), Disc.BLACK)
        assertTrue(PuzzleTheme.C_SQUARE.fits(edge, 1, 2))
        assertTrue(PuzzleTheme.WIPEOUT.fits(edge, 1, 64))
        assertFalse(PuzzleTheme.WIPEOUT.fits(edge, 1, 62))
    }

    @Test
    fun aThemeMustFitEveryWinningMove() {
        val passOrSqueeze = Position(Squares.bit(0), Squares.bit(1) or Squares.bit(9), Disc.BLACK)
        val c1 = Squares.of(2, 0)
        val c3 = Squares.of(2, 2)
        assertEquals(PuzzleTheme.FORCED_PASS, PuzzleTheme.of(passOrSqueeze, listOf(RankedMove(c1, 6), RankedMove(c3, -2))))
        assertEquals(PuzzleTheme.SQUEEZE, PuzzleTheme.of(passOrSqueeze, listOf(RankedMove(c3, 6), RankedMove(c1, -2))))
        assertNull(PuzzleTheme.of(passOrSqueeze, listOf(RankedMove(c1, 6), RankedMove(c3, 2))))
    }

    @Test
    fun theFairnessRulesCountWinsAndLosses() {
        val start = Position.START
        val legal = start.legalSquares()
        fun scores(vararg values: Int) = legal.zip(values.toList()) { square, score -> RankedMove(square, score) }
        // Easy has one standout winning move, ten discs or more clear of the next best.
        assertTrue(PuzzleMaker.suits(PuzzleLevel.EASY, start, scores(8, -2, -2, -2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.EASY, start, scores(4, -2, -2, -2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.EASY, start, scores(12, 2, -2, 0)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.EASY, start, scores(0, -2, -2, -2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.EASY, start, scores(12, -2, -2)))
        // Medium takes up to two winning moves, with at least three that fail.
        assertFalse(PuzzleMaker.suits(PuzzleLevel.MEDIUM, start, scores(4, 2, -2, -2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.MEDIUM, start, scores(4, 2, 2, -2)))
        assertTrue(PuzzleMaker.suits(PuzzleLevel.MEDIUM, start, scores(4, -2, -2, -2)))
        // Estimates need a clear win and clear losses, with nothing in between. Two clear wins are fair at Medium.
        assertTrue(PuzzleMaker.suits(PuzzleLevel.MIDGAME, start, scores(4, -2, -5, -9)))
        assertTrue(PuzzleMaker.isFair(PuzzleLevel.MIDGAME, start, scores(9, 4, -2, -9)))
        assertFalse(PuzzleMaker.isFair(PuzzleLevel.MIDGAME_HARD, start, scores(9, 4, -2, -9)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.MIDGAME, start, scores(3, -2, -5, -9)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.MIDGAME, start, scores(8, -1, -5, -9)))
        // A fair puzzle can still miss the level's finer demands, and is then kept only as a fallback.
        assertTrue(PuzzleMaker.isFair(PuzzleLevel.EASY, start, scores(4, -2, -2, -2)))
        assertFalse(PuzzleMaker.fitsLevel(PuzzleLevel.EASY, start, scores(4, -2, -2, -2)))
    }

    @Test
    fun aCornerOnOfferThatDoesNotWinIsACornerRefused() {
        // Black d4, white b2, c3 and e4: black can take a1 down the diagonal, or play f4 and leave it.
        val position = Position(Squares.bit(27), Squares.bit(9) or Squares.bit(18) or Squares.bit(28), Disc.BLACK)
        assertEquals(listOf(0, 29), position.legalSquares().sorted())
        val other = 29
        assertTrue(PuzzleTheme.CORNER_REFUSED.fits(position, other, 2))
        assertFalse(PuzzleTheme.CORNER_REFUSED.fits(position, 0, 2))
        assertTrue(PuzzleTheme.CORNER_REFUSED.breaksRule)
        // f4 is a quiet move too, and of the two the rarer theme is named unless the corner is wanted.
        val f4Wins = listOf(RankedMove(other, 6), RankedMove(0, -4))
        assertEquals(PuzzleTheme.QUIET, PuzzleTheme.of(position, f4Wins, preferRuleBreakers = true))
        assertEquals(PuzzleTheme.CORNER_REFUSED, PuzzleTheme.of(position, f4Wins, PuzzleTheme.CORNER_REFUSED, preferRuleBreakers = true))
        // Every winning move must refuse the corner, so a winning corner rules the theme out.
        assertNotEquals(PuzzleTheme.CORNER_REFUSED, PuzzleTheme.of(position, listOf(RankedMove(0, 6), RankedMove(other, -4))))
    }

    // Playing a puzzle out

    private fun playOut() {
        viewModel.playOutPuzzle()
        assertTrue(viewModel.state.value is AppState.InGame)
    }

    /** The board the puzzle showed, with the player to move and nothing played for them. */
    private fun assertPlayOutStartsOnThePlayersTurn(puzzle: Puzzle) {
        playOut()
        assertEquals(puzzle.position, session.game.start)
        assertEquals(puzzle.position, session.game.position)
        assertTrue(session.game.history.isEmpty())
        assertEquals(puzzle.position.sideToMove, session.human)
        assertEquals(Phase.HUMAN_TURN, session.phase)
    }

    @Test
    fun everyWayIntoAPlayOutStartsOnThePlayersTurn() {
        viewModel.openPuzzles()
        val puzzle = puzzles.puzzle!!
        viewModel.playOutPuzzle()
        assertTrue("nothing to play out before a guess", viewModel.state.value is AppState.InPuzzles)

        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        assertPlayOutStartsOnThePlayersTurn(puzzle)
        viewModel.exitToMenu()

        viewModel.revealPuzzle()
        assertTrue(puzzles.revealed)
        assertPlayOutStartsOnThePlayersTurn(puzzle)
        viewModel.exitToMenu()

        viewModel.retryPuzzle()
        viewModel.onPuzzleTapped(puzzle.best.square)
        assertTrue(puzzles.solved)
        assertPlayOutStartsOnThePlayersTurn(puzzle)
    }

    @Test
    fun aPlayedOutPuzzleIsAgainstPerfectPlay() {
        viewModel.openPuzzles()
        val puzzle = puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.best.square)
        playOut()
        assertEquals(Difficulties.MAX_STOP, session.difficultyStop)
        assertEquals(GameMode.VS_ENGINE, session.mode)
        assertFalse(session.savesProgress)
        viewModel.onCellTapped(puzzle.best.square)
        // The engine has replied, so the player is to move again or the game is over.
        assertTrue(session.phase == Phase.HUMAN_TURN || session.phase == Phase.GAME_OVER)
        assertTrue(session.game.history.size >= 2 || session.game.position.isGameOver)
        assertEquals(puzzle.best.square, session.game.history.first().square)
    }

    @Test
    fun anEstimatedPuzzlePlaysOnAgainstAStrongButQuickerLevel() {
        clearEstimates()
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        playOut()
        assertTrue(session.difficultyStop in 18 until Difficulties.MAX_STOP)
    }

    private fun playToTheEnd() {
        var guard = 0
        while (session.phase != Phase.GAME_OVER) {
            val s = session
            if (s.blunder != null) viewModel.keepBlunderedMove() else viewModel.onCellTapped(s.game.position.legalSquares().first())
            check(++guard < 80) { "the game did not finish" }
        }
    }

    @Test
    fun aPlayedOutGameCountsForNothingAndLeavesTheSavedGameAlone() {
        viewModel.startNewGame()
        viewModel.onCellTapped(Squares.of(3, 2))
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        assertNotNull(saved)
        val stats = viewModel.stats.value
        val archive = viewModel.archive.value

        viewModel.openPuzzles()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        val puzzleStats = viewModel.puzzleStats.value
        playOut()
        playToTheEnd()
        assertNotNull(session.result)
        viewModel.restart()
        playToTheEnd()
        viewModel.exitToMenu()

        assertEquals(saved, viewModel.saved.value)
        assertEquals(saved, SavedGameStore(prefs).load())
        assertEquals(stats, viewModel.stats.value)
        assertEquals(archive, viewModel.archive.value)
        assertEquals(puzzleStats, viewModel.puzzleStats.value)
    }

    @Test
    fun resigningAPlayedOutGameCountsForNothingEither() {
        viewModel.startNewGame()
        viewModel.onCellTapped(Squares.of(3, 2))
        viewModel.exitToMenu()
        val saved = viewModel.saved.value
        val stats = viewModel.stats.value

        viewModel.openPuzzles()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        playOut()
        if (session.result == null) viewModel.resign()
        assertEquals(saved, viewModel.saved.value)
        assertEquals(stats, viewModel.stats.value)
        assertTrue(viewModel.archive.value.isEmpty())
    }

    @Test
    fun leavingAPlayedOutGameComesBackToThePuzzleAsItWas() {
        viewModel.openPuzzles()
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        val before = puzzles
        playOut()
        viewModel.exitToMenu()
        assertEquals(before, puzzles)
        assertTrue(puzzles.solved)
    }

    @Test
    fun aDailyPlayedOutComesBackToTheSameDay() {
        viewModel.openPuzzles()
        viewModel.playDaily(day - 7)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.best.square)
        playOut()
        viewModel.exitToMenu()
        assertEquals(day - 7, puzzles.day)
        assertTrue(puzzles.solved)
    }

    // Choosing what to play

    @Test
    fun puzzlesOpenOnTodaysDailyPuzzle() {
        viewModel.openPuzzles()
        assertEquals(PuzzleLevel.DAILY, puzzles.level)
        assertEquals(day, puzzles.day)
        assertNotNull(puzzles.puzzle)
        // Even when they were last left at another level.
        viewModel.setPuzzleLevel(PuzzleLevel.HARD)
        viewModel.exitPuzzles()
        viewModel.openPuzzles()
        assertEquals(PuzzleLevel.DAILY, puzzles.level)
        assertEquals(day, puzzles.day)
    }

    @Test
    fun goingBackToALevelShowsItsPuzzleAsItWasLeft() {
        viewModel.openPuzzles()
        val daily = puzzles
        viewModel.openPractice()
        assertEquals(PuzzleLevel.MEDIUM, puzzles.level)
        viewModel.onPuzzleTapped(puzzles.puzzle!!.moves.last().square)
        val medium = puzzles
        viewModel.setPuzzleKind(PuzzleKind.UNUSUAL)
        val unusual = puzzles
        val solves = engine.scoreRequests.size
        val stats = viewModel.puzzleStats.value

        // Each level comes back showing the same puzzle, guess and all.
        viewModel.setPuzzleKind(PuzzleKind.ENDGAME)
        assertEquals(medium, puzzles)
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
        assertEquals(daily, puzzles)
        viewModel.openPractice()
        assertEquals(medium, puzzles)
        viewModel.setPuzzleKind(PuzzleKind.UNUSUAL)
        assertEquals(unusual, puzzles)
        assertEquals(solves, engine.scoreRequests.size)
        assertEquals(stats, viewModel.puzzleStats.value)

        // Practice from a past day's puzzle comes back to the same practice puzzle, and Daily then to today's.
        viewModel.playDaily(day - 2)
        assertEquals(day - 2, puzzles.day)
        viewModel.openPractice()
        assertEquals(unusual, puzzles)
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
        assertEquals(day, puzzles.day)
        assertEquals(daily.puzzle, puzzles.puzzle)
    }

    @Test
    fun theDifficultyStaysTheSameFromOneKindToTheNext() {
        clearEstimates()
        viewModel.openPuzzles()
        viewModel.openPractice()
        viewModel.setPuzzleLevel(PuzzleLevel.EASY)
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        assertEquals(PuzzleLevel.MIDGAME_EASY, puzzles.level)
        viewModel.setPuzzleKind(PuzzleKind.OPENING)
        assertEquals(PuzzleLevel.OPENING_EASY, puzzles.level)
        viewModel.setPuzzleLevel(PuzzleLevel.OPENING_HARD)
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        assertEquals(PuzzleLevel.MIDGAME_HARD, puzzles.level)
        viewModel.setPuzzleKind(PuzzleKind.ENDGAME)
        assertEquals(PuzzleLevel.HARD, puzzles.level)

        // The daily puzzle in between changes nothing, and nor does leaving the puzzles.
        viewModel.setPuzzleLevel(PuzzleLevel.DAILY)
        viewModel.setPuzzleKind(PuzzleKind.UNUSUAL)
        assertEquals(PuzzleLevel.UNUSUAL_HARD, puzzles.level)
        viewModel.exitPuzzles()
        viewModel.openPuzzles()
        assertEquals(PuzzleLevel.DAILY, puzzles.level)
        viewModel.openPractice()
        assertEquals(PuzzleLevel.UNUSUAL_HARD, puzzles.level)
    }

    // Trying moves

    @Test
    fun aWrongMoveIsExplainedAndAnotherCanBeTriedStraightAway() {
        viewModel.openPuzzles()
        val puzzle = puzzles.puzzle!!
        val wrong = puzzle.moves.last()
        viewModel.onPuzzleTapped(wrong.square)
        assertEquals(wrong.square, puzzles.guess)
        assertEquals("${Squares.name(wrong.square).uppercase()} loses by ${-wrong.score}. Try another move.", prompt(puzzles, puzzle))
        val missed = viewModel.puzzleStats.value

        // Another wrong move costs nothing more, and the winning one then wins half back.
        viewModel.onPuzzleTapped(puzzle.moves[1].square)
        assertEquals(puzzle.moves[1].square, puzzles.guess)
        assertEquals(missed, viewModel.puzzleStats.value)
        viewModel.onPuzzleTapped(puzzle.best.square)
        assertTrue(puzzles.solved)
        assertEquals(PuzzleAttempt.RECOVERED, puzzles.attempt)

        // Once won, the board waits for Try again.
        viewModel.onPuzzleTapped(wrong.square)
        assertEquals(puzzle.best.square, puzzles.guess)
    }

    @Test
    fun withTheAnswerSeenAWrongMoveIsStillExplainedAndCanBeTriedAgain() {
        viewModel.openPuzzles()
        val puzzle = puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        viewModel.revealPuzzle()
        assertTrue(puzzles.revealed)
        val stats = viewModel.puzzleStats.value

        // A move tried with the answer on show hides it again and is explained as any other.
        val wrong = puzzle.moves[1]
        viewModel.onPuzzleTapped(wrong.square)
        assertFalse(puzzles.revealed)
        assertEquals(wrong.square, puzzles.guess)
        assertTrue(prompt(puzzles, puzzle), prompt(puzzles, puzzle).endsWith("loses by ${-wrong.score}. Try another move."))
        assertTrue(puzzles.canReveal)
        viewModel.onPuzzleTapped(puzzle.best.square)
        assertTrue(puzzles.solved)
        // Seeing the answer settled the rating, and nothing tried since moves it.
        assertEquals(PuzzleAttempt.SHOWN, puzzles.attempt)
        assertEquals(stats, viewModel.puzzleStats.value)
    }

    @Test
    fun aDailyWhoseAnswerWasSeenStillTakesMovesWhenOpenedAgain() {
        viewModel.openPuzzles()
        val puzzle = puzzles.puzzle!!
        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        viewModel.revealPuzzle()
        viewModel.exitPuzzles()

        viewModel = createViewModel()
        viewModel.openPuzzles()
        assertTrue(puzzles.revealed)
        viewModel.onPuzzleTapped(puzzle.moves.last().square)
        assertEquals(puzzle.moves.last().square, puzzles.guess)
        assertTrue(prompt(puzzles, puzzle).endsWith("Try another move."))
    }

    @Test
    fun aLevelLeftWhileItsPuzzleWasBuildingIsBuiltAgainOnReturn() {
        viewModel.openPuzzles()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        engine.gate = gate
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertTrue(puzzles.loading)
        engine.gate = null
        viewModel.setPuzzleLevel(PuzzleLevel.HARD)
        assertNotNull(puzzles.puzzle)
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        assertFalse(puzzles.loading)
        assertNotNull(puzzles.puzzle)
    }

    @Test
    fun aNewPuzzleCanBeAskedForExceptInPlaceOfTheDaily() {
        viewModel.openPuzzles()
        val daily = puzzles.puzzle
        viewModel.nextPuzzle()
        assertEquals(daily, puzzles.puzzle)
        viewModel.setPuzzleLevel(PuzzleLevel.MEDIUM)
        val first = puzzles.puzzle
        viewModel.nextPuzzle()
        assertNotNull(puzzles.puzzle)
        assertNotEquals(first, puzzles.puzzle)
    }

    @Test
    fun anyMoveThatKeepsAClearLeadSolvesAnEstimatedPuzzle() {
        // The two lowest legal squares both keep a clear lead, and a deeper look agrees.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index < 2) 10 - 3 * index else -6 - index) }
        }
        engine.nearBest = { position -> position.legalSquares().take(2).mapIndexed { index, square -> RankedMove(square, 10 - 3 * index) } }
        engine.review = { position, square ->
            val legal = position.legalSquares()
            MoveReview(legal[0], 12, if (square == legal[1]) 8 else -8)
        }
        viewModel.openPuzzles()
        viewModel.setPuzzleKind(PuzzleKind.MIDGAME)
        val puzzle = puzzles.puzzle!!
        assertEquals(listOf(12, 8), puzzle.winning.map { it.score })
        viewModel.onPuzzleTapped(puzzle.winning.last().square)
        assertTrue(puzzles.solved)
        assertTrue(prompt(puzzles, puzzle), prompt(puzzles, puzzle).endsWith("also does."))
    }

    // Building in bounded time

    /** A clock that moves on a second every time it is read. */
    private fun ticking(): () -> Long {
        var now = 0L
        return { now.also { now += 1_000L } }
    }

    @Test
    fun aSearchThatFindsNothingKeepsLookingPastItsBudgetButGivesUpAtItsCeiling() {
        engine.scores = { position -> position.legalSquares().map { RankedMove(it, -2) } }
        val maker = PuzzleMaker(engine, Random(5), budgetMs = 10_000L, clock = ticking())
        assertNull(kotlinx.coroutines.runBlocking { maker.make(PuzzleLevel.MEDIUM) })
        // The clock is read about once a position, so ten seconds is about ten solves and the ceiling ten times that.
        val solves = engine.scoreRequests.size
        assertTrue("$solves solves", solves in 10 until 10 * PuzzleMaker.CEILING_BUDGETS.toInt())
    }

    @Test
    fun aPhoneSlowerThanTheBudgetAllowsStillGetsAPuzzle() {
        // Only the twentieth position solved makes a fair puzzle, and three seconds pass between looks:
        // the budget runs out long before, but nothing is held, so the search goes on and finds it.
        var solves = 0
        engine.scores = { position ->
            val legal = position.legalSquares()
            val fair = ++solves >= 20
            legal.mapIndexed { index, square -> RankedMove(square, if (fair && index == 0) 10 else -2 - index) }
        }
        var now = 0L
        val slow = { now.also { now += 3_000L } }
        val puzzle = kotlinx.coroutines.runBlocking { PuzzleMaker(engine, Random(5), clock = slow).make(PuzzleLevel.MEDIUM) }
        assertNotNull(puzzle)
        assertTrue(now > PuzzleMaker.BUDGET_MS)
        assertTrue(PuzzleMaker.isFair(PuzzleLevel.MEDIUM, puzzle!!.position, puzzle.moves))
        // Every search the maker asks for is a node budget, so the slow phone did the fast one's work.
        assertTrue(engine.scoreRequests.all { it.nodes > 0L && it.threads == 1 })
    }

    @Test
    fun outOfTimeTheClosestFitFoundIsUsed() {
        // Always fair, but the winning move is never far enough ahead to stand out as an easy puzzle needs.
        engine.scores = { position ->
            position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) 4 else -2 - index) }
        }
        val maker = PuzzleMaker(engine, Random(5), budgetMs = 10_000L, clock = ticking())
        val puzzle = kotlinx.coroutines.runBlocking { maker.make(PuzzleLevel.EASY) }!!
        assertTrue(PuzzleMaker.isFair(PuzzleLevel.EASY, puzzle.position, puzzle.moves))
        assertFalse(PuzzleMaker.fitsLevel(PuzzleLevel.EASY, puzzle.position, puzzle.moves))
    }

    @Test
    fun outOfTimeAPuzzleThatFitsTheLevelIsUsedOverOneThatDoesNot() {
        // Every position is fair, but the winning move stands out as an easy puzzle needs in only one of
        // them, the first looked at or a later one. The engine never finds it, so none is easy enough to
        // end the search early.
        engine.answer = { position -> position.legalSquares().last() }
        for (level in listOf(PuzzleLevel.EASY, PuzzleLevel.MIDGAME_EASY, PuzzleLevel.OPENING_EASY)) {
            for (fittingLook in listOf(1, 4)) {
                var looks = 0
                var fitting: Position? = null
                fun standsOut(position: Position): Boolean = (++looks == fittingLook).also { if (it) fitting = position }
                fun scored(position: Position, best: Int) =
                    position.legalSquares().mapIndexed { index, square -> RankedMove(square, if (index == 0) best else -2) }
                if (level.kind == PuzzleKind.ENDGAME) {
                    engine.scores = { position -> scored(position, if (standsOut(position)) 12 else 5) }
                } else {
                    engine.nearBest = { position -> listOf(RankedMove(position.legalSquares().first(), 5)) }
                    engine.scores = { position -> scored(position, 5) }
                    engine.review = { position, _ -> MoveReview(position.legalSquares().first(), if (standsOut(position)) 12 else 5, -2) }
                }
                val maker = PuzzleMaker(engine, Random(5), budgetMs = 100_000L, clock = ticking())
                val puzzle = kotlinx.coroutines.runBlocking { maker.make(level) }!!
                val case = "$level, fitting at look $fittingLook of $looks"
                assertTrue(case, looks > 4)
                assertTrue(case, PuzzleMaker.fitsLevel(level, puzzle.position, puzzle.moves))
                assertEquals(case, fitting, puzzle.position)
            }
        }
    }

    @Test
    fun easyPuzzlesHaveWinningMovesThatStandOut() {
        viewModel.openPuzzles()
        for (level in listOf(PuzzleLevel.EASY, PuzzleLevel.UNUSUAL_EASY)) {
            viewModel.setPuzzleLevel(level)
            val scores = puzzles.puzzle!!.moves.map { it.score }
            val winning = scores.filter { it > 0 }
            assertTrue("$scores at $level", winning.size in 1..level.maxWinning)
            assertTrue("$scores at $level", winning.min() - scores.filter { it <= 0 }.max() >= level.minGap)
        }
    }
}
