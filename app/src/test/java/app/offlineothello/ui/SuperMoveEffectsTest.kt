package app.offlineothello.ui

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuperMoveEffectsTest {

    @Test
    fun theHornIsThreeBlastsShortShortLongInsideTheCelebration() {
        val samples = AirHornSound.samples()
        val seconds = samples.size.toDouble() / AirHornSound.SAMPLE_RATE
        assertTrue("lasts $seconds s", seconds in 1.0..CELEBRATION_MS / 1000.0)
        // Loud enough to hear, with headroom to spare.
        val peak = samples.maxOf { abs(it.toInt()) }
        assertTrue("peak $peak", peak in 8_000..Short.MAX_VALUE * 7 / 10)
        // Quiet in the gaps, sounding in the middle of each blast.
        fun loudness(atSeconds: Double): Int {
            val middle = (atSeconds * AirHornSound.SAMPLE_RATE).toInt()
            return (middle - 200 until middle + 200).maxOf { abs(samples[it].toInt()) }
        }
        val blasts = AirHornSound.BLASTS
        for ((start, length) in blasts) assertTrue(loudness(start + length / 2) > 4_000)
        for ((first, second) in blasts.zipWithNext()) assertEquals(0, loudness((first.first + first.second + second.first) / 2))
        assertTrue(blasts.last().second > 2 * blasts.first().second)
    }

    @Test
    fun boltsStrikeOneAfterAnotherAndAreAllGoneByTheEnd() {
        val strikes = Strike.many(Random(3))
        assertTrue(strikes.size >= 3)
        assertTrue(strikes.zipWithNext().all { (a, b) -> a.atMs < b.atMs })
        for (strike in strikes) {
            assertEquals(0f, strike.brightness(strike.atMs - 1f))
            assertEquals(1f, strike.brightness(strike.atMs + 10f))
            assertEquals(0f, strike.brightness(CELEBRATION_MS.toFloat()))
            // Each bolt runs from the top of the screen to the bottom.
            assertTrue(strike.trunk.first().y < 0f && strike.trunk.last().y > 1f)
            assertTrue(strike.trunk.all { it.x in -0.2f..1.2f })
        }
        // The same move draws the same bolts, so a redraw does not jump.
        assertEquals(strikes.map { it.trunk }, Strike.many(Random(3)).map { it.trunk })
    }

    @Test
    fun theSplashPopsInAndFadesOut() {
        assertTrue(splashScale(0f, pop = true) < 0.5f)
        assertTrue(splashScale(0.12f, pop = true) > 1.1f)
        assertEquals(1f, splashScale(0.2f, pop = true), 0.001f)
        assertEquals(1f, splashScale(0.5f, pop = false))
        assertEquals(0f, splashAlpha(0f, pop = true))
        assertEquals(1f, splashAlpha(0.5f, pop = true))
        assertEquals(0f, splashAlpha(1f, pop = true), 0.001f)
        assertEquals(0f, splashAlpha(1f, pop = false), 0.001f)
    }
}
