package app.offlineothello.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.offlineothello.data.Settings
import app.offlineothello.game.BoardSymmetry
import app.offlineothello.game.Difficulties
import app.offlineothello.game.Disc
import app.offlineothello.game.GameResult
import app.offlineothello.game.GameMode
import app.offlineothello.game.MoveQuality
import app.offlineothello.game.Outcome
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.BoardPalette
import app.offlineothello.ui.theme.palette

internal val SCRIM = Color(0xB3000000)

/** Below this the full diagnostics panel would squeeze the board too small, so it scrolls instead. */
private val COMPACT_PANEL_BELOW = 720.dp

// The room kept under the board for what each kind of board can show there, as measured at the default text size.
private val STATUS_ROOM = 76.dp
private val CONTROLS_ROOM = 120.dp
private val DIAGNOSTICS_ROOM = 140.dp
private val COMPACT_DIAGNOSTICS_ROOM = 92.dp

/** What a card under the board needs besides its first line and its buttons: the gap above it and its padding. */
private val CARD_PADDING = 24.dp

/** The space above and below a button's label together. A button is never shorter than its touch height. */
private val BUTTON_PADDING = 16.dp
private val TOUCH_HEIGHT = 48.dp

/** The least a card's button label shrinks to. In dp, so that with large text it shrinks to fit rather than being cut. */
private val BUTTON_MIN_TEXT = 9.dp

/** The board never shrinks below this to make room under it; that part scrolls instead. */
private val MIN_BOARD_ROOM = 160.dp

/** How far the faded edge of a scrolled column reaches in. */
private val SCROLL_FADE = 20.dp

@Composable
fun GameScreen(session: GameSession, settings: Settings, viewModel: AppViewModel) {
    BackHandler {
        if (session.menuOpen) viewModel.setMenuOpen(false) else viewModel.exitToMenu()
    }

    val position = session.game.position
    val palette = settings.boardTheme.palette()
    val haptics = LocalHapticFeedback.current
    val animation = session.animation
    val clock = rememberFlipClock(animation, viewModel::onAnimationFinished)

    val playMoveSound = rememberMoveSound()
    val placed = session.game.history.count { !it.isPass }
    var heard by remember { mutableIntStateOf(placed) }
    LaunchedEffect(placed) {
        if (placed > heard && settings.sound) playMoveSound()
        heard = placed
    }

    val humanCanPlay = session.phase == Phase.HUMAN_TURN
    val assists = session.assistsAllowed
    val legalMoves = if (humanCanPlay) position.legalMoves() else 0L
    // A play test shows what its own switches ask for; a game follows the settings.
    val playTest = session.isPlayTest
    val tools = session.tools
    val scoresVisible = if (playTest) tools.scores else (settings.showMoveScores && assists) || session.mode == GameMode.ANALYSIS
    val evalBarVisible = if (playTest) tools.evalBar else (settings.showEvalBar && assists) || session.mode == GameMode.ANALYSIS
    // Engine details follow the setting everywhere, a play test included while the computer plays.
    val diagnosticsVisible = settings.showDiagnostics && !session.isFreePlay && assists
    // A play test can turn its computer on at any time, so its board keeps room for the details too.
    val diagnosticsPossible = settings.showDiagnostics && (playTest || !session.isFreePlay)
    val moveScores = if (scoresVisible && humanCanPlay) session.moveScores.orEmpty() else emptyList()
    val scoredSquares = moveScores.fold(0L) { bits, move -> bits or Squares.bit(move.square) }
    // A number on a square already says it is playable, and a dot behind it would only hide the number.
    // The dots only show the rules, so hardcore keeps them.
    val shownMoves = if (settings.showLegalMoves) legalMoves and scoredSquares.inv() else 0L
    val wave = rememberWipeoutWave(active = session.celebratesWipeout, origin = session.game.lastMove)
    val turn = session.boardTurn
    val turnRemaining = rememberBoardTurn(turn, viewModel::onBoardTurnFinished)
    // The result and learning mode's mistake card wait on the player, so they take the room under the board.
    val cardUp = session.result != null || session.blunder != null
    // Room for a card's first line, the result's title being the taller, and its buttons, which on an
    // analysis board include Save game. Taken from the text styles, as large text grows each size its own way.
    val typography = MaterialTheme.typography
    val cardRoom = with(LocalDensity.current) {
        // A label shrunk to fit its button keeps the line height of its smaller font, which large text grows the most.
        val buttons = maxOf(TOUCH_HEIGHT, BUTTON_PADDING + typography.labelLarge.lineHeight.value.dp * fontScale)
        CARD_PADDING + lineOf(typography.headlineSmall) + buttons * (if (playTest) 2 else 1)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactPanel = maxHeight < COMPACT_PANEL_BELOW
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
            ScoreHeader(session.asOnBoard(), palette)
            // Always takes its room, so turning the bar on or off never moves the board.
            EvaluationBar(session.evaluation, palette, shown = evalBarVisible)
            Spacer(Modifier.height(8.dp))
            // The board's size depends on the screen and on what this kind of board can show under it, never
            // on what shows there now, so nothing that comes or goes moves it. What is under it scrolls if it must.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val below = maxOf(
                    STATUS_ROOM +
                        (if (playTest) CONTROLS_ROOM else 0.dp) +
                        (if (!diagnosticsPossible) 0.dp else if (compactPanel) COMPACT_DIAGNOSTICS_ROOM else DIAGNOSTICS_ROOM),
                    cardRoom,
                )
                val boardHeight = minOf(maxWidth, (maxHeight - below).coerceAtLeast(minOf(MIN_BOARD_ROOM, maxHeight)))
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.height(boardHeight).fillMaxWidth()) {
                        BoardFrame(showCoordinates = settings.showCoordinates, alignment = Alignment.TopCenter) {
                            BoardCanvas(
                                position = position,
                                palette = palette,
                                legalMoves = shownMoves,
                                lastMove = if (settings.showLastMove) session.game.lastMove else null,
                                hint = session.blunder?.takeIf { it.showBetter }?.better ?: session.hint,
                                animation = animation,
                                clock = clock,
                                wave = wave,
                                // The deeper yellow on pale boards such as Sketch and Fruit, so the border always shows.
                                outline = if (!playTest) null else if (palette.board.luminance() > 0.5f) PLAY_TEST_ON_LIGHT else PLAY_TEST_ON_DARK,
                                modifier = Modifier.turning(turn, turnRemaining),
                            )
                            session.betterMoveView?.let { BetterMoveBoard(it, palette) }
                            // The scores turn with the board; the labels around it stay where they are.
                            MoveScoreLabels(moveScores, palette, Modifier.turning(turn, turnRemaining))
                            CellGrid(
                                tagPrefix = "cell",
                                clickLabel = "Play here",
                                isEnabled = { legalMoves and Squares.bit(it) != 0L && !session.menuOpen },
                                describe = { square ->
                                    val score = moveScores.firstOrNull { it.square == square }?.score
                                    describeSquare(position, square, legalMoves and Squares.bit(square) != 0L) +
                                        if (score != null) ", scores ${signedScore(score)}" else ""
                                },
                                onCell = { square ->
                                    if (settings.haptics) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    viewModel.onCellTapped(square)
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // A card has the room to itself and fits its buttons into it, so it never scrolls them out of
                    // sight. Without one, the analysis controls and engine details come first and all of it scrolls.
                    val scroll = rememberScrollState()
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .then(if (cardUp) Modifier else Modifier.scrollFade(scroll).verticalScroll(scroll)),
                    ) {
                        if (playTest && !cardUp) {
                            AnalysisControls(session, viewModel)
                            Spacer(Modifier.height(8.dp))
                        }
                        if (diagnosticsVisible && !cardUp) {
                            EngineDiagnosticsPanel(
                                report = session.engineReport,
                                thinking = session.phase == Phase.AI_THINKING,
                                compact = compactPanel,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        // At levels this phone may take a while over, the player can hurry the engine or go and lower the level.
                        val longThinks = !session.isFreePlay && viewModel.expectedThinkMs(session.difficultyStop) > LONG_THINK_MS
                        StatusPanel(session, scoresVisible, longThinks, viewModel)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            ActionBar(session, viewModel)
        }
        SuperMoveCelebration(session.superMove, settings, viewModel::onSuperMoveShown)
        if (session.menuOpen) {
            InGameMenu(session, settings, viewModel)
        }
    }
}

@Composable
private fun ScoreHeader(session: GameSession, palette: BoardPalette) {
    val position = session.game.position
    val active = if (session.phase == Phase.GAME_OVER) null else position.sideToMove
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ScoreChip(
                side = Disc.BLACK,
                count = position.blackCount,
                who = playerName(session, Disc.BLACK),
                active = active == Disc.BLACK,
                thinkingAhead = session.pondering && !session.isFreePlay && session.human != Disc.BLACK,
                palette = palette,
                tag = "score_black",
                modifier = Modifier.weight(1f),
            )
            ScoreChip(
                side = Disc.WHITE,
                count = position.whiteCount,
                who = playerName(session, Disc.WHITE),
                active = active == Disc.WHITE,
                thinkingAhead = session.pondering && !session.isFreePlay && session.human != Disc.WHITE,
                palette = palette,
                tag = "score_white",
                modifier = Modifier.weight(1f),
            )
        }
        TimedClocks(session)
        Spacer(Modifier.height(4.dp))
        Text(
            text = when {
                // The yellow border and this word say it is analysis; the computer and its level are under the board.
                session.isPlayTest -> "Analysis"
                session.mode == GameMode.VS_ENGINE -> Difficulties.forStop(session.difficultyStop).label +
                    if (session.hardcore) " · Hardcore" else ""
                session.mode == GameMode.TWO_PLAYER -> "Two players"
                else -> "Analysis board"
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (session.isPlayTest) playTestColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag("game_difficulty"),
        )
    }
}

private fun playerName(session: GameSession, side: Disc): String = when {
    session.isFreePlay -> side.label
    side == session.human -> "You"
    else -> "Engine"
}

/**
 * Black's share runs in from the left, under Black's score, and reaches the ends at [EVAL_BAR_RANGE]
 * discs. When not [shown] it is invisible and hidden from TalkBack, but still takes its room.
 */
@Composable
private fun EvaluationBar(evaluation: Int?, palette: BoardPalette, shown: Boolean) {
    val score = evaluation ?: 0
    val target = (0.5f + score.coerceIn(-EVAL_BAR_RANGE, EVAL_BAR_RANGE) / (2f * EVAL_BAR_RANGE))
    val blackShare by animateFloatAsState(target, label = "evaluation")
    val shape = RoundedCornerShape(4.dp)
    val description = when {
        evaluation == null -> "Evaluation not ready"
        score > 0 -> "Black is ahead by about $score discs"
        score < 0 -> "White is ahead by about ${-score} discs"
        else -> "The position is even"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .then(
                if (shown) {
                    Modifier.semantics(mergeDescendants = true) { contentDescription = description }
                } else {
                    Modifier.alpha(0f).clearAndSetSemantics { }
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The outline keeps Black's share visible against the dark background.
        Canvas(
            Modifier
                .weight(1f)
                .height(10.dp)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .testTag("evaluation_bar"),
        ) {
            drawRect(palette.whiteDisc)
            drawRect(palette.blackDisc, size = Size(size.width * blackShare, size.height))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                evaluation == null -> "…"
                score > 0 -> "Black +$score"
                score < 0 -> "White +${-score}"
                else -> "Even"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("evaluation_label"),
        )
    }
}

@Composable
internal fun ScoreChip(
    side: Disc,
    count: Int,
    who: String,
    active: Boolean,
    thinkingAhead: Boolean,
    palette: BoardPalette,
    tag: String,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val edge = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Row(
        modifier
            .background(MaterialTheme.colorScheme.surface, shape)
            .border(if (active) 2.dp else 1.dp, edge, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DiscIcon(side, palette, Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$count",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(tag),
        )
        Spacer(Modifier.weight(1f))
        if (thinkingAhead) {
            // The engine searching its next move while it is the player's turn.
            Canvas(
                Modifier
                    .padding(end = 6.dp)
                    .size(8.dp)
                    .semantics { contentDescription = "Thinking ahead" }
                    .testTag("thinking_ahead"),
            ) { drawCircle(THINKING_AHEAD_DOT) }
        }
        Text(who, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun StatusPanel(
    session: GameSession,
    scoresVisible: Boolean,
    longThinks: Boolean,
    viewModel: AppViewModel,
) {
    val result = session.result
    // Read out as it changes, so TalkBack users hear the engine's turn, passes, warnings and the result.
    Column(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val blunder = session.blunder
        when {
            result != null -> ResultCard(result, session, viewModel)
            blunder != null -> BlunderCard(blunder, viewModel)
            else -> StatusLines(session, scoresVisible, if (longThinks) viewModel::moveNow else null)
        }
    }
}

@Composable
private fun BlunderCard(blunder: Blunder, viewModel: AppViewModel) {
    ButtonCard(
        tag = "blunder_card",
        buttons = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Show better looks back at the board before the move; Show my move comes back to it as it is.
                OutlinedButton(
                    onClick = if (blunder.showBetter) viewModel::hideBetterMove else viewModel::showBetterMove,
                    modifier = Modifier.weight(1f).testTag(if (blunder.showBetter) "hide_better_move" else "show_better_move"),
                    contentPadding = ActionButtonPadding,
                ) { NarrowLabel(if (blunder.showBetter) "Show my move" else "Show better") }
                Button(
                    onClick = viewModel::takeBackBlunder,
                    modifier = Modifier.weight(1f).testTag("take_back_blunder"),
                    contentPadding = ActionButtonPadding,
                ) { NarrowLabel("Take back") }
                OutlinedButton(
                    onClick = viewModel::keepBlunderedMove,
                    modifier = Modifier.weight(1f).testTag("keep_blunder"),
                    contentPadding = ActionButtonPadding,
                ) { NarrowLabel("Keep move") }
            }
        },
    ) {
        // The verdict and what the move cost share a line where they fit.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                text = MoveQuality.of(blunder.discsLost).label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.alignByBaseline().testTag("blunder_quality"),
            )
            Text(
                text = "${Squares.name(blunder.played).uppercase()} costs you about ${blunder.discsLost} discs.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.alignByBaseline().testTag("blunder_text"),
            )
        }
        if (blunder.showBetter) {
            // Should the card have to scroll, the answer the player just asked for is what it shows.
            val answer = remember { BringIntoViewRequester() }
            LaunchedEffect(Unit) { answer.bringIntoView() }
            Column(
                Modifier.fillMaxWidth().bringIntoViewRequester(answer),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "${Squares.name(blunder.better).uppercase()} was the better move.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("better_move_text"),
                )
                Text(
                    text = "Shown before your move, with its flips picked out",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("better_move_note"),
                )
            }
        }
    }
}

/**
 * A card under the board with its [buttons] at the foot, always in view. Should the room under the
 * board be too short for all of its [text], the text scrolls inside the card, faded at the edge it is
 * cut at so the player can see there is more, while the buttons stay where they are.
 */
@Composable
private fun ButtonCard(tag: String, buttons: @Composable () -> Unit, text: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(tag)) {
        // Less padding below, where the buttons' own touch margin already leaves a gap.
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)) {
            val scroll = rememberScrollState()
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().scrollFade(scroll).verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = text,
            )
            Spacer(Modifier.height(4.dp))
            buttons()
        }
    }
}

/**
 * The height of a line of [style]. Large text grows a line with its font size, which grows less than
 * the font setting for the larger sizes, so this goes by the font size rather than the line height.
 */
private fun Density.lineOf(style: TextStyle): Dp = style.fontSize.toDp() * (style.lineHeight.value / style.fontSize.value)

/**
 * Text for a button that shares its row with others. It may shrink below [FittedLabel]'s usual floor,
 * so that with large text it still fits its share of the row rather than being cut.
 */
@Composable
internal fun NarrowLabel(text: String) = FittedLabel(text, with(LocalDensity.current) { BUTTON_MIN_TEXT.toSp() })

/** Fades whichever edge of a scrolled column has more beyond it, so a line cut there reads as more to scroll to. */
internal fun Modifier.scrollFade(scroll: ScrollState): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        // A short column, such as a card's text on a small phone, keeps most of its height clear.
        val fade = SCROLL_FADE.toPx().coerceAtMost(size.height / 4f)
        if (scroll.canScrollBackward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = fade),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstIn,
            )
        }
        if (scroll.canScrollForward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - fade, endY = size.height),
                topLeft = Offset(0f, size.height - fade),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstIn,
            )
        }
    }

@Composable
private fun StatusLines(session: GameSession, scoresVisible: Boolean, onMoveNow: (() -> Unit)?) {
    val passed = session.passNotice
    if (passed != null) {
        Text(
            text = "${passed.label} has no legal moves and passes.",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("pass_notice"),
        )
        Spacer(Modifier.height(4.dp))
    }
    if (session.phase == Phase.AI_THINKING) {
        Row(
            Modifier.testTag("thinking"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Thinking…")
        }
        if (onMoveNow != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onMoveNow, modifier = Modifier.testTag("move_now")) { Text("Move now") }
                Text(
                    text = if (session.isPlayTest) "Taking long? Lower the level below the board." else "Taking long? Lower the level from Menu.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("long_think_note"),
                )
            }
        }
    } else if (session.phase == Phase.REVIEWING) {
        Row(
            Modifier.testTag("reviewing"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Checking your move…")
        }
    } else if (session.phase == Phase.HUMAN_TURN) {
        val turn = if (session.isFreePlay) "${session.game.position.sideToMove.label} to move" else "Your move"
        Text(turn, modifier = Modifier.testTag("status_text"))
        val scoreNote = when {
            !scoresVisible -> null
            session.scoringMoves -> "Scoring moves…"
            session.moveScores != null && session.scoresExact -> "Exact scores: perfect play to the end"
            session.moveScores != null -> "Predicted final disc margin"
            else -> null
        }
        if (scoreNote != null) {
            Text(
                text = scoreNote,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("score_note"),
            )
        }
    }
    if (session.engineWarning) {
        Text(
            text = "Engine unavailable, using a simple fallback.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("engine_warning"),
        )
    }
}

@Composable
private fun ResultCard(result: GameResult, session: GameSession, viewModel: AppViewModel) {
    ButtonCard(
        tag = "result_card",
        buttons = { ResultButtons(session, viewModel) },
    ) {
        // The score sits beside the title where it fits, and under it where it does not.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                text = when {
                    session.timedOut != null -> session.outOfTimeTitle(session.timedOut)
                    session.resigned -> "You resigned"
                    session.celebratesWipeout && session.isFreePlay ->
                        "Total eclipse! ${if (result.black > result.white) "Black" else "White"} wins"
                    session.celebratesWipeout -> "Total eclipse!"
                    session.isFreePlay && result.black > result.white -> "Black wins!"
                    session.isFreePlay && result.white > result.black -> "White wins!"
                    result.outcome == Outcome.WIN -> "You win!"
                    result.outcome == Outcome.LOSS -> "You lose"
                    else -> "It's a draw"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.alignByBaseline().testTag("result_title"),
            )
            Text(
                text = "Black ${result.black} – White ${result.white}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.alignByBaseline().testTag("result_score"),
            )
        }
        val unlocked by viewModel.unlockedThemes.collectAsStateWithLifecycle()
        if (unlocked.isNotEmpty()) {
            Text(
                text = themesUnlockedText(unlocked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp).testTag("result_theme_unlocked"),
            )
        }
        if (session.canSaveAnalysis && session.analysisSaved) {
            Text(
                text = "Saved to Past games",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp).testTag("analysis_saved"),
            )
        }
    }
}

@Composable
private fun ResultButtons(session: GameSession, viewModel: AppViewModel) {
    Column(Modifier.fillMaxWidth()) {
        if (session.canSaveAnalysis && !session.analysisSaved) {
            OutlinedButton(
                onClick = viewModel::saveAnalysisGame,
                modifier = Modifier.fillMaxWidth().testTag("save_analysis_game"),
            ) { Text("Save game") }
        }
        val back = backLabel(session)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = viewModel::restart,
                modifier = Modifier.weight(1f).testTag("play_again_button"),
                contentPadding = ActionButtonPadding,
            ) { NarrowLabel("Play again") }
            // A board opened from a review or a puzzle goes back there instead, with room for the main menu too.
            if (session.mode != GameMode.ANALYSIS && back == null) {
                OutlinedButton(
                    onClick = viewModel::reviewFinishedGame,
                    modifier = Modifier.weight(1f).testTag("review_game_button"),
                    contentPadding = ActionButtonPadding,
                ) { NarrowLabel("Review") }
            }
            // The action bar's Menu opens the game menu, so this one says where it really goes.
            OutlinedButton(
                onClick = viewModel::exitToMenu,
                modifier = Modifier.weight(1f).testTag("result_menu_button"),
                contentPadding = ActionButtonPadding,
            ) { NarrowLabel(back ?: "Main menu") }
            if (back != null) {
                OutlinedButton(
                    onClick = viewModel::exitToMainMenu,
                    modifier = Modifier.weight(1f).testTag("result_main_menu"),
                    contentPadding = ActionButtonPadding,
                ) { NarrowLabel("Main menu") }
            }
        }
    }
}

@Composable
private fun ActionBar(session: GameSession, viewModel: AppViewModel) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = viewModel::undo,
            // While the mistake card is up its Take back does this, so the card's choice is the only one.
            enabled = session.canUndo && session.blunder == null,
            modifier = Modifier.weight(1f).testTag("undo_button"),
            contentPadding = ActionButtonPadding,
        ) { FittedLabel("Undo") }
        if (session.mode == GameMode.ANALYSIS || session.isPlayTest) {
            OutlinedButton(
                onClick = viewModel::redo,
                enabled = session.phase == Phase.HUMAN_TURN && session.redo.isNotEmpty(),
                modifier = Modifier.weight(1f).testTag("redo_button"),
                contentPadding = ActionButtonPadding,
            ) { FittedLabel("Redo") }
        }
        if (session.mode != GameMode.ANALYSIS || session.isPlayTest) {
            OutlinedButton(
                onClick = viewModel::requestHint,
                enabled = session.phase == Phase.HUMAN_TURN && !session.hintLoading && session.assistsAllowed,
                modifier = Modifier.weight(1f).testTag("hint_button"),
                contentPadding = ActionButtonPadding,
            ) { FittedLabel(if (session.hintLoading) "…" else if (session.hint != null) "Hide" else "Hint") }
        }
        // Styled like its neighbours, so the bar has no one button standing out.
        OutlinedButton(
            onClick = { viewModel.setMenuOpen(true) },
            modifier = Modifier.weight(1f).testTag("menu_button"),
            contentPadding = ActionButtonPadding,
        ) { FittedLabel("Menu") }
    }
}

/** Where the exit control of a board opened from a review or a puzzle goes, or null for any other game. */
private fun backLabel(session: GameSession): String? = when {
    session.returnTo != null -> "Back to review"
    session.returnToPuzzle != null -> "Back to puzzle"
    else -> null
}

@Composable
private fun AssistSwitches(session: GameSession, settings: Settings, viewModel: AppViewModel) {
    // An old analysis board always shows its scores and bar, so it has nothing to switch.
    if (session.mode == GameMode.ANALYSIS && !session.isPlayTest) return
    val assists = session.assistsAllowed
    val lockedNote = HARDCORE_LOCKED_NOTE
    Text(
        text = "Assists",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
    // Learning mode checks moves in counted games, which a play test never is.
    if (!session.isFreePlay && !session.isPlayTest) {
        SwitchRow(
            label = "Learning mode",
            description = if (assists) LEARNING_MODE_DESCRIPTION else lockedNote,
            checked = settings.learningMode && assists,
            tag = "menu_learning_mode",
            enabled = assists,
        ) { on -> viewModel.updateSettings { it.copy(learningMode = on) } }
    }
    if (session.isPlayTest) {
        // The same switches as in a game, but kept for this play test alone and on from the start.
        SwitchRow(
            label = "Move scores",
            description = MOVE_SCORES_DESCRIPTION,
            checked = session.tools.scores,
            tag = "menu_move_scores",
        ) { on -> viewModel.setPlayTestTools { it.copy(scores = on) } }
        SwitchRow(
            label = "Evaluation bar",
            description = EVAL_BAR_DESCRIPTION,
            checked = session.tools.evalBar,
            tag = "menu_eval_bar",
        ) { on -> viewModel.setPlayTestTools { it.copy(evalBar = on) } }
    } else {
        SwitchRow(
            label = "Move scores",
            description = if (assists) MOVE_SCORES_DESCRIPTION else lockedNote,
            checked = settings.showMoveScores && assists,
            tag = "menu_move_scores",
            enabled = assists,
        ) { on -> viewModel.updateSettings { it.copy(showMoveScores = on) } }
        SwitchRow(
            label = "Evaluation bar",
            description = if (assists) EVAL_BAR_DESCRIPTION else lockedNote,
            checked = settings.showEvalBar && assists,
            tag = "menu_eval_bar",
            enabled = assists,
        ) { on -> viewModel.updateSettings { it.copy(showEvalBar = on) } }
    }
}

/** The yellow that marks a play test: its board border and its label. */
@Composable
fun playTestColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() > 0.5f) PLAY_TEST_ON_LIGHT else PLAY_TEST_ON_DARK

private val PLAY_TEST_ON_DARK = Color(0xFFFFC857)
private val PLAY_TEST_ON_LIGHT = Color(0xFFB06A00)

/**
 * Analysis mode's controls under the board: the computer opponent, with its level always shown
 * below it so the switch never moves, and buttons that rotate and mirror the board. The level
 * belongs to this play test alone. Everything the board shows is switched from the game menu.
 */
@Composable
private fun AnalysisControls(session: GameSession, viewModel: AppViewModel) {
    var chosenStop by remember(session.difficultyStop) { mutableIntStateOf(session.difficultyStop) }
    val on = session.computerPlays
    Column(Modifier.fillMaxWidth().testTag("analysis_controls")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The whole row is the switch, so TalkBack reads the name with it and a tap on the text works too.
            Row(
                Modifier
                    .weight(1f)
                    .toggleable(
                        value = on,
                        enabled = session.canToggleComputer,
                        role = Role.Switch,
                        onValueChange = viewModel::setComputerPlays,
                    )
                    .testTag("computer_opponent"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(checked = on, onCheckedChange = null, enabled = session.canToggleComputer)
                Spacer(Modifier.width(12.dp))
                Text("Computer opponent", style = MaterialTheme.typography.titleSmall)
            }
            BoardTurnButton(BoardSymmetry.ROTATE, "Rotate board 90 degrees clockwise", "rotate_board", session.canTurnBoard, viewModel)
            BoardTurnButton(BoardSymmetry.MIRROR, "Mirror board left to right", "mirror_board", session.canTurnBoard, viewModel)
        }
        // Greyed while the computer is off, but still slidable so its level can be picked first.
        Column(Modifier.fillMaxWidth().alpha(if (on) 1f else LEVEL_OFF_ALPHA)) {
            Text(
                text = Difficulties.forStop(chosenStop).label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("analysis_level"),
            )
            DifficultyPicker(
                stop = chosenStop,
                onStopChange = { chosenStop = it },
                onFinished = { viewModel.changeDifficulty(chosenStop) },
                tag = "analysis_level_slider",
            )
        }
    }
}

/** A small drawn symbol for rotating or mirroring the board, drawn rather than taken from a font. */
@Composable
private fun BoardTurnButton(symmetry: BoardSymmetry, description: String, tag: String, enabled: Boolean, viewModel: AppViewModel) {
    IconButton(
        onClick = { viewModel.turnBoard(symmetry) },
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = description }.testTag(tag),
    ) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val stroke = 2.dp.toPx()
            when (symmetry) {
                BoardSymmetry.ROTATE -> drawRotateSymbol(color, stroke)
                BoardSymmetry.MIRROR -> drawMirrorSymbol(color, stroke)
            }
        }
    }
}

/** Three quarters of a circle running clockwise from the top, with an arrowhead at its end. */
private fun DrawScope.drawRotateSymbol(color: Color, stroke: Float) {
    val radius = size.minDimension * 0.34f
    val arc = Rect(center, radius)
    drawArc(color, startAngle = 270f, sweepAngle = 270f, useCenter = false, topLeft = arc.topLeft, size = arc.size, style = Stroke(stroke, cap = StrokeCap.Round))
    // The arc ends at the left, heading up, so the head points up there.
    val tip = Offset(center.x - radius, center.y - radius * 0.62f)
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x - radius * 0.5f, tip.y + radius * 0.55f)
        lineTo(tip.x + radius * 0.5f, tip.y + radius * 0.55f)
        close()
    }
    drawPath(head, color)
}

/** A dashed upright line between a filled triangle and its outlined mirror image. */
private fun DrawScope.drawMirrorSymbol(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    drawLine(
        color,
        Offset(w / 2f, h * 0.08f),
        Offset(w / 2f, h * 0.92f),
        strokeWidth = stroke * 0.75f,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(h * 0.1f, h * 0.07f)),
    )
    val gap = w * 0.1f
    val left = Path().apply {
        moveTo(w / 2f - gap, h * 0.2f)
        lineTo(w / 2f - gap, h * 0.8f)
        lineTo(w * 0.06f, h * 0.8f)
        close()
    }
    val right = Path().apply {
        moveTo(w / 2f + gap, h * 0.2f)
        lineTo(w / 2f + gap, h * 0.8f)
        lineTo(w * 0.94f, h * 0.8f)
        close()
    }
    drawPath(left, color)
    drawPath(right, color, style = Stroke(stroke * 0.75f, join = StrokeJoin.Round))
}

private val ActionButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
private val THINKING_AHEAD_DOT = Color(0xFF6CCFC4)

/** Moves the engine may take longer than this over get a Move now button. */
private const val LONG_THINK_MS = 3_000L
private const val EVAL_BAR_RANGE = 24

/** How faint the computer's level is while the computer is off, as for a switched-off setting. */
private const val LEVEL_OFF_ALPHA = 0.5f

@Composable
private fun InGameMenu(session: GameSession, settings: Settings, viewModel: AppViewModel) {
    var chosenStop by remember(session.difficultyStop) { mutableIntStateOf(session.difficultyStop) }
    val shown = Difficulties.forStop(chosenStop)
    var confirmResign by remember { mutableStateOf(false) }
    var confirmRestart by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(SCRIM)
            .clickable(interactionSource = null, indication = null) { viewModel.setMenuOpen(false) }
            .testTag("menu_scrim"),
    ) {
        Card(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .clickable(interactionSource = null, indication = null) {},
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Game menu", style = MaterialTheme.typography.titleLarge)
                // Undo is in the action bar under the board, so the menu leaves it out.
                OutlinedButton(
                    onClick = {
                        // Only a game in progress has anything to lose.
                        if (session.result == null && session.game.history.any { !it.isPass }) {
                            confirmRestart = true
                        } else {
                            viewModel.restart()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("menu_restart"),
                ) { Text("Restart game") }
                if (!session.isFreePlay && !session.isPlayTest && session.result == null) {
                    OutlinedButton(
                        onClick = { confirmResign = true },
                        modifier = Modifier.fillMaxWidth().testTag("menu_resign"),
                    ) { Text("Resign") }
                }
                val back = backLabel(session)
                OutlinedButton(
                    onClick = viewModel::exitToMenu,
                    modifier = Modifier.fillMaxWidth().testTag("menu_exit"),
                ) { Text(back ?: "Return to main menu") }
                if (back != null) {
                    OutlinedButton(
                        onClick = viewModel::exitToMainMenu,
                        modifier = Modifier.fillMaxWidth().testTag("menu_main_menu"),
                    ) { Text("Main menu") }
                }

                // Analysis mode keeps its difficulty on the screen itself, and hardcore does not apply there.
                if (!session.isFreePlay && !session.isPlayTest) {
                    Text(
                        text = "Difficulty: ${shown.label}",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp).testTag("menu_difficulty_name"),
                    )
                    DifficultyPicker(
                        stop = chosenStop,
                        onStopChange = { chosenStop = it },
                        onFinished = { viewModel.changeDifficulty(chosenStop) },
                        tag = "menu_difficulty_slider",
                    )
                    SwitchRow(
                        label = "Hardcore mode",
                        description = if (session.hardcore) {
                            "No hints or undo. Turning it off only affects this game"
                        } else {
                            "Play the rest of this game with no hints or undo"
                        },
                        checked = session.hardcore,
                        tag = "menu_hardcore",
                        onChange = viewModel::setHardcoreForGame,
                    )
                }
                TimedGameSwitch(session, settings, viewModel)
                AssistSwitches(session, settings, viewModel)
                TextButton(
                    onClick = { viewModel.setMenuOpen(false) },
                    modifier = Modifier.align(Alignment.End).testTag("menu_close"),
                ) { Text("Close") }
            }
        }
        if (confirmRestart) {
            BackHandler { confirmRestart = false }
            ConfirmOverlay(
                title = "Restart this game?",
                body = "The board goes back to the starting position.",
                confirm = "Restart",
                onConfirm = {
                    confirmRestart = false
                    viewModel.restart()
                },
                onDismiss = { confirmRestart = false },
            )
        }
        if (confirmResign) {
            BackHandler { confirmResign = false }
            ConfirmOverlay(
                title = "Resign this game?",
                body = "It will count as a loss.",
                confirm = "Resign",
                onConfirm = {
                    confirmResign = false
                    viewModel.resign()
                },
                onDismiss = { confirmResign = false },
            )
        }
    }
}
