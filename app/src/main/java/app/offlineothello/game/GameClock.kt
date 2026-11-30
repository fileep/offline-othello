package app.offlineothello.game

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The clocks of a timed game: [limitMs] each to start with, and what [blackMs] and [whiteMs] had
 * left when last brought up to date. [running] is the side whose time is going down, counted from
 * [since]; times are whatever clock the caller reads, in milliseconds.
 */
data class GameClock(
    val limitMs: Long,
    val blackMs: Long = limitMs,
    val whiteMs: Long = limitMs,
    val running: Disc? = null,
    val since: Long = 0L,
) {
    init {
        require(limitMs > 0L && blackMs >= 0L && whiteMs >= 0L) { "A clock needs time to count down" }
    }

    /** What [side] had left when the clock was last brought up to date, which is what it shows. */
    fun shownMs(side: Disc): Long = if (side == Disc.BLACK) blackMs else whiteMs

    /** What [side] has left at [now], never below zero. */
    fun leftMs(side: Disc, now: Long): Long =
        if (side == running) (shownMs(side) - (now - since)).coerceAtLeast(0L) else shownMs(side)

    /** Counts the running side's time down to [now], and keeps it running from there. */
    fun settled(now: Long): GameClock {
        val side = running ?: return this
        val left = leftMs(side, now)
        return if (side == Disc.BLACK) copy(blackMs = left, since = now) else copy(whiteMs = left, since = now)
    }

    /** Stops at [now], keeping what each side has left. */
    fun stopped(now: Long): GameClock = if (running == null) this else settled(now).copy(running = null, since = 0L)

    /** [side]'s time going down from [now], stopping the other side's first. */
    fun runningFor(side: Disc, now: Long): GameClock =
        if (running == side) this else stopped(now).copy(running = side, since = now)

    /** Both sides back to the full time, stopped. */
    fun reset(): GameClock = GameClock(limitMs)

    /** Stopped with no time left for [side]. */
    fun ranOut(side: Disc): GameClock =
        if (side == Disc.BLACK) copy(blackMs = 0L, running = null, since = 0L) else copy(whiteMs = 0L, running = null, since = 0L)

    companion object {
        const val DEFAULT_SECONDS = 5 * 60

        /** Half a minute, the least a player can be given. */
        const val MIN_SECONDS = 30
        const val MAX_SECONDS = 180 * 60
        const val SECONDS_PER_MINUTE = 60
        const val MS_PER_SECOND = 1_000L

        fun ofSeconds(seconds: Int): GameClock = GameClock(seconds.coerceIn(MIN_SECONDS, MAX_SECONDS) * MS_PER_SECOND)

        /** [seconds] as the minutes field shows them: 90 is "1.5" and 300 is "5". */
        fun minutesText(seconds: Int): String =
            BigDecimal(seconds).divide(BigDecimal(SECONDS_PER_MINUTE), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

        /** Minutes as typed, such as "1.5" or "2,25", in whole seconds, or null when they are no number. */
        fun secondsOf(minutes: String): Int? =
            minutes.replace(',', '.').toBigDecimalOrNull()
                ?.multiply(BigDecimal(SECONDS_PER_MINUTE))
                ?.setScale(0, RoundingMode.HALF_UP)
                ?.toInt()

        /** How long until a clock showing [leftMs] changes, as it shows whole seconds rounded up. */
        fun untilNextSecond(leftMs: Long): Long = (leftMs - 1L).mod(MS_PER_SECOND) + 1L

        /** [ms] as a clock shows it, such as 4:59 or 1:02:30, rounded up to the second so 0:00 means out of time. */
        fun format(ms: Long): String {
            val seconds = (ms.coerceAtLeast(0L) + MS_PER_SECOND - 1L) / MS_PER_SECOND
            val hours = seconds / 3_600
            val rest = twoDigits(seconds % 60)
            return if (hours > 0) "$hours:${twoDigits(seconds / 60 % 60)}:$rest" else "${seconds / 60}:$rest"
        }

        private fun twoDigits(value: Long): String = value.toString().padStart(2, '0')
    }
}
