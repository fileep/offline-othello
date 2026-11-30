package app.offlineothello.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameCodecTest {

    private val oneMoveLeft = Position(
        black = (Squares.bit(0) or Squares.bit(1)).inv(),
        white = Squares.bit(1),
        sideToMove = Disc.WHITE,
    )

    @Test
    fun roundTripsAGameInProgress() {
        val game = Game(Position.START).play(19).play(18)
        val saved = SavedGame(game, Disc.BLACK, 7, resultRecorded = false)
        assertEquals(saved, GameCodec.decode(GameCodec.encode(saved)))
    }

    @Test
    fun roundTripsAnEmptyHistory() {
        val saved = SavedGame(Game(Position.START), Disc.WHITE, 12, resultRecorded = true)
        assertEquals(saved, GameCodec.decode(GameCodec.encode(saved)))
    }

    @Test
    fun roundTripsPassesAndHighBitPositions() {
        val saved = SavedGame(Game(oneMoveLeft).pass(), Disc.BLACK, 1, resultRecorded = false)
        assertEquals(saved, GameCodec.decode(GameCodec.encode(saved)))
    }

    @Test
    fun roundTripsATimedGameAndOneLostOnTime() {
        val game = Game(Position.START).play(19).play(18)
        val timed = SavedGame(game, Disc.BLACK, 7, resultRecorded = false, clock = GameClock(600_000L, 412_345L, 600_000L))
        assertEquals(timed, GameCodec.decode(GameCodec.encode(timed)))
        val lost = timed.copy(mode = GameMode.TWO_PLAYER, clock = GameClock(60_000L, 0L, 1_000L), timedOut = Disc.BLACK)
        assertEquals(lost, GameCodec.decode(GameCodec.encode(lost)))
    }

    @Test
    fun keepsWhetherAGameWasHardcoreFromTheFirstMove() {
        val game = Game(Position.START).play(19)
        val throughout = SavedGame(game, Disc.BLACK, 7, resultRecorded = false, hardcore = true)
        assertEquals(true, GameCodec.decode(GameCodec.encode(throughout))?.hardcoreWholeGame)
        val switchedBackOn = throughout.copy(hardcoreWholeGame = false)
        assertEquals(switchedBackOn, GameCodec.decode(GameCodec.encode(switchedBackOn)))
        // Saves from before this was kept take a hardcore game at its word.
        val third = GameCodec.encode(throughout).split(";").take(12).toMutableList().also { it[0] = "3" }.joinToString(";")
        assertEquals(true, GameCodec.decode(third)?.hardcoreWholeGame)
    }

    @Test
    fun readsSavesFromBeforeClocks() {
        val saved = SavedGame(Game(Position.START).play(19), Disc.WHITE, 9, false, GameMode.TWO_PLAYER, hardcore = false, analysisUsed = true)
        val third = GameCodec.encode(saved).split(";").take(12).toMutableList().also { it[0] = "3" }.joinToString(";")
        assertEquals(saved, GameCodec.decode(third))
    }

    @Test
    fun aGameLostOnTimeIsArchivedAsALossWhateverTheDiscs() {
        // Black is ahead on the board but ran out of time.
        val game = Game(Position.START).play(19)
        val saved = SavedGame(game, Disc.BLACK, 7, resultRecorded = true, clock = GameClock(60_000L, 0L, 60_000L), timedOut = Disc.BLACK)
        val archived = ArchivedGame(1L, resigned = false, saved = saved)
        assertEquals(Outcome.LOSS, archived.result.outcome)
        assertEquals(Outcome.WIN, archived.copy(saved = saved.copy(timedOut = Disc.WHITE)).result.outcome)
        assertEquals(archived, GameCodec.decodeArchived(GameCodec.encodeArchived(archived)))
    }

    @Test
    fun rejectsABadClock() {
        val good = GameCodec.encode(SavedGame(Game(Position.START), Disc.BLACK, 5, false, clock = GameClock(60_000L)))
        val fields = good.split(";")
        fun with(clock: String) = fields.toMutableList().also { it[12] = clock }.joinToString(";")
        assertNull(GameCodec.decode(with("60000,1")))
        assertNull(GameCodec.decode(with("0,0,0")))
        assertNull(GameCodec.decode(with("60000,-1,5")))
        assertNull(GameCodec.decode(with("a,b,c")))
        assertNull(GameCodec.decode(fields.toMutableList().also { it[13] = "GREY" }.joinToString(";")))
    }

    @Test
    fun rejectsCorruptData() {
        assertNull(GameCodec.decode(""))
        assertNull(GameCodec.decode("garbage"))
        assertNull(GameCodec.decode("1;zz;0;BLACK;BLACK;5;0;"))
        assertNull(GameCodec.decode("1;810000000;1008000000;BLACK;BLACK;101;0;"))
        assertNull(GameCodec.decode("1;810000000;1008000000;BLACK;BLACK;5;0;0"))
    }
}
