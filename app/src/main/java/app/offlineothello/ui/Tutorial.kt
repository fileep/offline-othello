package app.offlineothello.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.offlineothello.data.Settings
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import app.offlineothello.ui.theme.palette

/** [tapTargets] must all be legal for Black. [done] replaces [body] once one has been tapped. */
data class TutorialStep(
    val title: String,
    val body: String,
    val position: Position,
    val tapTargets: Long = 0L,
    val done: String = "",
    val highlight: Long = 0L,
    val showMoves: Long = 0L,
)

data class TutorialState(
    val step: Int = 0,
    val position: Position = Tutorial.steps[0].position,
    val tapped: Boolean = false,
    val animation: FlipAnimation? = null,
    val returnTo: MenuScreen = MenuScreen.MAIN,
) {
    val current: TutorialStep get() = Tutorial.steps[step]
    val canContinue: Boolean get() = current.tapTargets == 0L || tapped
    val isLast: Boolean get() = step == Tutorial.steps.lastIndex
}

object Tutorial {
    private fun square(name: String): Int = Squares.of(name[0] - 'a', name[1] - '1')

    private fun squares(vararg names: String): Long = names.fold(0L) { bits, name -> bits or Squares.bit(square(name)) }

    /** Eight rows from rank 1 down, using B, W and any other character for an empty square. */
    private fun board(vararg rows: String): Position {
        var black = 0L
        var white = 0L
        rows.forEachIndexed { rank, row ->
            row.forEachIndexed { file, disc ->
                when (disc) {
                    'B' -> black = black or Squares.bit(Squares.of(file, rank))
                    'W' -> white = white or Squares.bit(Squares.of(file, rank))
                }
            }
        }
        return Position(black, white, Disc.BLACK)
    }

    private const val FULL_BOARD_WHITE = 0x3C7E1E0FC3E17802L

    private val MANY_MOVES = board(
        "........",
        "........",
        "..WWW...",
        "..WBW...",
        "..WWW...",
        "........",
        "........",
        "........",
    )

    val steps: List<TutorialStep> = listOf(
        TutorialStep(
            title = "Welcome to Othello",
            body = "A game of trapping and flipping discs. This short tour covers the rules and a few tips.",
            position = Position.START,
        ),
        TutorialStep(
            title = "Trap to flip",
            body = "You play Black. Place a disc so White discs are trapped in a straight line between " +
                "your new disc and another of yours. Tap a marked square.",
            position = Position.START,
            tapTargets = Position.START.legalMoves(),
            done = "The trapped disc flipped to Black. A move is only legal if it flips at least one disc.",
        ),
        TutorialStep(
            title = "Every direction counts",
            body = "One move can trap discs across, up and down, and diagonally, all at once. Tap the marked square.",
            position = board(
                "........",
                "........",
                "....B.B.",
                "....WW..",
                ".BWW....",
                "...W....",
                "..B.....",
                "........",
            ),
            tapTargets = squares("e5"),
            done = "That one disc flipped five others along four lines.",
        ),
        TutorialStep(
            title = "No move? You pass",
            body = "Black has no legal move here, so play passes to White. " +
                "If neither side can move, the game is over.",
            position = board(
                "........",
                "........",
                "........",
                "WB......",
                "........",
                "........",
                "........",
                "........",
            ),
        ),
        TutorialStep(
            title = "Most discs wins",
            body = "When the board is full or neither side can move, the player with more discs wins.",
            position = Position(FULL_BOARD_WHITE.inv(), FULL_BOARD_WHITE, Disc.BLACK),
        ),
        TutorialStep(
            title = "Corners can't be flipped",
            body = "A corner disc stays yours for good, and it protects the discs beside it. Take this corner.",
            position = board(
                "....BWW.",
                "....BBW.",
                "....BW..",
                "........",
                "........",
                "........",
                "........",
                "........",
            ),
            tapTargets = squares("h1"),
            done = "That corner is yours for the rest of the game.",
        ),
        TutorialStep(
            title = "Careful next to corners",
            body = "Playing on a highlighted square can give your opponent a way into the empty corner beside it.",
            position = Position.START,
            highlight = squares("b1", "a2", "b2", "g1", "h2", "g2", "a7", "b8", "b7", "h7", "g8", "g7"),
        ),
        TutorialStep(
            title = "Options beat discs",
            body = "Black has one disc and eight moves. White has eight discs and no move at all. " +
                "Early on, keeping your options open matters more than your disc count.",
            position = MANY_MOVES,
            showMoves = MANY_MOVES.legalMoves(),
        ),
        TutorialStep(
            title = "You're ready",
            body = "Use hints, puzzles and game reviews to improve. Training tools and this tour are in Settings.",
            position = Position.START,
        ),
    )
}

@Composable
fun TutorialScreen(tutorial: TutorialState, settings: Settings, viewModel: AppViewModel) {
    BackHandler(onBack = viewModel::tutorialBack)
    val step = tutorial.current
    val clock = rememberFlipClock(tutorial.animation, viewModel::onTutorialAnimationFinished)
    val targets = if (tutorial.tapped) 0L else step.tapTargets

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val boardHeight = (maxHeight - 300.dp).coerceIn(minOf(220.dp, maxWidth), maxWidth)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${tutorial.step + 1} of ${Tutorial.steps.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).testTag("tutorial_progress"),
                )
                TextButton(
                    onClick = viewModel::finishTutorial,
                    modifier = Modifier.testTag("tutorial_skip"),
                ) { Text("Skip") }
            }
            Box(Modifier.fillMaxWidth().height(boardHeight)) {
                BoardFrame(showCoordinates = settings.showCoordinates) {
                    BoardCanvas(
                        position = tutorial.position,
                        palette = settings.boardTheme.palette(),
                        legalMoves = targets or step.showMoves,
                        highlights = step.highlight,
                        animation = tutorial.animation,
                        clock = clock,
                    )
                    CellGrid(
                        tagPrefix = "tutorial",
                        clickLabel = "Play here",
                        isEnabled = { targets and Squares.bit(it) != 0L },
                        describe = { describeSquare(tutorial.position, it, targets and Squares.bit(it) != 0L) },
                        onCell = viewModel::tutorialTap,
                    )
                }
            }
            Text(
                text = step.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("tutorial_title"),
            )
            Text(
                text = if (tutorial.tapped) step.done else step.body,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("tutorial_body"),
            )
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = viewModel::tutorialBack,
                    enabled = tutorial.step > 0,
                    modifier = Modifier.weight(1f).testTag("tutorial_back"),
                ) { FittedLabel("Back") }
                Button(
                    onClick = viewModel::tutorialNext,
                    enabled = tutorial.canContinue,
                    modifier = Modifier.weight(1f).testTag("tutorial_next"),
                ) { FittedLabel(if (tutorial.isLast) "Start playing" else "Next") }
            }
        }
    }
}
