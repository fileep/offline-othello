package app.offlineothello.ui

import android.icu.util.Calendar
import android.icu.util.ChineseCalendar
import android.icu.util.HebrewCalendar
import android.icu.util.TimeZone
import android.icu.util.ULocale
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Works the lunar holiday tables out again from ICU's calendars and the JDK's Umm al-Qura calendar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HolidayCalendarsTest {

    @Test
    fun lunarNewYearsMatchTheChineseCalendar() {
        val chinese = ChineseCalendar(TimeZone.GMT_ZONE, ULocale.ROOT)
        val computed = daysWhere { date ->
            chinese.timeInMillis = noonUtc(date)
            chinese.get(Calendar.MONTH) == 0 && chinese.get(Calendar.DAY_OF_MONTH) == 1 &&
                chinese.get(Calendar.IS_LEAP_MONTH) == 0
        }
        // ICU's moon is a few minutes out, which matters only when the new moon is that close to
        // midnight in Beijing. Published calendars give 6 February 2027 and 3 February 2030.
        val icuSlips = mapOf(LocalDate.of(2027, 2, 7) to LocalDate.of(2027, 2, 6), LocalDate.of(2030, 2, 2) to LocalDate.of(2030, 2, 3))
        assertEquals(computed.map { icuSlips[it] ?: it }, LUNAR_NEW_YEARS)
    }

    @Test
    fun hanukkahStartsOnTheEveOf25Kislev() {
        val hebrew = HebrewCalendar(TimeZone.GMT_ZONE, ULocale.ROOT)
        val computed = daysWhere { date ->
            hebrew.timeInMillis = noonUtc(date.plusDays(1))
            hebrew.get(Calendar.MONTH) == HebrewCalendar.KISLEV && hebrew.get(Calendar.DAY_OF_MONTH) == 25
        }
        assertEquals(computed, HANUKKAH_FIRST_CANDLES)
    }

    @Test
    fun eidAlFitrIsTheFirstOfShawwal() {
        val computed = daysWhere { date ->
            val hijrah = HijrahDate.from(date)
            hijrah.get(ChronoField.MONTH_OF_YEAR) == 10 && hijrah.get(ChronoField.DAY_OF_MONTH) == 1
        }
        assertEquals(computed, EID_AL_FITR_DAYS)
    }

    private fun daysWhere(test: (LocalDate) -> Boolean): List<LocalDate> {
        val found = mutableListOf<LocalDate>()
        var date = LocalDate.of(2026, 1, 1)
        while (date.year <= 2040) {
            if (test(date)) found += date
            date = date.plusDays(1)
        }
        return found
    }

    private fun noonUtc(date: LocalDate) = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
}
