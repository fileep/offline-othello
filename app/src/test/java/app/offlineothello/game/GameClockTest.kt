package app.offlineothello.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameClockTest {

    private val fiveMinutes = GameClock.ofSeconds(300)

    @Test
    fun aRunningClockCountsDownOnlyTheSideToMove() {
        val running = fiveMinutes.runningFor(Disc.BLACK, now = 1_000L)
        assertEquals(298_500L, running.leftMs(Disc.BLACK, now = 2_500L))
        assertEquals(300_000L, running.leftMs(Disc.WHITE, now = 2_500L))
        // What the clock shows only changes when it is brought up to date.
        assertEquals(300_000L, running.shownMs(Disc.BLACK))
        assertEquals(298_500L, running.settled(2_500L).shownMs(Disc.BLACK))
    }

    @Test
    fun handingTheTurnOverStopsOneClockAndStartsTheOther() {
        val white = fiveMinutes.runningFor(Disc.BLACK, now = 0L).runningFor(Disc.WHITE, now = 4_000L)
        assertEquals(Disc.WHITE, white.running)
        assertEquals(296_000L, white.shownMs(Disc.BLACK))
        val stopped = white.stopped(now = 10_000L)
        assertNull(stopped.running)
        assertEquals(294_000L, stopped.shownMs(Disc.WHITE))
        // Stopped, nothing more comes off.
        assertEquals(294_000L, stopped.leftMs(Disc.WHITE, now = 99_000L))
        assertEquals(stopped, stopped.stopped(now = 99_000L))
    }

    @Test
    fun timeNeverGoesBelowZeroAndResetGivesFullTimeBack() {
        val over = fiveMinutes.runningFor(Disc.WHITE, now = 0L).stopped(now = 1_000_000L)
        assertEquals(0L, over.shownMs(Disc.WHITE))
        assertEquals(GameClock(300_000L), over.reset())
        assertEquals(0L, fiveMinutes.ranOut(Disc.BLACK).shownMs(Disc.BLACK))
    }

    @Test
    fun timesStayInRange() {
        assertEquals(30_000L, GameClock.ofSeconds(0).limitMs)
        assertEquals(180 * 60_000L, GameClock.ofSeconds(50_000).limitMs)
    }

    @Test
    fun minutesAreTypedWithDecimalsAndShownWithoutNeedlessOnes() {
        assertEquals(90, GameClock.secondsOf("1.5"))
        assertEquals(135, GameClock.secondsOf("2,25"))
        assertEquals(60, GameClock.secondsOf("1."))
        assertEquals(300, GameClock.secondsOf("5"))
        assertEquals(null, GameClock.secondsOf("."))
        assertEquals(null, GameClock.secondsOf(""))
        assertEquals("1.5", GameClock.minutesText(90))
        assertEquals("2.25", GameClock.minutesText(135))
        assertEquals("5", GameClock.minutesText(300))
        assertEquals("180", GameClock.minutesText(GameClock.MAX_SECONDS))
        assertEquals("0.5", GameClock.minutesText(GameClock.MIN_SECONDS))
    }

    @Test
    fun theClockShowsWholeSecondsRoundedUp() {
        assertEquals("5:00", GameClock.format(300_000L))
        assertEquals("5:00", GameClock.format(299_001L))
        assertEquals("4:59", GameClock.format(299_000L))
        assertEquals("0:01", GameClock.format(1L))
        assertEquals("0:00", GameClock.format(0L))
        assertEquals("1:00:00", GameClock.format(3_600_000L))
        assertEquals("2:05:09", GameClock.format(7_509_000L))
    }

    @Test
    fun theNextTickLandsWhenTheShownSecondChanges() {
        assertEquals(1_000L, GameClock.untilNextSecond(300_000L))
        assertEquals(1L, GameClock.untilNextSecond(299_001L))
        assertEquals(500L, GameClock.untilNextSecond(4_500L))
        assertTrue(GameClock.untilNextSecond(1L) > 0L)
        assertFalse(GameClock.untilNextSecond(1L) > 1L)
    }
}
