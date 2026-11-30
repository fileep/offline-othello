package app.offlineothello.engine

import app.offlineothello.FakeEngine
import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules of thumb, measured difficulty, the tactics unusual puzzles look for, and their notes. */
class PuzzleGradeTest {

    // Black d4, white b2, c3 and e4: Black can take a1 down the diagonal, flipping two, or play f4 and flip one.
    private val cornerOnOffer = Position(Squares.bit(27), Squares.bit(9) or Squares.bit(18) or Squares.bit(28), Disc.BLACK)
    private val a1 = 0
    private val f4 = 29

    // Black d4, white c3 and e5: b2 flips c3 but lets White take a1, and f6 flips e5.
    private val xSquare = Position(Squares.bit(27), Squares.bit(18) or Squares.bit(36), Disc.BLACK)
    private val b2 = 9
    private val f6 = 45

    @Test
    fun rulesOfThumbChooseTheMovesTheyLike() {
        assertEquals(setOf(a1, f4), cornerOnOffer.legalSquares().toSet())
        assertEquals(setOf(a1), Instinct.CORNER.choices(cornerOnOffer))
        assertEquals(setOf(a1), Instinct.MOST_FLIPS.choices(cornerOnOffer))
        assertEquals(setOf(a1), Instinct.SQUARE_VALUES.choices(cornerOnOffer))
        // No corner on offer means no opinion, and an X-square beside an empty corner is neither safe nor valued.
        assertTrue(Instinct.CORNER.choices(xSquare).isEmpty())
        assertEquals(setOf(f6), Instinct.SQUARE_VALUES.choices(xSquare))
        assertFalse(Instinct.isSafe(xSquare, b2))
        assertTrue(Instinct.isSafe(xSquare, f6))
        assertEquals(setOf(f6), Instinct.SAFE.choices(xSquare))
    }

    @Test
    fun aRuleOfThumbFindsTheAnswerOnlyWhenEveryMoveItLikesWins() {
        val (cornerWins, cornerTraps) = PuzzleGrade.instinctsOf(cornerOnOffer, setOf(a1))
        assertTrue(Instinct.CORNER in cornerWins && Instinct.MOST_FLIPS in cornerWins)
        assertTrue(cornerTraps.isEmpty())
        val (quietWins, quietTraps) = PuzzleGrade.instinctsOf(cornerOnOffer, setOf(f4))
        assertFalse(Instinct.CORNER in quietWins)
        assertTrue(Instinct.CORNER in quietTraps && Instinct.MOST_FLIPS in quietTraps)
    }

    @Test
    fun ratingsRiseWithTheDepthNeededAndTheRulesOfThumbThatMislead() {
        val ratings = (1..PuzzleGrade.UNFOUND).map { PuzzleGrade(it).rating }
        assertEquals(ratings.sorted(), ratings)
        assertTrue(PuzzleGrade(1).rating < PuzzleGrade(4).rating)
        assertTrue(PuzzleGrade(3, instincts = setOf(Instinct.CORNER)).rating < PuzzleGrade(3).rating)
        assertTrue(PuzzleGrade(3, traps = setOf(Instinct.CORNER)).rating > PuzzleGrade(3).rating)
        // A puzzle with a grade is rated by it, one without by the old estimate.
        val moves = listOf(RankedMove(f4, 6), RankedMove(a1, -4))
        assertEquals(PuzzleGrade(5).rating, Puzzle(cornerOnOffer, moves, grade = PuzzleGrade(5)).rating)
    }

    @Test
    fun theTierIsThePlayerWhoSeesTheAnswer() {
        // Taking the corner wins: a beginner's instinct finds it at a glance, and nothing points away from it.
        val corner = Puzzle(
            cornerOnOffer, listOf(RankedMove(a1, 6), RankedMove(f4, -4)),
            grade = PuzzleGrade(1, instincts = setOf(Instinct.CORNER, Instinct.MOST_FLIPS)),
        )
        assertEquals(Tier.EASY, HumanScale.tier(corner))
        // Refusing it wins: the corner a beginner grabs loses, so it is not easy, though a glance finds it.
        val refused = Puzzle(
            cornerOnOffer, listOf(RankedMove(f4, 6), RankedMove(a1, -4)),
            grade = PuzzleGrade(1, instincts = setOf(Instinct.FEWEST_REPLIES), traps = setOf(Instinct.CORNER, Instinct.MOST_FLIPS)),
        )
        assertEquals(Tier.MEDIUM, HumanScale.tier(refused))
        // Found only by fewest replies, a club player's idea, it is not easy either.
        val mobility = corner.copy(grade = PuzzleGrade(1, instincts = setOf(Instinct.FEWEST_REPLIES)))
        assertEquals(Tier.MEDIUM, HumanScale.tier(mobility))
        // The X-square b2 goes against what a beginner is taught, whatever finds it.
        val xSquareWins = Puzzle(
            xSquare, listOf(RankedMove(b2, 6), RankedMove(f6, -4)),
            grade = PuzzleGrade(1, instincts = setOf(Instinct.MOST_FLIPS)),
        )
        assertTrue(HumanScale.againstBeginners(xSquare, b2))
        assertEquals(Tier.MEDIUM, HumanScale.tier(xSquareWins))
        // No rule of thumb finds it, one leads away, and only a deep look does: an expert's puzzle.
        val deep = refused.copy(grade = PuzzleGrade(6, traps = setOf(Instinct.CORNER)))
        assertEquals(Tier.HARD, HumanScale.tier(deep))
        assertEquals(Tier.MEDIUM, HumanScale.tier(deep.copy(grade = PuzzleGrade(6))))
        // Before the endgame, three rules leading away is enough.
        val estimated = deep.copy(exact = false, grade = PuzzleGrade(1, traps = setOf(Instinct.CORNER, Instinct.MOST_FLIPS, Instinct.SQUARE_VALUES)))
        assertEquals(Tier.HARD, HumanScale.tier(estimated))
        assertNull(HumanScale.tier(corner.copy(grade = null)))

        assertTrue(PuzzleLevel.EASY.accepts(corner))
        assertFalse(PuzzleLevel.MEDIUM.accepts(corner))
        assertTrue(PuzzleLevel.HARD.accepts(deep))
        // The X-square answer is no typical endgame: it belongs to the unusual kind, sharing its odd theme.
        assertFalse(HumanScale.isTypical(xSquareWins))
        assertTrue(HumanScale.isUnusual(xSquareWins))
        assertFalse(PuzzleLevel.MEDIUM.accepts(xSquareWins))
        assertTrue(PuzzleLevel.UNUSUAL.accepts(xSquareWins))
        // An ordinary corner grab is no unusual puzzle.
        assertFalse(PuzzleLevel.UNUSUAL_EASY.accepts(corner))
        // The daily puzzle is any tier but easy: no rule of thumb finds it, and one leads away.
        assertTrue(PuzzleLevel.DAILY.accepts(deep))
        assertFalse(PuzzleLevel.DAILY.accepts(corner))
    }

    @Test
    fun anOddBoardIsEarlyLopsidedOrNearlyWipedOut() {
        assertTrue(HumanScale.oddBoard(Position.START))
        // Black holds ranks 3 to 8 and White only rank 2, with rank 1 still empty: 48 discs to 8 is far from an ordinary count.
        val late = Position(black = -0x10000L, white = 0xFF00L, sideToMove = Disc.BLACK)
        assertTrue(HumanScale.oddBoard(late))
        val even = Position(black = 0x00FF00FF00FF00FFL, white = 0x7F00FF00FF00FF00L, sideToMove = Disc.BLACK)
        // Ranks shared out evenly, one square empty: an ordinary last move.
        assertFalse(HumanScale.oddBoard(even))
    }

    @Test
    fun theDepthIsTheShallowestLevelFromWhichEveryDeeperOneFindsTheAnswer() {
        val engine = FakeEngine()
        val moves = listOf(RankedMove(f4, 6), RankedMove(a1, -4))
        val puzzle = Puzzle(cornerOnOffer, moves, exact = false)
        // Levels 1 to 4 take the corner, deeper ones find f4.
        val levels = mutableListOf<Int>()
        val grader = PuzzleGrader(FakeEngineAtLevels(engine, levels) { level -> if (level <= 4) a1 else f4 })
        val grade = runBlocking { grader.grade(puzzle) }!!
        assertEquals(5, grade.depth)
        // Deepest first, stopping at the first level that misses, each starting a fresh table.
        assertEquals((PuzzleGrader.MAX_PROBE downTo 4).toList(), levels)
        val probes = (1..PuzzleGrader.MAX_PROBE).map(PuzzleGrader::probeLimits)
        assertTrue(probes.zipWithNext().all { (a, b) -> a.hashBits != b.hashBits && a.threads == 1 && a.nodes > 0 })
        // An exact puzzle is solved outright from half its empty squares, so no deeper level is asked:
        // with the first rank empty, Black's eight moves are solved at level 4 and probed up to 3.
        val endgame = Position(black = -0x10000L, white = 0xFF00L, sideToMove = Disc.BLACK)
        val solved = Puzzle(endgame, listOf(RankedMove(a1, 10), RankedMove(7, -2)))
        levels.clear()
        val exact = runBlocking { PuzzleGrader(FakeEngineAtLevels(engine, levels) { a1 }).grade(solved) }!!
        assertEquals(1, exact.depth)
        assertEquals(listOf(3, 2, 1), levels)
    }

    @Test
    fun gradingStopsWhenTheBuildIsOutOfTime() {
        val levels = mutableListOf<Int>()
        val grader = PuzzleGrader(FakeEngineAtLevels(FakeEngine(), levels) { f4 })
        val puzzle = Puzzle(cornerOnOffer, listOf(RankedMove(f4, 6), RankedMove(a1, -4)), exact = false)
        assertNull(runBlocking { grader.grade(puzzle) { true } })
        assertTrue(levels.isEmpty())
        var asked = 0
        assertNull(runBlocking { grader.grade(puzzle) { ++asked > 3 } })
        assertEquals(3, levels.size)
    }

    /** Answers [answer] for the level asked, and notes each level. */
    private class FakeEngineAtLevels(
        private val inner: FakeEngine,
        private val levels: MutableList<Int>,
        private val answer: (Int) -> Int,
    ) : MoveEngine by inner {
        override suspend fun bestMove(position: Position, limits: app.offlineothello.game.SearchLimits): Int {
            levels += limits.level
            return answer(limits.level)
        }
    }

    @Test
    fun aWipeoutIsFoundWhateverTheOpponentReplies() {
        // Black d1 and white c1: b1 takes White's only disc.
        val oneMove = Position(Squares.bit(3), Squares.bit(2), Disc.BLACK)
        assertEquals(1, PuzzleTactics.wipeoutIn(oneMove, 3))
        assertEquals(setOf(1), PuzzleTactics.wipeoutMoves(oneMove, 1))
        // Black a1 and white b1 and a2: c1 leaves White without a move, and a3 then takes the last disc.
        val twoMoves = Position(Squares.bit(0), Squares.bit(1) or Squares.bit(8), Disc.BLACK)
        assertNull(PuzzleTactics.wipeoutIn(twoMoves, 1))
        assertEquals(2, PuzzleTactics.wipeoutIn(twoMoves, 3))
        assertEquals(setOf(2, 16), PuzzleTactics.wipeoutMoves(twoMoves, 2))
        assertEquals(1, PuzzleTactics.passesInARow(twoMoves, 2))
        assertEquals(0, PuzzleTactics.passesInARow(Position.START, 19))
        // Nothing is forced from the start.
        assertNull(PuzzleTactics.wipeoutIn(Position.START, 3))
    }

    @Test
    fun aNoteSaysWhatHappensAndWhatTheTemptingMoveDoes() {
        val puzzle = Puzzle(xSquare, listOf(RankedMove(b2, 6), RankedMove(f6, -4)), theme = PuzzleTheme.CORNER_GIFT)
        // White takes a1 at once.
        val note = PuzzleNotes.write(puzzle, listOf(a1))!!
        assertEquals("B2 lets White take the corner at A1, and White takes it, yet Black still wins by 6. The natural-looking F6 loses by 4.", note)
        assertFalse(note.contains('|') || note.contains('\n'))
        assertNull(PuzzleNotes.write(puzzle.copy(theme = null), emptyList()))
    }

    @Test
    fun aMoveThatTakesACornerAwayIsACornerDenied() {
        // Black b2 and h4, white c3 and h5: White could play a1 now, and Black's d4 flips c3 and closes it,
        // while h6 leaves it open. White still has h3 after d4, so it is no lockout.
        val position = Position(Squares.bit(9) or Squares.bit(31), Squares.bit(18) or Squares.bit(39), Disc.BLACK)
        val d4 = 27
        val h6 = 47
        assertEquals(setOf(d4, h6), position.legalSquares().toSet())
        assertEquals(a1, PuzzleTheme.deniedCorner(position, d4))
        assertTrue(PuzzleTheme.DENIAL.fits(position, d4, 6))
        assertFalse(PuzzleTheme.DENIAL.fits(position, h6, 6))
        assertFalse(PuzzleTheme.LOCKOUT.fits(position, d4, 6))
        assertTrue(PuzzleTheme.DENIAL.unusual)
        val puzzle = Puzzle(position, listOf(RankedMove(d4, 6), RankedMove(h6, -4)), theme = PuzzleTheme.DENIAL)
        assertEquals(
            "After D4, White can no longer play at A1, which was open to White before, and Black wins by 6. " +
                "The natural-looking H6 loses by 4.",
            PuzzleNotes.write(puzzle, emptyList()),
        )
    }

    @Test
    fun aNoteNamesEveryWinnerWhenThereAreSeveral() {
        // As the corner on offer above, with white d5 too: d6 joins f4, and both win while a1 loses.
        val position = cornerOnOffer.copy(white = cornerOnOffer.white or Squares.bit(35))
        val d6 = 43
        assertEquals(setOf(a1, f4, d6), position.legalSquares().toSet())
        val puzzle = Puzzle(position, listOf(RankedMove(f4, 6), RankedMove(d6, 4), RankedMove(a1, -4)), theme = PuzzleTheme.CORNER_REFUSED)
        assertEquals(
            "Taking a corner is the natural move, but here it does not win, while F4 and D6 do: F4 wins by 6. " +
                "Taking the corner at A1 loses by 4.",
            PuzzleNotes.write(puzzle, emptyList()),
        )
    }

    @Test
    fun easyPuzzlesMayHaveSeveralWinnersSoLongAsMostMovesLose() {
        val position = generateSequence(Position.START) { it.play(it.legalSquares().first()) }.first { it.legalSquares().size >= 7 }
        val legal = position.legalSquares()
        fun winners(count: Int) = legal.mapIndexed { index, square -> RankedMove(square, if (index < count) 12 else -2 - index) }
        assertTrue(PuzzleMaker.suits(PuzzleLevel.EASY, position, winners(3)))
        assertTrue(PuzzleMaker.suits(PuzzleLevel.MEDIUM, position, winners(2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.MEDIUM, position, winners(3)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.HARD, position, winners(2)))
        assertFalse(PuzzleMaker.suits(PuzzleLevel.EASY, position, winners(4)))
        // Every winner has to stand out from every move that fails, not just the best one.
        val close = winners(2).map { if (it.square == legal[1]) it.copy(score = 2) else it }
        assertFalse(PuzzleMaker.fitsLevel(PuzzleLevel.EASY, position, close))
        // A rule of thumb finds a puzzle with several winners only when every move it likes is one of them.
        val (found, misled) = PuzzleGrade.instinctsOf(position, legal.take(3).toSet())
        for (instinct in Instinct.entries) {
            val choices = instinct.choices(position)
            assertEquals("$instinct", choices.isNotEmpty() && choices.all { it in legal.take(3) }, instinct in found)
            assertEquals("$instinct", choices.isNotEmpty() && choices.none { it in legal.take(3) }, instinct in misled)
        }
        // Each winner past the first makes the answer easier to find, so the puzzle is rated lower.
        val grade = PuzzleGrade(1, traps = setOf(Instinct.CORNER))
        assertTrue(Puzzle(position, winners(3), grade = grade).rating < Puzzle(position, winners(1), grade = grade).rating)
    }

    @Test
    fun theDailyDiceRollTheSameNumbersForTheSameDate() {
        val first = DailyDice(20_500L)
        val second = DailyDice(20_500L)
        val rolls = List(100) { first.nextInt(7) }
        assertEquals(rolls, List(100) { second.nextInt(7) })
        assertTrue(rolls.all { it in 0 until 7 } && rolls.toSet().size == 7)
        // SplitMix64's published first output for seed 0, so the dice are the standard generator.
        assertEquals(-0x1ddf57c684e23251L, DailyDice(0L).nextLong())
    }
}
