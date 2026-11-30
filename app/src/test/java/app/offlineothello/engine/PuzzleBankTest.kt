package app.offlineothello.engine

import app.offlineothello.data.DailyPuzzle
import app.offlineothello.game.Squares
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shipped puzzle bank: a daily puzzle for every day from the start of 2026, puzzles for every
 * level, each one fair, of its level's tier and kind and different from every other, and the exact
 * scores of the smaller ones checked against a separate solver.
 */
class PuzzleBankTest {

    private val file: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/assets/${PuzzleBank.ASSET}") }
        .first { it.exists() }

    private val bank: PuzzleBank by lazy { file.inputStream().use(PuzzleBank::read) }

    private val lines: List<String> by lazy { file.readLines().filter { it.isNotBlank() && !it.startsWith("#") } }

    @Test
    fun everyLineReadsBackAndTheBankStaysSmall() {
        for (line in lines) assertNotNull(line, PuzzleBank.decode(line))
        assertTrue("${file.length()} bytes", file.length() < MAX_BYTES)
        // Writing a puzzle and reading it back gives the same puzzle, grade and note included.
        val puzzle = checkNotNull(bank.puzzle(PuzzleLevel.UNUSUAL, 0))
        assertEquals(puzzle, PuzzleBank.decode(PuzzleBank.encode(PuzzleLevel.UNUSUAL.name, puzzle)))
    }

    @Test
    fun thereIsADailyPuzzleForEveryDayFromTheStartOf2026ToTheEndOf2032() {
        val first = LocalDate.of(2026, 1, 1).toEpochDay()
        val last = LocalDate.of(2032, 12, 31).toEpochDay()
        for (day in first..last) assertNotNull(LocalDate.ofEpochDay(day).toString(), bank.daily(day))
        assertNull(bank.daily(first - 1))
        val days = bank.dailyDays
        assertEquals((days.first()..days.last()).toList(), days)
        for (day in days) {
            val puzzle = checkNotNull(bank.daily(day))
            assertTrue(puzzle.exact)
            assertEquals(1, puzzle.winning.size)
            assertTrue(PuzzleMaker.isFair(PuzzleLevel.DAILY, puzzle.position, puzzle.moves))
            assertTrue(PuzzleLevel.DAILY.accepts(puzzle))
        }
    }

    @Test
    fun everyLevelHasPuzzlesAsHardAsItAsksAndNoHarder() {
        for (level in PuzzleLevel.entries - PuzzleLevel.DAILY) {
            val count = bank.count(level)
            // Clear winners before the endgame are rare, and so are odd boards a beginner's rule solves, so those
            // levels ship fewer and build the rest.
            val least = when {
                level == PuzzleLevel.UNUSUAL_EASY -> MIN_UNUSUAL_EASY
                level.kind.exact -> MIN_PER_EXACT_LEVEL
                else -> MIN_PER_ESTIMATED_LEVEL
            }
            assertTrue("$level has $count", count >= least)
            for (index in 0 until count) {
                val puzzle = checkNotNull(bank.puzzle(level, index))
                val grade = checkNotNull(puzzle.grade)
                val where = "$level #$index"
                assertTrue(where, puzzle.winning.size in 1..level.maxWinning)
                assertTrue(where, level.accepts(puzzle))
                // An easy answer is one a beginner plays: never beside an empty corner, never handing one over,
                // and never one where the corner or the best square on offer loses.
                if (level.tier == Tier.EASY) {
                    assertTrue(where, puzzle.winning.none { HumanScale.againstBeginners(puzzle.position, it.square) })
                    assertTrue(where, grade.traps.none { it in HumanScale.FIRM })
                }
                // The regular kinds hold typical positions, and the unusual kind nothing else.
                if (level.kind == PuzzleKind.UNUSUAL) assertTrue(where, HumanScale.isUnusual(puzzle)) else assertTrue(where, HumanScale.isTypical(puzzle))
                // More moves lose than win, and every winner stands out as far as the level asks.
                assertTrue(where, PuzzleMaker.fitsLevel(level, puzzle.position, puzzle.moves))
                assertEquals(where, puzzle.moves.sortedByDescending { it.score }, puzzle.moves)
                // The grade's rules of thumb are what the position says they are.
                val (instincts, traps) = PuzzleGrade.instinctsOf(puzzle.position, puzzle.winning.map { it.square }.toSet())
                assertEquals(where, instincts, grade.instincts)
                assertEquals(where, traps, grade.traps)
                if (level.kind == PuzzleKind.UNUSUAL) {
                    val theme = checkNotNull(puzzle.theme)
                    assertTrue("$where $theme", theme.unusual)
                    for (move in puzzle.winning) assertTrue(where, theme.fits(puzzle.position, move.square, move.score))
                    assertNotNull(where, puzzle.note)
                }
                if (level.kind == PuzzleKind.ENDGAME) assertTrue(where, puzzle.exact)
                // With several winning moves, no note calls one of them the only winner.
                val note = puzzle.note
                if (note != null && puzzle.winning.size > 1) assertFalse(where, note.contains("only move that wins") || note.contains("here only"))
            }
        }
    }

    @Test
    fun noPositionTurnsUpTwiceEvenTurnedOrMirrored() {
        val keys = lines.mapNotNull(PuzzleBank::decode).map { it.position.symmetryKey() }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun dailiesStartOnTheFirstDayInThePastDaysList() {
        assertEquals(DailyPuzzle.FIRST_DAY, bank.dailyDays.first())
        assertEquals(bank.dailyDays.size.toLong(), bank.dailyDays.last() - bank.dailyDays.first() + 1)
    }

    @Test
    fun exactScoresAgreeWithASeparateSolver() {
        val small = lines.mapNotNull(PuzzleBank::decode).filter { it.exact && it.empties <= CHECKED_EMPTIES }
        assertTrue(small.size >= CHECKED_PUZZLES)
        // Spread over the bank, so every part of it is sampled.
        val step = small.size / CHECKED_PUZZLES
        for (puzzle in small.filterIndexed { index, _ -> index % step == 0 }.take(CHECKED_PUZZLES)) {
            val exact = ExactSolver.moveScores(puzzle.position)
            for (move in puzzle.moves) {
                assertEquals("${Squares.name(move.square)} in ${puzzle.position}", exact.getValue(move.square), move.score)
            }
        }
    }

    private companion object {
        /** A few hundred kilobytes at most, before the APK compresses it. */
        const val MAX_BYTES = 800_000L
        const val MIN_PER_EXACT_LEVEL = 80
        const val MIN_PER_ESTIMATED_LEVEL = 5
        const val MIN_UNUSUAL_EASY = 50
        const val CHECKED_EMPTIES = 11
        const val CHECKED_PUZZLES = 60
    }
}
