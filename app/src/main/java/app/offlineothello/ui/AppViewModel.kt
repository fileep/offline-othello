package app.offlineothello.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.offlineothello.data.BoardTheme
import app.offlineothello.data.LifetimeStats
import app.offlineothello.data.LifetimeStatsStore
import app.offlineothello.data.DailyPuzzle
import app.offlineothello.data.PlayAs
import app.offlineothello.data.PuzzleAttempt
import app.offlineothello.data.SavedGameStore
import app.offlineothello.data.PuzzleShelf
import app.offlineothello.data.PuzzleStats
import app.offlineothello.data.Settings
import app.offlineothello.data.SettingsStore
import app.offlineothello.data.StatLine
import app.offlineothello.data.StatsStore
import app.offlineothello.engine.AssetOpeningBook
import app.offlineothello.engine.EdaxEngine
import app.offlineothello.engine.EngineSpeed
import app.offlineothello.engine.MoveEngine
import app.offlineothello.engine.MovePicker
import app.offlineothello.engine.MovePlan
import app.offlineothello.engine.MoveReview
import app.offlineothello.engine.MoveSource
import app.offlineothello.engine.OpeningBook
import app.offlineothello.engine.Pick
import app.offlineothello.engine.Puzzle
import app.offlineothello.engine.PuzzleBank
import app.offlineothello.engine.PuzzleKind
import app.offlineothello.engine.PuzzleLevel
import app.offlineothello.engine.PuzzleMaker
import app.offlineothello.engine.PuzzleProgress
import app.offlineothello.engine.RankedMove
import app.offlineothello.engine.SearchResult
import app.offlineothello.engine.withSymmetricMovesEqual
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.ArchivedGame
import app.offlineothello.game.Game
import app.offlineothello.game.GameClock
import app.offlineothello.game.GameMode
import app.offlineothello.game.GameResult
import app.offlineothello.game.GameReview
import app.offlineothello.game.MoveAssessment
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Outcome
import app.offlineothello.game.Position
import app.offlineothello.game.SavedGame
import app.offlineothello.game.SearchLimits
import app.offlineothello.game.Squares
import app.offlineothello.game.isSuperMove
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AppViewModel(
    private val engine: MoveEngine,
    private val settingsStore: SettingsStore,
    private val savedGames: SavedGameStore,
    private val statsStore: StatsStore,
    private val random: Random = Random.Default,
    private val minAiDelayMs: Long = DEFAULT_MIN_AI_DELAY_MS,
    private val passNoticeMs: Long = DEFAULT_PASS_NOTICE_MS,
    private val today: () -> Long = { LocalDate.now().toEpochDay() },
    private val now: () -> Long = System::currentTimeMillis,
    private val lifetimeStore: LifetimeStatsStore? = null,
    openingBook: OpeningBook? = null,
    speed: EngineSpeed = EngineSpeed(),
    /** How long building a puzzle may take before the closest fit so far, or none, is shown. */
    puzzleBudgetMs: Long = PuzzleMaker.BUDGET_MS,
    /** The puzzles shipped with the app, shown before any is built here. Without it, every puzzle is built. */
    private val puzzleShelf: PuzzleShelf? = null,
    /** Whether the strongest levels think on the player's turn. Always on in the app; tests of other things turn it off. */
    private val thinkAhead: Boolean = true,
) : ViewModel() {

    private val picker = MovePicker(engine, random, openingBook, speed = speed)

    /** Whether the phone is on battery saver, as the activity last reported. */
    private var batterySaver = false
    private val puzzleMaker = PuzzleMaker(engine, random, puzzleBudgetMs)

    /** What each puzzle level showed when it was left, so going back to it shows the same puzzle. */
    private val shelvedPuzzles = mutableMapOf<PuzzleLevel, PuzzleSession>()

    /** The practice level last shown. Its difficulty carries over from one kind of puzzle to the next. */
    private var practiceLevel = PuzzleLevel.MEDIUM

    init {
        puzzleShelf?.let { shelf -> viewModelScope.launch(Dispatchers.IO) { shelf.prefetch() } }
    }

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _state = MutableStateFlow<AppState>(
        if (_settings.value.tutorialSeen) AppState.OutOfGame() else AppState.InTutorial(TutorialState()),
    )
    val state: StateFlow<AppState> = _state.asStateFlow()

    // Earlier versions saved a game as soon as it started, before any move.
    private val _saved = MutableStateFlow(savedGames.load()?.takeIf { it.playerHasMoved })
    val saved: StateFlow<SavedGame?> = _saved.asStateFlow()

    private val _stats = MutableStateFlow(statsStore.load())
    val stats: StateFlow<Map<Int, StatLine>> = _stats.asStateFlow()

    private val _archive = MutableStateFlow(savedGames.loadArchive())
    val archive: StateFlow<List<ArchivedGame>> = _archive.asStateFlow()

    private val _puzzleStats = MutableStateFlow(statsStore.loadPuzzles())
    val puzzleStats: StateFlow<PuzzleStats> = _puzzleStats.asStateFlow()

    private val _dailyWeek = MutableStateFlow<List<DailyDay>>(emptyList())

    /** The last [DAILY_WEEK] days' puzzles, today's first, with how each went, for the daily puzzle's header. */
    val dailyWeek: StateFlow<List<DailyDay>> = _dailyWeek.asStateFlow()

    private val _lifetime = MutableStateFlow(lifetimeStore?.load() ?: LifetimeStats())
    val lifetime: StateFlow<LifetimeStats> = _lifetime.asStateFlow()

    /** Set when the Fruit theme has just been unlocked, until the player dismisses the message. */
    private val _unlockedThemes = MutableStateFlow<List<BoardTheme>>(emptyList())

    /** Themes unlocked since the player last closed the notice, first unlocked first. */
    val unlockedThemes: StateFlow<List<BoardTheme>> = _unlockedThemes.asStateFlow()

    private val _editor = MutableStateFlow(EditorState())
    val editor: StateFlow<EditorState> = _editor.asStateFlow()

    // Bumped whenever in-flight work stops being relevant, so late results are dropped.
    private var generation = 0L
    private var nextAnimationId = 0L
    private var paused = false
    private var searchJob: Job? = null
    private var hintJob: Job? = null
    private var passJob: Job? = null
    private var reviewJob: Job? = null
    private var scoreJob: Job? = null
    private var analysisJob: Job? = null
    private var reviewScoreJob: Job? = null
    private var puzzleJob: Job? = null
    /** Counts down the side whose clock is running, [clockSide]. */
    private var clockJob: Job? = null
    private var clockSide: Disc? = null

    // Thinking on the player's turn. ponderJob walks the player's replies, ponderSearch is the one
    // being searched now, and handedOver is one the player moved into, left running for the engine.
    private var ponderJob: Job? = null
    private var ponderSearch: PonderSearch? = null
    private var handedOver: PonderSearch? = null
    private var ponderingFor: PlannedMove? = null
    private var nextMove: PlannedMove? = null
    /** The reply the engine's last search expected, and the position it would be played in. */
    private var predicted: Pair<Position, Int>? = null
    /** The player asked for the engine's move now. */
    private var hurried = false

    /** Where the review's Back goes: Past games for a game opened from there, the main menu otherwise. */
    private var reviewOpenedFrom = MenuScreen.MAIN

    private val session: GameSession?
        get() = (_state.value as? AppState.InGame)?.session

    private val gameReview: GameReview?
        get() = (_state.value as? AppState.InReview)?.review

    private val puzzles: PuzzleSession?
        get() = (_state.value as? AppState.InPuzzles)?.puzzles

    private val tutorial: TutorialState?
        get() = (_state.value as? AppState.InTutorial)?.tutorial

    private fun updateTutorial(transform: (TutorialState) -> TutorialState) {
        _state.update { current ->
            if (current is AppState.InTutorial) current.copy(tutorial = transform(current.tutorial)) else current
        }
    }

    private fun updateReview(transform: (GameReview) -> GameReview) {
        _state.update { current ->
            if (current is AppState.InReview) current.copy(review = transform(current.review)) else current
        }
    }

    private fun updatePuzzles(transform: (PuzzleSession) -> PuzzleSession) {
        _state.update { current ->
            if (current is AppState.InPuzzles) current.copy(puzzles = transform(current.puzzles)) else current
        }
    }

    private fun updateSession(transform: (GameSession) -> GameSession) {
        _state.update { current ->
            // A timed game's clock starts and stops with whatever the change does to whose turn it is.
            if (current is AppState.InGame) current.copy(session = transform(current.session).withClockSynced(paused, now)) else current
        }
        watchClock()
    }

    fun openScreen(screen: MenuScreen) {
        if (session == null) _state.value = AppState.OutOfGame(screen)
    }

    fun updateSettings(transform: (Settings) -> Settings) {
        _settings.update(transform)
        settingsStore.save(_settings.value)
        syncMoveScores()
        syncPondering()
        scoreReviewPositionIfWanted()
    }

    private fun syncMoveScores() {
        val current = session ?: return
        if (wantsScores(current)) {
            scoreMovesIfWanted()
        } else if (current.scoringMoves || current.moveScores != null) {
            if (current.scoringMoves) {
                scoreJob?.cancel()
                engine.stop()
            }
            updateSession {
                it.copy(moveScores = null, scoringMoves = false, hintLoading = it.hintLoading && !it.scoringMoves)
            }
            ponderIfWanted()
        }
    }

    fun resetStatistics() {
        statsStore.reset()
        _stats.value = statsStore.load()
        lifetimeStore?.reset()
        _lifetime.value = lifetimeStore?.load() ?: LifetimeStats()
    }

    /** How many days' daily puzzles have been won, past days included. */
    fun dailiesSolved(): Int = statsStore.loadDailies().count { it.attempt.won }

    /** The holiday today, if any, whether or not the discs are set to show it. */
    fun holidayToday(): Holiday? = holidayOn(LocalDate.ofEpochDay(today()))

    /** Unlocks the Fruit board theme for good, telling the player the first time. */
    fun unlockFruit() = unlockTheme(BoardTheme.FRUIT)

    /** Unlocks Neon or Fruit for good, telling the player the first time. */
    private fun unlockTheme(theme: BoardTheme) {
        val settings = _settings.value
        if (theme == BoardTheme.NEON && settings.neonUnlocked || theme == BoardTheme.FRUIT && settings.fruitUnlocked) return
        // Only saved: a full settings change would also look again at the game, which may just have ended.
        _settings.update { if (theme == BoardTheme.NEON) it.copy(neonUnlocked = true) else it.copy(fruitUnlocked = true) }
        settingsStore.save(_settings.value)
        _unlockedThemes.update { it + theme }
    }

    fun dismissThemeNotice() {
        _unlockedThemes.value = emptyList()
    }

    /**
     * Adds a counted game to the lifetime totals. Any win unlocks the Neon theme, and a win at level
     * 15 or above the Fruit theme.
     */
    private fun recordLifetime(current: GameSession, outcome: Outcome) {
        val store = lifetimeStore
        if (store != null) _lifetime.value = store.record(current.game, current.human, outcome)
        if (outcome != Outcome.WIN) return
        unlockTheme(BoardTheme.NEON)
        if (current.difficultyStop >= FRUIT_UNLOCK_STOP) unlockTheme(BoardTheme.FRUIT)
    }

    fun startNewGame() {
        val settings = _settings.value
        beginSession(Game(Position.START), resolveHuman(), settings.difficultyStop, false, hardcore = settings.hardcore, clock = freshClock())
    }

    /** A counted game against the engine from [position], with the player taking [human]. */
    fun startFromPosition(position: Position, human: Disc) {
        val settings = _settings.value
        beginSession(Game(position), human, settings.difficultyStop, false, hardcore = settings.hardcore, clock = freshClock())
    }

    /** Full time on both clocks when timed games are on, or no clock. */
    private fun freshClock(): GameClock? = _settings.value.takeIf { it.timedGame }?.let { GameClock.ofSeconds(it.timedSeconds) }

    /**
     * A play test from [position]: it never counts, and the player moves both sides unless
     * [computerSide] is given, in which case the engine plays that side at the player's difficulty.
     */
    fun startPlayTest(position: Position, computerSide: Disc? = null, returnTo: GameReview? = null) {
        beginSession(
            game = Game(position),
            human = computerSide?.opposite ?: position.sideToMove,
            stop = _settings.value.difficultyStop,
            resultRecorded = false,
            mode = if (computerSide == null) GameMode.ANALYSIS else GameMode.VS_ENGINE,
            returnTo = returnTo,
            fromSetup = true,
            analysisUsed = true,
            savesProgress = false,
        )
    }

    fun startTwoPlayerGame() {
        beginSession(Game(Position.START), Disc.BLACK, _settings.value.difficultyStop, false, GameMode.TWO_PLAYER, clock = freshClock())
    }

    fun continueSavedGame() {
        val saved = _saved.value ?: return
        beginSession(
            saved.game,
            saved.human,
            saved.difficultyStop,
            saved.resultRecorded,
            saved.mode,
            hardcore = saved.hardcore,
            hardcoreWholeGame = saved.hardcoreWholeGame,
            fromSetup = saved.fromSetup,
            analysisUsed = saved.analysisUsed,
            savesProgress = true,
            clock = saved.clock,
        )
    }

    private fun resolveHuman(): Disc = when (_settings.value.playAs) {
        PlayAs.BLACK -> Disc.BLACK
        PlayAs.WHITE -> Disc.WHITE
        PlayAs.RANDOM -> if (random.nextBoolean()) Disc.BLACK else Disc.WHITE
    }

    private fun beginSession(
        game: Game,
        human: Disc,
        stop: Int,
        resultRecorded: Boolean,
        mode: GameMode = GameMode.VS_ENGINE,
        returnTo: GameReview? = null,
        hardcore: Boolean = false,
        hardcoreWholeGame: Boolean = hardcore,
        fromSetup: Boolean = false,
        analysisUsed: Boolean = false,
        returnToPuzzle: PuzzleSession? = null,
        savesProgress: Boolean = mode != GameMode.ANALYSIS && returnTo == null && returnToPuzzle == null,
        clock: GameClock? = null,
    ) {
        invalidateWork()
        _state.value = AppState.InGame(
            GameSession(
                game,
                human,
                stop,
                resultRecorded = resultRecorded,
                mode = mode,
                returnTo = returnTo,
                returnToPuzzle = returnToPuzzle,
                hardcore = hardcore && mode == GameMode.VS_ENGINE,
                hardcoreWholeGame = hardcoreWholeGame && mode == GameMode.VS_ENGINE,
                fromSetup = fromSetup,
                analysisUsed = analysisUsed || (fromSetup && mode == GameMode.ANALYSIS),
                savesProgress = savesProgress,
                clock = clock?.takeIf { mode != GameMode.ANALYSIS && !fromSetup },
            ),
        )
        persist()
        advance()
    }

    /** Turns hardcore off, or back on, for the game in progress only. The setting is left as it is. */
    fun setHardcoreForGame(on: Boolean) {
        val current = session ?: return
        if (current.isFreePlay || current.hardcore == on) return
        // An engine move under way, perhaps one started on the player's turn, is left to finish.
        if (current.phase == Phase.HUMAN_TURN) stopPondering()
        if (on) {
            hintJob?.cancel()
            scoreJob?.cancel()
            if (current.scoringMoves || current.hintLoading || current.blunder?.scored == false) engine.stop()
            updateSession {
                it.copy(
                    hardcore = true,
                    hint = null,
                    hintLoading = false,
                    moveScores = null,
                    mistakeUndone = false,
                    scoringMoves = false,
                    engineReport = null,
                )
            }
            if (current.blunder != null) keepBlunderedMove()
        } else {
            // Switching it back on later doesn't make this a hardcore win again.
            updateSession { it.copy(hardcore = false, hardcoreWholeGame = false) }
            syncMoveScores()
        }
        persist()
        ponderIfWanted()
    }

    /**
     * In a play test, lets the computer play against the player, or hands both sides back. Switched
     * on, it takes the side to move and moves at once, then answers each of the player's moves.
     */
    fun setComputerPlays(on: Boolean) {
        val current = session ?: return
        if (!current.canToggleComputer || current.computerPlays == on) return
        invalidateWork()
        updateSession {
            it.copy(
                mode = if (on) GameMode.VS_ENGINE else GameMode.ANALYSIS,
                human = if (on) it.game.position.sideToMove.opposite else it.human,
                phase = Phase.HUMAN_TURN,
                animation = null,
                hint = null,
                blunder = null,
                moveScores = null,
                bestLine = emptyList(),
                engineReport = null,
                redo = emptyList(),
            )
        }
        advance()
    }

    /** Switches what a play test's board shows. */
    fun setPlayTestTools(transform: (PlayTestTools) -> PlayTestTools) {
        val current = session ?: return
        if (!current.isPlayTest) return
        val tools = transform(current.tools)
        updateSession { it.copy(tools = tools) }
        syncMoveScores()
    }

    /**
     * Rotates a play test's board a quarter turn clockwise or mirrors it. The moves so far turn with
     * it, since the rules look the same from every side, so undo and redo carry on in the new
     * orientation instead of being lost. Move scores and the hint turn too rather than being searched again.
     */
    fun turnBoard(symmetry: BoardSymmetry) {
        val current = session ?: return
        if (!current.canTurnBoard) return
        // An engine move or search under way was for the old orientation, so it starts again.
        invalidateWork()
        val animates = _settings.value.animationSpeed.animates
        updateSession {
            it.copy(
                game = symmetry.game(it.game),
                redo = it.redo.map(symmetry::square),
                hint = it.hint?.let(symmetry::square),
                moveScores = it.moveScores?.map { move -> move.copy(square = symmetry.square(move.square)) },
                bestLine = it.bestLine.map(symmetry::square),
                engineReport = null,
                boardTurn = if (animates) BoardTurn(++nextAnimationId, symmetry) else null,
            )
        }
        advance()
    }

    fun onBoardTurnFinished(id: Long) {
        updateSession { if (it.boardTurn?.id == id) it.copy(boardTurn = null) else it }
    }

    fun onCellTapped(square: Int) {
        val current = session ?: return
        if (current.phase != Phase.HUMAN_TURN || current.menuOpen) return
        if (!current.game.position.isLegal(square)) return
        updateSession { it.copy(redo = emptyList()) }
        // Only a player's own move earns the celebration, never the engine's.
        if (current.game.position.isSuperMove(square)) updateSession { it.copy(superMove = SuperMove(++nextAnimationId, square)) }
        applyMove(square)
    }

    fun onSuperMoveShown(id: Long) {
        updateSession { if (it.superMove?.id == id) it.copy(superMove = null) else it }
    }

    /** Plays back a move that [undo] took away on a board where one person moves both sides. */
    fun redo() {
        val current = session ?: return
        val next = current.redo.firstOrNull() ?: return
        if (current.phase != Phase.HUMAN_TURN || !current.game.position.isLegal(next)) return
        updateSession { it.copy(redo = it.redo.drop(1)) }
        applyMove(next)
    }

    fun onAnimationFinished(id: Long) {
        val current = session ?: return
        if (current.animation?.id != id) return
        updateSession { it.copy(animation = null) }
        advance()
    }

    fun undo() = undo(mistake = null)

    /** Undoes learning mode's [mistake], when there is one, with its moves' scores left on the board for the next try. */
    private fun undo(mistake: Blunder?) {
        val current = session ?: return
        if (!current.canUndo) return
        val rewound = (if (current.isFreePlay) current.game.undoLastMove() else current.game.undoToHumanTurn(current.human))
            ?: return
        val scores = mistake?.scores?.takeIf { it.size == rewound.position.legalMoves().countOneBits() }
        val undone = current.game.history.drop(rewound.history.size).filter { !it.isPass }.map { it.square }
        invalidateWork()
        updateSession {
            it.copy(
                game = rewound,
                phase = Phase.HUMAN_TURN,
                animation = null,
                hint = null,
                result = null,
                blunder = null,
                // Without all of them the turn scores its moves again.
                moveScores = scores,
                mistakeUndone = mistake != null,
                scoresExact = scores != null && mistake.exact,
                bestLine = emptyList(),
                engineReport = null,
                redo = if (it.isFreePlay) undone + it.redo else it.redo,
                analysisSaved = false,
            )
        }
        persist()
        advance()
    }

    fun undoBlunder() {
        val mistake = session?.blunder ?: return
        undo(mistake)
    }

    fun keepBlunderedMove() {
        if (session?.blunder == null) return
        // The engine's reply comes before scores nobody will see now.
        if (scoreJob?.isActive == true) {
            scoreJob?.cancel()
            engine.stop()
        }
        scoreJob = null
        updateSession { it.copy(blunder = null) }
        advance()
    }

    fun restart() {
        val current = session ?: return
        invalidateWork()
        val redraw = current.mode == GameMode.VS_ENGINE && !current.fromSetup && current.game.start == Position.START &&
            _settings.value.playAs == PlayAs.RANDOM
        updateSession {
            it.copy(
                game = Game(current.game.start),
                human = if (redraw) resolveHuman() else it.human,
                hardcoreWholeGame = it.hardcore,
                analysisSaved = false,
                phase = Phase.HUMAN_TURN,
                animation = null,
                hint = null,
                menuOpen = false,
                result = null,
                resultRecorded = false,
                engineWarning = false,
                blunder = null,
                moveScores = null,
                mistakeUndone = false,
                engineReport = null,
                evaluation = null,
                bestLine = emptyList(),
                resigned = false,
                redo = emptyList(),
                analysisUsed = it.isPlayTest || it.mode == GameMode.ANALYSIS,
                clock = it.clock?.reset(),
                timedOut = null,
            )
        }
        persist()
        advance()
    }

    fun resign() {
        val current = session ?: return
        if (current.isFreePlay || current.result != null) return
        invalidateWork()
        val position = current.game.position
        val result = GameResult(Outcome.LOSS, position.blackCount, position.whiteCount)
        if (!current.resultRecorded && !current.analysisUsed && current.returnToPuzzle == null) {
            recordLevel(current, Outcome.LOSS)
            recordLifetime(current, Outcome.LOSS)
        }
        if (!current.isPlayTest) {
            savedGames.clear()
            _saved.value = null
            if (!current.resultRecorded) archive(current, resigned = true)
        }
        updateSession {
            it.copy(
                phase = Phase.GAME_OVER,
                result = result,
                resultRecorded = true,
                resigned = true,
                menuOpen = false,
                animation = null,
                hint = null,
                blunder = null,
                moveScores = null,
            )
        }
    }

    /**
     * Ends a timed game whose [side] has run out of time. Like a resignation it is a loss for the
     * player, counted in the statistics; in a two-player game the other side wins.
     */
    private fun timeUp(side: Disc) {
        val current = session ?: return
        if (current.result != null || current.clock == null) return
        invalidateWork()
        val outcome = if (side == current.human) Outcome.LOSS else Outcome.WIN
        val position = current.game.position
        val ended = current.copy(clock = current.clock.ranOut(side), timedOut = side)
        if (!current.isFreePlay && !current.resultRecorded && !current.analysisUsed && current.returnToPuzzle == null) {
            recordLevel(current, outcome)
            recordLifetime(current, outcome)
        }
        if (current.savesProgress) {
            savedGames.clear()
            _saved.value = null
            if (!current.resultRecorded) archive(ended, resigned = false)
        }
        updateSession {
            it.copy(
                phase = Phase.GAME_OVER,
                result = GameResult(outcome, position.blackCount, position.whiteCount),
                resultRecorded = true,
                resigned = true,
                timedOut = side,
                clock = ended.clock,
                menuOpen = false,
                animation = null,
                hint = null,
                blunder = null,
                moveScores = null,
            )
        }
    }

    /** Keeps [clockJob] counting down exactly while a clock is running. */
    private fun watchClock() {
        val side = session?.clock?.running
        if (side == clockSide && (side == null || clockJob?.isActive == true)) return
        clockJob?.cancel()
        clockSide = side
        // Dispatched rather than run at once, so running out of time never lands in the middle of another change.
        clockJob = if (side == null) null else viewModelScope.launch(Dispatchers.Main) { countDown(side) }
    }

    /** Brings the clock up to date each time its seconds change, until [side]'s time runs out. */
    private suspend fun countDown(side: Disc) {
        while (true) {
            val clock = session?.clock?.takeIf { it.running == side } ?: return
            val left = clock.leftMs(side, now())
            if (left <= 0L) {
                timeUp(side)
                return
            }
            delay(GameClock.untilNextSecond(left))
            updateSession { it.copy(clock = it.clock?.settled(now())) }
        }
    }

    /** Turns the clock on, with full time from now, or off, for this game and the games after it. */
    fun setTimedGame(on: Boolean) {
        updateSettings { it.copy(timedGame = on) }
        val current = session ?: return
        if (!current.canBeTimed || (current.clock != null) == on) return
        updateSession { it.copy(clock = if (on) GameClock.ofSeconds(_settings.value.timedSeconds) else null) }
        persist()
    }

    /** Sets each player's time in timed games. A game with its clock on starts again from the new time. */
    fun setTimedSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(GameClock.MIN_SECONDS, GameClock.MAX_SECONDS)
        updateSettings { it.copy(timedSeconds = clamped) }
        val current = session ?: return
        val clock = current.clock ?: return
        if (current.result != null || clock.limitMs == clamped * GameClock.MS_PER_SECOND) return
        updateSession { it.copy(clock = GameClock.ofSeconds(clamped)) }
        persist()
    }

    private fun archive(current: GameSession, resigned: Boolean) {
        _archive.value = savedGames.archive(ArchivedGame(now(), resigned, current.toSaved().copy(resultRecorded = true)))
    }

    private fun GameSession.toSaved(): SavedGame =
        SavedGame(game, human, difficultyStop, resultRecorded, mode, hardcore, fromSetup, analysisUsed, clock?.stopped(now()), timedOut, hardcoreWholeGame)

    fun changeDifficulty(stop: Int) {
        val current = session ?: return
        if (stop == current.difficultyStop) return
        // A play test's level waits for the computer to be switched on, and nothing searching now depends on it.
        if (current.isPlayTest && !current.computerPlays) {
            updateSession { it.copy(difficultyStop = stop) }
            return
        }
        invalidateWork()
        updateSession {
            it.copy(difficultyStop = stop, hint = null, hardcoreWholeGame = it.hardcoreWholeGame && it.game.history.isEmpty())
        }
        persist()
        advance()
    }

    fun setMenuOpen(open: Boolean) {
        updateSession { it.copy(menuOpen = open) }
    }

    fun exitToMenu() {
        val current = session ?: return
        if (current.game.position.isGameOver) recordResult(current)
        persist()
        invalidateWork()
        val review = current.returnTo
        val puzzle = current.returnToPuzzle
        if (review != null) {
            _state.value = AppState.InReview(review)
            analyseGame()
            scoreReviewPositionIfWanted()
        } else if (puzzle != null) {
            _state.value = AppState.InPuzzles(puzzle)
        } else {
            engine.release()
            _state.value = AppState.OutOfGame()
        }
    }

    /**
     * Leaves for the main menu even from a board opened from a review or a puzzle. Such a board is a
     * play test that never counts or saves, so forgetting where it came from changes nothing else.
     */
    fun exitToMainMenu() {
        updateSession { it.copy(returnTo = null, returnToPuzzle = null) }
        exitToMenu()
    }

    fun requestHint() {
        val current = session ?: return
        if (current.phase != Phase.HUMAN_TURN || current.hintLoading || !current.assistsAllowed) return
        if (current.hint != null) {
            updateSession { it.copy(hint = null) }
            return
        }
        val alreadyBest = current.moveScores?.firstOrNull()?.square
        if (alreadyBest != null) {
            updateSession { it.copy(hint = alreadyBest) }
            return
        }
        if (current.scoringMoves) {
            // The scoring search answers this too, and running both would only slow each other down.
            updateSession { it.copy(hintLoading = true) }
            return
        }
        val expected = generation
        val position = current.game.position
        val limits = helperLimits(Difficulties.hintLimits())
        // The hint goes first; thinking on the player's turn picks up again once it is shown.
        stopPondering()
        updateSession { it.copy(hintLoading = true) }
        hintJob = viewModelScope.launch {
            val pick = picker.best(position, limits)
            if (expected != generation) return@launch
            updateSession {
                it.copy(
                    hint = pick.square,
                    hintLoading = false,
                    engineWarning = it.engineWarning || !pick.engineAvailable,
                )
            }
            ponderIfWanted()
        }
    }

    /**
     * Battery saver on or off. While it is on the engine never thinks on the player's turn, whose
     * searches of replies not played are thrown away, and searches on fewer threads.
     */
    fun onBatterySaverChanged(on: Boolean) {
        if (on == batterySaver) return
        batterySaver = on
        engine.setBatterySaver(on)
        syncPondering()
    }

    fun onAppBackground() {
        if (paused) return
        paused = true
        val checking = session?.reviewing == true
        invalidateWork()
        // The learning check runs again on return, so a mistake made just before leaving is still caught.
        if (checking) updateSession { it.copy(reviewing = true) }
        // The clock stopped as the app left, so the saved game keeps the time that was left then.
        if (session?.clock != null) persist()
    }

    fun onAppForeground() {
        if (!paused) return
        paused = false
        advance()
        analyseGame()
        scoreReviewPositionIfWanted()
        if (puzzles?.loading == true) makePuzzle()
    }

    fun openTutorial(returnTo: MenuScreen = MenuScreen.SETTINGS) {
        if (session == null) _state.value = AppState.InTutorial(TutorialState(returnTo = returnTo))
    }

    fun tutorialTap(square: Int) {
        val current = tutorial ?: return
        if (current.tapped || current.current.tapTargets and Squares.bit(square) == 0L) return
        val before = current.position
        val animation = flipAnimation(square, before.flips(square), before.sideToMove)
        updateTutorial { it.copy(position = before.play(square), tapped = true, animation = animation) }
    }

    /** The flip for a move, or null when the speed setting is Instant. */
    private fun flipAnimation(placed: Int, flips: Long, mover: Disc): FlipAnimation? {
        val speed = _settings.value.animationSpeed
        if (!speed.animates) return null
        return FlipAnimation(++nextAnimationId, placed, flips, mover, speed.flipMs, speed.staggerMs)
    }

    fun onTutorialAnimationFinished(id: Long) {
        updateTutorial { if (it.animation?.id == id) it.copy(animation = null) else it }
    }

    fun tutorialNext() {
        val current = tutorial ?: return
        if (!current.canContinue) return
        if (current.isLast) finishTutorial() else showTutorialStep(current.step + 1)
    }

    fun tutorialBack() {
        val current = tutorial ?: return
        if (current.step > 0) showTutorialStep(current.step - 1) else finishTutorial()
    }

    private fun showTutorialStep(step: Int) {
        updateTutorial { TutorialState(step, Tutorial.steps[step].position, returnTo = it.returnTo) }
    }

    fun finishTutorial() {
        val current = tutorial ?: return
        updateSettings { it.copy(tutorialSeen = true) }
        _state.value = AppState.OutOfGame(current.returnTo)
    }

    fun reviewFinishedGame() {
        val current = session ?: return
        if (current.result == null) return
        // A game is archived as it ends, so the newest archived game is this one unless it was not archived.
        val archivedAt = _archive.value.firstOrNull()?.takeIf { it.saved.game == current.game }?.whenMs
        reviewOpenedFrom = MenuScreen.MAIN
        openReview(current.game, current.human, current.mode, archivedAt)
    }

    fun reviewArchived(index: Int) {
        val archived = _archive.value.getOrNull(index) ?: return
        reviewOpenedFrom = MenuScreen.PAST_GAMES
        openReview(archived.saved.game, archived.saved.human, archived.saved.mode, archived.whenMs)
    }

    /** Stars or unstars the past game archived at [whenMs]. Favorites are kept beyond the usual 50 games. */
    fun setFavorite(whenMs: Long, favorite: Boolean) {
        _archive.value = savedGames.setFavorite(whenMs, favorite)
    }

    private fun openReview(game: Game, human: Disc, mode: GameMode, archivedAt: Long?) {
        invalidateWork()
        _state.value = AppState.InReview(GameReview(game, human, mode = mode, archivedAt = archivedAt))
        analyseGame()
        scoreReviewPositionIfWanted()
    }

    fun reviewSeek(cursor: Int) {
        updateReview { it.copy(cursor = cursor.coerceIn(0, it.plyCount)) }
        scoreReviewPositionIfWanted()
    }

    /**
     * Scores every legal move of the position at the review's cursor, once each, while its menu has
     * move scores on. Nothing is stopped for it: it waits its turn behind the review's own analysis.
     */
    private fun scoreReviewPositionIfWanted() {
        val state = _state.value as? AppState.InReview ?: return
        if (paused || !_settings.value.reviewMoveScores || reviewScoreJob?.isActive == true) return
        val cursor = state.review.cursor
        val position = state.review.position
        if (cursor in state.moveScores || position.isGameOver || position.mustPass) return
        val expected = generation
        val limits = Difficulties.scoreLimits(emptiesOf(position))
        reviewScoreJob = viewModelScope.launch {
            val legal = engine.scoreMoves(position, limits)
                ?.filter { position.isLegal(it.square) }
                ?.withSymmetricMovesEqual(position)
            if (expected != generation) return@launch
            reviewScoreJob = null
            if (legal == null) return@launch
            _state.update { if (it is AppState.InReview) it.copy(moveScores = it.moveScores + (cursor to legal)) else it }
            // The player may have moved on to another position while this one was scored.
            scoreReviewPositionIfWanted()
        }
    }

    /** Opens the position at the review's cursor on an analysis board, coming back here afterwards. */
    fun exploreFromReview() {
        invalidateWork()
        val review = gameReview ?: return
        val position = review.position
        if (position.isGameOver) return
        // Replaying from a past position is a play test, so whatever happens next never counts.
        startPlayTest(position, returnTo = review)
    }

    /** Picks the review's analysis up again after the engine failed partway. */
    fun retryAnalysis() {
        if (gameReview?.failed == true) analyseGame()
    }

    /** Leaves the review for where it was opened from, so a past game goes back to the list of them. */
    fun exitReview() {
        invalidateWork()
        engine.release()
        _state.value = AppState.OutOfGame(reviewOpenedFrom)
    }

    /** Leaves the review for the main menu, wherever it was opened from. */
    fun exitReviewToMainMenu() {
        reviewOpenedFrom = MenuScreen.MAIN
        exitReview()
    }

    private fun analyseGame() {
        val review = gameReview ?: return
        if (paused || analysisJob?.isActive == true) return
        val pending = review.pendingPlies
        if (pending.isEmpty()) {
            updateReview { it.copy(analysing = false) }
            return
        }
        val expected = generation
        val limits = Difficulties.analysisLimits()
        updateReview { it.copy(analysing = true, failed = false) }
        analysisJob = viewModelScope.launch {
            for (index in pending) {
                val ply = review.game.history[index]
                val result = (
                    engine.reviewMove(ply.before, limits, ply.square)
                        ?: if (expected == generation) engine.reviewMove(ply.before, limits, ply.square) else null
                    )?.withSymmetricMovesEqual(ply.before, ply.square)
                if (expected != generation) return@launch
                if (result == null || !ply.before.isLegal(result.best)) {
                    updateReview { it.copy(analysing = false, failed = true) }
                    return@launch
                }
                val easyWin = lastSearchSolved(ply.before) && MoveQuality.keepsEasyWin(result.playedScore, emptiesOf(ply.before) - 1)
                val assessment = MoveAssessment(result.best, result.bestScore, result.playedScore, easyWin)
                updateReview { it.copy(assessments = it.assessments + (index to assessment)) }
            }
            updateReview { it.copy(analysing = false) }
        }
    }

    /** Opens on today's daily puzzle. The practice levels keep what they showed when last left. */
    fun openPuzzles() {
        if (session != null) return
        refreshDailyWeek()
        _state.value = AppState.InPuzzles(PuzzleSession(level = PuzzleLevel.DAILY, day = today()))
        makePuzzle()
    }

    /** Shows [level], today's for the daily puzzle: the puzzle it showed when it was last left, or else a new one. */
    fun setPuzzleLevel(level: PuzzleLevel) {
        showPuzzleLevel(level, dailyDayFor(level))
    }

    /** Practises [kind] at the difficulty last chosen, whichever kind it was chosen for. */
    fun setPuzzleKind(kind: PuzzleKind) {
        val difficulty = practiceLevels(practiceLevel.kind).indexOf(practiceLevel)
        showPuzzleLevel(practiceLevels(kind).getOrElse(difficulty) { PuzzleLevel.of(kind) }, null)
    }

    /** Leaves the daily puzzle for practice, at the kind and difficulty last chosen there. */
    fun openPractice() {
        showPuzzleLevel(practiceLevel, null)
    }

    private fun showPuzzleLevel(level: PuzzleLevel, day: Long?) {
        val current = puzzles ?: return
        if (level == current.level && current.day == day && current.pastDays == null) return
        invalidateWork()
        shelve(current)
        if (level != PuzzleLevel.DAILY) practiceLevel = level
        val shelved = shelvedPuzzles[level]?.takeIf { it.day == day }
        updatePuzzles { shelved ?: PuzzleSession(level = level, day = day) }
        if (shelved == null) makePuzzle()
    }

    /** Keeps [current] to show again when its level is next chosen. One still being built is built again then. */
    private fun shelve(current: PuzzleSession) {
        if (current.puzzle == null) {
            shelvedPuzzles.remove(current.level)
        } else {
            shelvedPuzzles[current.level] = current.copy(pastDays = null, progress = null)
        }
    }

    private fun dailyDayFor(level: PuzzleLevel): Long? = if (level == PuzzleLevel.DAILY) today() else null

    /**
     * Swaps the puzzle on show for a new one. The daily puzzle is fixed for its day, so it stays. Once
     * every shipped puzzle at the level has been seen, the new one is built here.
     */
    fun nextPuzzle() {
        val current = puzzles ?: return
        invalidateWork()
        makePuzzle(avoid = current.puzzle?.position, fresh = true)
    }

    /**
     * Shows a puzzle at the level on show: the day's daily puzzle as shipped or as kept, or else the
     * next shipped puzzle, so a level opens at once. Only a day past the shipped ones, or a [fresh]
     * puzzle once every shipped one has been seen, is built here, which takes a little while.
     */
    private fun makePuzzle(avoid: Position? = null, fresh: Boolean = false) {
        val current = puzzles ?: return
        if (paused) return
        val expected = generation
        val level = current.level
        val day = if (level == PuzzleLevel.DAILY) current.day ?: today() else null
        updatePuzzles { PuzzleSession(level = it.level, day = day) }
        if (day != null) {
            knownDaily(day)?.let { daily ->
                showDaily(daily)
                return
            }
        } else {
            puzzleShelf?.next(level, again = !fresh, avoid = avoid)?.let { puzzle ->
                updatePuzzles { it.copy(puzzle = puzzle, loading = false, failed = false, progress = null) }
                return
            }
        }
        puzzleJob = viewModelScope.launch {
            val onProgress = { progress: PuzzleProgress ->
                if (expected == generation) updatePuzzles { it.copy(progress = progress) }
            }
            // A day's puzzle is built from its date alone, so every phone builds the same one.
            val puzzle = if (day != null) puzzleMaker.makeDaily(day, onProgress) else puzzleMaker.make(level, random, avoid, onProgress)
            if (expected != generation) return@launch
            if (day != null && puzzle != null) {
                val daily = DailyPuzzle(day, puzzle)
                saveDaily(daily)
                showDaily(daily)
            } else {
                // Rather than nothing, a practice build that found nothing shows the shipped puzzle seen longest ago, if there is one.
                val shown = puzzle ?: puzzleShelf?.takeIf { day == null }?.next(level, again = true, avoid = avoid)
                updatePuzzles { it.copy(puzzle = shown, loading = false, failed = shown == null, progress = null) }
            }
        }
    }

    /**
     * [day]'s puzzle with how it went here, or null if it has to be built. The shipped puzzle is
     * everyone's for that day, but a day already tried here with a puzzle built before the shipped
     * one existed keeps the puzzle it was tried with.
     */
    private fun knownDaily(day: Long): DailyPuzzle? {
        val stored = statsStore.loadDaily(day)
        val shipped = puzzleShelf?.daily(day) ?: return stored
        return when {
            stored == null -> DailyPuzzle(day, shipped)
            stored.puzzle.position == shipped.position -> stored.copy(puzzle = shipped)
            stored.attempt != PuzzleAttempt.UNTRIED -> stored
            else -> DailyPuzzle(day, shipped)
        }
    }

    /** A day's puzzle as it was left: a won one shows the win, and one whose answer was shown shows it again. */
    private fun showDaily(daily: DailyPuzzle) {
        val puzzle = daily.puzzle
        updatePuzzles {
            it.copy(
                puzzle = puzzle,
                loading = false,
                failed = false,
                progress = null,
                attempt = daily.attempt,
                ratingChange = daily.ratingChange.takeIf { daily.attempt != PuzzleAttempt.UNTRIED },
                guess = if (daily.attempt.won) puzzle.best.square else null,
                revealed = daily.attempt == PuzzleAttempt.SHOWN,
            )
        }
    }

    /**
     * Tries [square]. Until the puzzle is won the board stays open: a move that does not win is
     * explained and another can be tried straight away, even once the answer has been shown, which
     * trying a move hides again.
     */
    fun onPuzzleTapped(square: Int) {
        val current = puzzles ?: return
        val puzzle = current.puzzle ?: return
        if (current.solved || !puzzle.position.isLegal(square)) return
        settlePuzzle(current, puzzle, won = puzzle.wins(square))
        updatePuzzles { it.copy(guess = square, revealed = false) }
    }

    /** Back to the starting position for another go. Only a puzzle not yet settled can still move the rating. */
    fun retryPuzzle() {
        updatePuzzles { if (it.puzzle == null) it else it.copy(guess = null, revealed = false) }
    }

    /** Shows the answer, once the puzzle has had at least one guess. */
    fun revealPuzzle() {
        val current = puzzles ?: return
        val puzzle = current.puzzle ?: return
        if (!current.canReveal) return
        settlePuzzle(current, puzzle, won = null)
        updatePuzzles { it.copy(revealed = true) }
    }

    /**
     * Rates the attempt. The first move, or asking for the answer before any, is rated like a game
     * against the puzzle. A miss costs points once, and winning later without the answer wins back half
     * of them. Once won or shown, nothing changes. [won] is null when the answer is asked for.
     */
    private fun settlePuzzle(current: PuzzleSession, puzzle: Puzzle, won: Boolean?) {
        val before = _puzzleStats.value.rating
        val change = current.ratingChange ?: 0
        val attempt = when (current.attempt) {
            PuzzleAttempt.UNTRIED -> {
                statsStore.recordPuzzle(won == true, puzzle.rating)
                when (won) {
                    true -> PuzzleAttempt.SOLVED
                    false -> PuzzleAttempt.MISSED
                    null -> PuzzleAttempt.SHOWN
                }
            }
            PuzzleAttempt.MISSED -> when (won) {
                true -> {
                    statsStore.recordRecovery(-change / 2)
                    PuzzleAttempt.RECOVERED
                }
                false -> PuzzleAttempt.MISSED
                null -> PuzzleAttempt.SHOWN
            }
            else -> current.attempt
        }
        if (attempt == current.attempt) return
        _puzzleStats.value = statsStore.loadPuzzles()
        val ratingChange = change + _puzzleStats.value.rating - before
        val day = current.day
        if (day != null) {
            saveDaily(DailyPuzzle(day, puzzle, attempt, ratingChange))
            // Only today's puzzle keeps the daily streak going, and only when won without the answer.
            if (attempt.won && day == today()) _puzzleStats.value = statsStore.recordDailySolved(day)
        }
        updatePuzzles { it.copy(attempt = attempt, ratingChange = ratingChange) }
    }

    /** Opens the list of every day's puzzle back to the first, marking those tried and won. */
    fun openPastDailies() {
        val current = puzzles ?: return
        if (current.pastDays != null) return
        updatePuzzles { it.copy(pastDays = dailyDays()) }
    }

    /** Up to [count] days with a daily puzzle, from today back towards the first, with how each went. */
    private fun dailyDays(count: Int = Int.MAX_VALUE): List<DailyDay> {
        val stored = statsStore.loadDailies().associate { it.day to it.attempt }
        val last = today()
        return (last downTo DailyPuzzle.firstDay(last)).asSequence().take(count).map { DailyDay(it, stored[it]) }.toList()
    }

    private fun refreshDailyWeek() {
        _dailyWeek.value = dailyDays(DAILY_WEEK)
    }

    private fun saveDaily(daily: DailyPuzzle) {
        statsStore.saveDaily(daily, today())
        refreshDailyWeek()
    }

    fun closePastDailies() {
        updatePuzzles { it.copy(pastDays = null) }
    }

    /** Plays [day]'s puzzle, building it from its date if it was never opened. */
    fun playDaily(day: Long) {
        val current = puzzles ?: return
        val last = today()
        if (day > last || day < DailyPuzzle.firstDay(last)) return
        if (current.level == PuzzleLevel.DAILY && current.day == day && current.puzzle != null) {
            closePastDailies()
            return
        }
        invalidateWork()
        shelve(current)
        updatePuzzles { PuzzleSession(level = PuzzleLevel.DAILY, day = day) }
        makePuzzle()
    }

    /**
     * Plays the puzzle on as a game against strong play, once a move has been tried or the answer
     * shown. It starts from the puzzle's own position with the player to move, as the puzzle board
     * shows it: a move tried there was only marked, never played. Nothing is counted or saved, and
     * leaving comes back here.
     */
    fun playOutPuzzle() {
        val current = puzzles ?: return
        val puzzle = current.puzzle ?: return
        if (!current.canPlayOut) return
        val game = Game(puzzle.position)
        // Perfect play in an endgame, where the strongest level solves at once.
        val stop = if (puzzle.exact) Difficulties.MAX_STOP else PLAY_OUT_ESTIMATE_STOP
        // A play test against the engine: the player keeps the puzzle's side, nothing counts, and Exit returns here.
        beginSession(
            game,
            puzzle.position.sideToMove,
            stop,
            resultRecorded = false,
            fromSetup = true,
            analysisUsed = true,
            savesProgress = false,
            returnToPuzzle = current.copy(pastDays = null),
        )
    }

    fun exitPuzzles() {
        puzzles?.let(::shelve)
        invalidateWork()
        engine.release()
        _state.value = AppState.OutOfGame()
    }

    fun editorSetBrush(brush: Brush) {
        _editor.update { it.copy(brush = brush) }
    }

    fun editorSetSide(side: Disc) {
        _editor.update { it.copy(sideToMove = side, error = null) }
    }

    fun editorPaint(square: Int) {
        val bit = Squares.bit(square)
        _editor.update { editor ->
            val black = editor.black and bit.inv()
            val white = editor.white and bit.inv()
            when (editor.brush) {
                Brush.BLACK -> editor.copy(black = black or bit, white = white, error = null)
                Brush.WHITE -> editor.copy(black = black, white = white or bit, error = null)
                Brush.EMPTY -> editor.copy(black = black, white = white, error = null)
            }
        }
    }

    /** Puts [position] on the set-up board, for example one read from a photo, to check and correct there. */
    fun editorLoad(position: Position) {
        _editor.update { it.copy(black = position.black, white = position.white, sideToMove = position.sideToMove, error = null) }
        openScreen(MenuScreen.EDITOR)
    }

    fun editorReset() {
        _editor.update {
            it.copy(
                black = Position.START.black,
                white = Position.START.white,
                sideToMove = Position.START.sideToMove,
                error = null,
            )
        }
    }

    fun editorStart() {
        val editor = _editor.value
        val position = editor.position
        val error = position.setupError()
        if (error != null) {
            _editor.update { it.copy(error = error) }
            return
        }
        startPlayTest(position)
    }

    private fun applyMove(square: Int) {
        val current = session ?: return
        generation++
        if (hintJob?.isActive == true || scoreJob?.isActive == true) {
            hintJob?.cancel()
            scoreJob?.cancel()
            engine.stop()
        }
        hintJob = null
        scoreJob = null
        val game = current.game.play(square)
        // A search of exactly the position this move makes is left running for the engine's reply.
        handedOver = stopPondering(handOver = game.position)
        val animation = flipAnimation(square, game.history.last().flips, game.history.last().mover)
        val review = shouldReview(current, game)
        updateSession {
            it.copy(
                game = game,
                animation = animation,
                hint = null,
                hintLoading = false,
                phase = if (animation != null) Phase.ANIMATING else it.phase,
                reviewing = review,
                moveScores = null,
                mistakeUndone = false,
                scoringMoves = false,
                scoresExact = false,
                bestLine = emptyList(),
                engineThinkingSince = null,
            )
        }
        persist()
        if (review) startReview(current.game.position, square, current.moveScores, current.scoresExact)
        advance()
    }

    private fun shouldReview(before: GameSession, after: Game): Boolean {
        val position = before.game.position
        return !before.isFreePlay && !before.isPlayTest && before.assistsAllowed && _settings.value.learningMode &&
            position.sideToMove == before.human && position.legalSquares().size > 1 && !after.position.isGameOver
    }

    private fun startReview(position: Position, played: Int, scores: List<RankedMove>?, scoresExact: Boolean) {
        val expected = generation
        val limits = helperLimits(Difficulties.hintLimits())
        reviewJob = viewModelScope.launch {
            val fromScores = reviewFromScores(scores, played)
            val review = (
                fromScores
                    ?: engine.reviewMove(position, limits, played)
                    ?: if (expected == generation) engine.reviewMove(position, limits, played) else null
                )?.withSymmetricMovesEqual(position, played)
            if (expected != generation) return@launch
            reviewJob = null
            val exact = if (fromScores != null) scoresExact else lastSearchSolved(position)
            val blunder = review
                ?.takeIf { it.discsLost >= MoveQuality.MISTAKE_DISCS && it.best != played && position.isLegal(it.best) }
                // A move that still leaves an easy forced win is not worth stopping the game for.
                ?.takeUnless { exact && MoveQuality.keepsEasyWin(it.playedScore, emptiesOf(position) - 1) }
                ?.let {
                    val known = if (fromScores != null) scores else null
                    val checked = listOf(RankedMove(it.best, it.bestScore), RankedMove(played, it.playedScore))
                    Blunder(played, it.best, it.discsLost, known ?: checked, scored = known != null, exact)
                }
            updateSession { it.copy(reviewing = false, blunder = blunder) }
            advance()
        }
    }

    /** Scores the other moves the player had instead of a mistake, for the board to show while its card is up. */
    private fun scoreMistakeIfWanted() {
        val current = session ?: return
        val before = current.game.lastPly?.before ?: return
        if (current.blunder == null || current.blunder.scored || scoreJob?.isActive == true) return
        val expected = generation
        val limits = helperLimits(Difficulties.scoreLimits(emptiesOf(before)))
        scoreJob = viewModelScope.launch {
            // A stop aimed at an earlier search can land on this one, so a miss gets one retry.
            val scores = engine.scoreMoves(before, limits)
                ?: if (expected == generation) engine.scoreMoves(before, limits) else null
            if (expected != generation) return@launch
            val exact = engine.searchStatus()?.isExactSolve == true
            updateSession { it.copy(blunder = it.blunder?.withScores(before, scores, exact)) }
        }
    }

    /** Whether the search just finished solved [position] to the end, so a win it found is certain. */
    private fun lastSearchSolved(position: Position): Boolean =
        engine.searchStatus()?.let { it.isExactSolve && it.empties == emptiesOf(position) } == true

    private fun emptiesOf(position: Position): Int = Squares.COUNT - position.blackCount - position.whiteCount

    /** Saves a search when the move scores on the board already answer the question. */
    private fun reviewFromScores(scores: List<RankedMove>?, played: Int): MoveReview? {
        val best = scores?.firstOrNull() ?: return null
        val move = scores.firstOrNull { it.square == played } ?: return null
        return MoveReview(best.square, best.score, move.score)
    }

    private fun wantsScores(current: GameSession): Boolean {
        val settings = _settings.value
        if (current.isPlayTest) return current.tools.wantsScores
        return current.mode == GameMode.ANALYSIS ||
            (current.assistsAllowed && (settings.showMoveScores || settings.showEvalBar || current.showsScoresAfterMistake(settings)))
    }

    private fun scoreMovesIfWanted() {
        val current = session ?: return
        if (paused || !wantsScores(current) || current.phase != Phase.HUMAN_TURN) return
        if (current.moveScores != null || current.scoringMoves) return
        val expected = generation
        val position = current.game.position
        val empties = Squares.COUNT - position.blackCount - position.whiteCount
        val limits = helperLimits(Difficulties.scoreLimits(empties))
        // The scores go first; thinking on the player's turn picks up again once they are in.
        stopPondering()
        updateSession { it.copy(scoringMoves = true) }
        scoreJob = viewModelScope.launch {
            // A stop aimed at an earlier search can land on this one, so a miss gets one retry.
            val scores = engine.scoreMoves(position, limits)
                ?: if (expected == generation) engine.scoreMoves(position, limits) else null
            if (expected != generation) return@launch
            val status = engine.searchStatus()
            val exact = status?.isExactSolve == true
            // Each move is scored by its own search, so a later one can edge past an earlier one by a disc.
            val legal = scores?.filter { position.isLegal(it.square) }?.withSymmetricMovesEqual(position)
            val best = legal?.firstOrNull()?.score
            // A report from some other search, as when scoring failed, would show another position's line.
            val line = status?.line?.takeIf { legal != null && status.empties == empties && playsOut(position, it) }
            updateSession {
                it.copy(
                    evaluation = best?.let { score -> if (position.sideToMove == Disc.BLACK) score else -score } ?: it.evaluation,
                    bestLine = line.orEmpty(),
                    moveScores = legal,
                    scoringMoves = false,
                    scoresExact = legal != null && exact,
                    hint = if (it.hintLoading) legal?.firstOrNull()?.square else it.hint,
                    hintLoading = false,
                )
            }
            ponderIfWanted()
        }
    }

    /** Whether every move of [line] can be played in turn from [position], passes included. */
    private fun playsOut(position: Position, line: List<Int>): Boolean {
        var walk = position
        for (move in line) {
            walk = when {
                move == Squares.PASS && walk.mustPass -> walk.pass()
                walk.isLegal(move) -> walk.play(move)
                else -> return false
            }
        }
        return true
    }

    private fun advance() {
        if (paused) return
        val current = session ?: return
        if (current.animation != null || current.resigned) return
        if (current.reviewing || current.blunder != null) {
            updateSession { it.copy(phase = Phase.REVIEWING) }
            // A check stopped by the app going to the background starts again.
            val played = current.game.lastPly
            if (current.reviewing && reviewJob?.isActive != true && played != null) startReview(played.before, played.square, scores = null, scoresExact = false)
            scoreMistakeIfWanted()
            return
        }
        val position = current.game.position
        when {
            position.isGameOver -> finishGame(current)
            position.mustPass -> autoPass(current)
            current.isFreePlay || position.sideToMove == current.human -> {
                updateSession { it.copy(phase = Phase.HUMAN_TURN) }
                scoreMovesIfWanted()
                ponderIfWanted()
            }
            else -> startAiMove(current)
        }
    }

    private fun autoPass(current: GameSession) {
        val humanPassed = current.isFreePlay || current.game.position.sideToMove == current.human
        generation++
        updateSession { it.copy(game = current.game.pass()) }
        persist()
        if (humanPassed && passNoticeMs > 0L) {
            updateSession { it.copy(phase = Phase.PASSING) }
            val expected = generation
            passJob = viewModelScope.launch {
                delay(passNoticeMs)
                if (expected == generation) advance()
            }
        } else {
            advance()
        }
    }

    private fun startAiMove(current: GameSession) {
        if (searchJob?.isActive == true) return
        val expected = generation
        hurried = false
        updateSession { it.copy(phase = Phase.AI_THINKING, engineThinkingSince = now()) }
        val position = current.game.position
        val difficulty = Difficulties.forStop(current.difficultyStop)
        val diagnostics = _settings.value.showDiagnostics && current.assistsAllowed
        // The plan rolled when the player's turn began, so this move searches what pondering searched.
        val plan = nextMove?.takeIf { it.turn == current.game.lastPly?.before && it.stop == current.difficultyStop }?.plan
        nextMove = null
        val handover = handedOver?.takeIf {
            plan != null && it.position == position && it.limits == picker.searchLimits(position, difficulty, plan)
        }
        if (handover == null) stopPondering()
        if (diagnostics) updateSession { it.copy(engineReport = EngineReport(status = null)) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val startedNs = System.nanoTime()
            val watcher = if (diagnostics) watchSearch(expected) else null
            // The search started on the player's turn finishes here, and its answer is then known.
            val handed = try {
                handover?.result?.await()
            } catch (stopped: CancellationException) {
                ensureActive()
                null
            }
            if (handedOver === handover) handedOver = null
            val found = if (hurried && handed != null && position.isLegal(handed.move)) {
                Pick(handed.move, engineAvailable = true, source = MoveSource.HURRIED, status = handed.status)
            } else {
                picker.pick(position, difficulty, plan ?: picker.rollPlan(difficulty)) { hurried }
            }
            val pick = if (handover != null && found.source == MoveSource.PONDERED) found.copy(source = MoveSource.PONDER_CONTINUED) else found
            watcher?.cancel()
            val finalStatus = when {
                !diagnostics || pick.source in UNSEARCHED -> null
                pick.source in REMEMBERED -> pick.status
                else -> pick.status ?: engine.searchStatus()
            }
            val remainingMs = minAiDelayMs - (System.nanoTime() - startedNs) / NANOS_PER_MILLI
            if (remainingMs > 0L && !hurried) delay(remainingMs)
            if (expected != generation) return@launch
            searchJob = null
            predicted = pick.status?.line
                ?.takeIf { it.firstOrNull() == pick.square }
                ?.getOrNull(1)
                ?.let { reply -> position.play(pick.square) to reply }
            if (!pick.engineAvailable) updateSession { it.copy(engineWarning = true) }
            if (diagnostics) {
                updateSession { it.copy(engineReport = EngineReport(finalStatus, pick.source, pick.square, pick.bookBest)) }
            }
            applyMove(pick.square)
        }
        searchJob = job
        job.start()
    }

    /**
     * Plays the engine's best move so far instead of waiting for its search to finish. With no
     * move found yet it plays a quick positional choice, as when the engine is unavailable.
     */
    fun moveNow() {
        val current = session ?: return
        if (current.phase != Phase.AI_THINKING || searchJob?.isActive != true || hurried) return
        hurried = true
        engine.moveNow()
    }

    /** The longest the engine's move at [stop] should take on this phone, from the speed it has shown. */
    fun expectedThinkMs(stop: Int): Long {
        val difficulty = Difficulties.forStop(stop)
        return picker.speed.expectedMs(difficulty.limits(), difficulty.worstNodes)
    }

    /** Whether the engine thinks on the player's turn in this game, whatever its next move turns out to be. */
    private fun thinksAhead(current: GameSession): Boolean =
        current.mode == GameMode.VS_ENGINE && thinkAhead && !batterySaver &&
            expectedThinkMs(current.difficultyStop) > Difficulties.PONDER_ABOVE_MS

    /**
     * When the engine thinks on the player's turn, the hint, score and review searches take at least
     * its threads and hash, so the native engine keeps its hash table between theirs and its own.
     */
    private fun helperLimits(limits: SearchLimits): SearchLimits {
        val current = session ?: return limits
        if (!thinksAhead(current)) return limits
        val own = Difficulties.forStop(current.difficultyStop).limits()
        return limits.copy(threads = maxOf(limits.threads, own.threads), hashBits = maxOf(limits.hashBits, own.hashBits))
    }

    /** The engine's reply to the player's turn now, rolled once per turn, or null when it will not ponder. */
    private fun plannedMoveFor(current: GameSession): PlannedMove? {
        val position = current.game.position
        if (position.sideToMove != current.human || !thinksAhead(current)) return null
        val planned = nextMove
        if (planned != null && planned.turn == position && planned.stop == current.difficultyStop) return planned
        val plan = picker.rollPlan(Difficulties.forStop(current.difficultyStop))
        return PlannedMove(position, current.difficultyStop, plan).also { nextMove = it }
    }

    /**
     * Searches the positions after the player's likely replies, so the engine can answer at once.
     * It waits for the move scores and any hint, and stops after a few of the engine's longest moves.
     */
    private fun ponderIfWanted() {
        val current = session ?: return
        if (paused || ponderJob?.isActive == true || ponderSearch != null) return
        if (current.phase != Phase.HUMAN_TURN || current.scoringMoves || current.hintLoading || current.result != null) return
        val planned = plannedMoveFor(current) ?: return
        if (planned.finished) return
        val position = current.game.position
        val difficulty = Difficulties.forStop(planned.stop)
        val moveMs = expectedThinkMs(planned.stop)
        val budgetMs = moveMs * PONDER_BUDGET_MOVES
        val replies = ponderOrder(current)
        ponderingFor = planned
        updateSession { it.copy(pondering = true) }
        ponderJob = viewModelScope.launch {
            for (reply in replies) {
                val after = position.play(reply)
                val limits = picker.searchLimits(after, difficulty, planned.plan) ?: continue
                if (picker.isKnown(after, limits)) continue
                if (planned.spentMs + moveMs > budgetMs) break
                val startedMs = now()
                val search = viewModelScope.async { picker.ponder(after, limits) }
                ponderSearch = PonderSearch(after, limits, search)
                try {
                    search.join()
                } finally {
                    // A search stopped part way, for a hint say, still counts against the budget.
                    planned.spentMs += now() - startedMs
                }
                if (ponderSearch?.result === search) ponderSearch = null
            }
            planned.finished = true
            if (ponderingFor === planned) ponderingFor = null
            updateSession { it.copy(pondering = false) }
        }
    }

    /** The player's replies, most likely first: the one the engine expects, then by move score, then the rest. */
    private fun ponderOrder(current: GameSession): List<Int> {
        val position = current.game.position
        val expected = predicted?.takeIf { it.first == position }?.second
        val scored = current.moveScores.orEmpty().map { it.square }
        return (listOfNotNull(expected) + scored + position.legalSquares()).distinct().filter(position::isLegal)
    }

    /**
     * Stops thinking on the player's turn. A search of exactly [handOver] is left running and
     * returned, so the engine's move can finish it rather than start again.
     */
    private fun stopPondering(handOver: Position? = null): PonderSearch? {
        val running = ponderSearch
        ponderSearch = null
        ponderingFor = null
        ponderJob?.cancel()
        ponderJob = null
        handedOver?.let { if (it.result.isActive) cancelSearch(it) }
        handedOver = null
        if (session?.pondering == true) updateSession { it.copy(pondering = false) }
        if (running == null || !running.result.isActive) return null
        if (running.position == handOver) return running
        cancelSearch(running)
        return null
    }

    private fun cancelSearch(search: PonderSearch) {
        search.result.cancel()
        engine.stop()
    }

    /** Follows the setting being switched on or off. */
    private fun syncPondering() {
        val current = session ?: return
        val running = ponderingFor
        if (running != null && plannedMoveFor(current) !== running) stopPondering()
        ponderIfWanted()
    }

    private fun watchSearch(expected: Long): Job = viewModelScope.launch {
        while (isActive && expected == generation) {
            val status = picker.searchStatus()
            if (status?.running == true) updateSession { it.copy(engineReport = EngineReport(status)) }
            delay(DIAGNOSTICS_POLL_MS)
        }
    }

    private fun finishGame(current: GameSession) {
        if (current.result != null) return
        recordResult(current)
        // Play tests and puzzle play-outs are practice, so they stay out of the saved game and the past games.
        if (current.mode != GameMode.ANALYSIS && !current.isPlayTest && current.savesProgress) {
            savedGames.clear()
            _saved.value = null
            // A game taken back and finished again is still the one game.
            if (!current.resultRecorded) archive(current, resigned = false)
        }
        updateSession {
            it.copy(
                phase = Phase.GAME_OVER,
                result = it.game.resultFor(it.human),
                resultRecorded = true,
                hint = null,
            )
        }
    }

    private fun recordResult(current: GameSession) {
        // A two-player game adds to the totals but never to the record.
        if (current.mode == GameMode.TWO_PLAYER && !current.isPlayTest && current.savesProgress && !current.resultRecorded) {
            recordOtherGame(current.game)
            updateSession { it.copy(resultRecorded = true) }
            return
        }
        if (current.resultRecorded || current.isFreePlay || current.analysisUsed || current.returnToPuzzle != null) return
        val outcome = current.game.resultFor(current.human).outcome
        recordLevel(current, outcome)
        recordLifetime(current, outcome)
        updateSession { it.copy(resultRecorded = true) }
    }

    private fun recordOtherGame(game: Game) {
        val store = lifetimeStore ?: return
        _lifetime.value = store.recordOtherGame(game)
    }

    /**
     * Keeps a finished play test in Past games as a two-player game, Black against White whoever
     * played the moves, and adds it to the lifetime totals but not to the record.
     */
    fun saveAnalysisGame() {
        val current = session ?: return
        if (!current.canSaveAnalysis || current.analysisSaved) return
        val saved = current.toSaved().copy(
            human = Disc.BLACK,
            resultRecorded = true,
            mode = GameMode.TWO_PLAYER,
            hardcore = false,
            fromSetup = false,
            analysisUsed = false,
            clock = null,
            timedOut = null,
            hardcoreWholeGame = false,
        )
        _archive.value = savedGames.archive(ArchivedGame(now(), resigned = false, saved))
        recordOtherGame(current.game)
        updateSession { it.copy(analysisSaved = true) }
    }

    /** The by-level record keeps hardcore games only, so it shows what was beaten without help. */
    private fun recordLevel(current: GameSession, outcome: Outcome) {
        if (!current.hardcoreWholeGame) return
        statsStore.record(current.difficultyStop, outcome)
        _stats.value = statsStore.load()
    }

    private fun persist() {
        val current = session ?: return
        // Analysis boards and side trips from a review leave the saved game alone.
        if (!current.savesProgress) return
        // A game the player hasn't made a move in yet isn't offered to continue.
        if (current.result != null || current.game.position.isGameOver || !current.playerHasMoved) {
            savedGames.clear()
            _saved.value = null
            return
        }
        val saved = current.toSaved()
        savedGames.save(saved)
        _saved.value = saved
    }

    private fun invalidateWork() {
        generation++
        searchJob?.cancel()
        searchJob = null
        hintJob?.cancel()
        hintJob = null
        passJob?.cancel()
        passJob = null
        reviewJob?.cancel()
        reviewJob = null
        scoreJob?.cancel()
        scoreJob = null
        analysisJob?.cancel()
        analysisJob = null
        reviewScoreJob?.cancel()
        reviewScoreJob = null
        puzzleJob?.cancel()
        puzzleJob = null
        stopPondering()
        engine.stop()
        updateSession {
            it.copy(hintLoading = false, reviewing = false, scoringMoves = false, pondering = false, engineThinkingSince = null)
        }
        updateReview { it.copy(analysing = false) }
    }

    override fun onCleared() {
        invalidateWork()
        engine.release()
    }

    /** One search on the player's turn, kept so the engine's move can take it over. */
    private class PonderSearch(val position: Position, val limits: SearchLimits, val result: Deferred<SearchResult?>)

    /** The engine's reply to the player's turn in [turn], rolled ahead, and the pondering spent on it. */
    private class PlannedMove(val turn: Position, val stop: Int, val plan: MovePlan) {
        var spentMs = 0L
        var finished = false
    }

    companion object {
        const val DEFAULT_MIN_AI_DELAY_MS = 350L
        const val DEFAULT_PASS_NOTICE_MS = 1_400L
        private const val DIAGNOSTICS_POLL_MS = 200L
        private const val FRUIT_UNLOCK_STOP = 15

        /** Strong but quick: an estimated puzzle has too many empty squares for the strongest level to keep up. */
        private const val PLAY_OUT_ESTIMATE_STOP = 22
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val PREFS_NAME = "offline_othello"

        /** Pondering stops once it has used this many of the engine's own move times in one turn. */
        private const val PONDER_BUDGET_MOVES = 4

        /** Moves whose status is the remembered search's, not whatever the engine ran last. */
        private val REMEMBERED = setOf(
            MoveSource.PONDERED,
            MoveSource.PONDER_CONTINUED,
            MoveSource.SOLVED_EARLIER,
            MoveSource.REPEATED,
        )

        /** Moves found without a search, so the engine's latest report is about some other position. */
        private val UNSEARCHED = setOf(MoveSource.RANDOM, MoveSource.BOOK, MoveSource.ONLY_MOVE, MoveSource.SLIP)

        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    return AppViewModel(
                        engine = EdaxEngine(context),
                        settingsStore = SettingsStore(prefs),
                        savedGames = SavedGameStore(prefs),
                        statsStore = StatsStore(prefs),
                        lifetimeStore = LifetimeStatsStore(prefs),
                        openingBook = AssetOpeningBook.fromAssets(context),
                        puzzleShelf = PuzzleShelf({ PuzzleBank.fromAssets(context) }, prefs),
                    ) as T
                }
            }
    }
}
