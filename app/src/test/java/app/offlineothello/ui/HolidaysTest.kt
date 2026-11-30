package app.offlineothello.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidaysTest {

    @Test
    fun easterSundayFollowsTheComputus() {
        assertEquals(day("2026-04-05"), easterSunday(2026))
        assertEquals(day("2027-03-28"), easterSunday(2027))
        assertEquals(day("2035-03-25"), easterSunday(2035))
        assertEquals(day("2038-04-25"), easterSunday(2038))
    }

    @Test
    fun easterRunsFromGoodFridayToEasterMonday() {
        assertOn(null, "2026-04-02")
        assertOn(Holiday.EASTER, "2026-04-03", "2026-04-05", "2026-04-06")
        assertOn(null, "2026-04-07")
        assertOn(Holiday.EASTER, "2027-03-26", "2027-03-29")
    }

    @Test
    fun newYearCrossesTheYearBoundary() {
        assertOn(Holiday.WINTER, "2026-12-30")
        assertOn(Holiday.NEW_YEAR, "2026-12-31", "2027-01-01")
        assertOn(null, "2027-01-02")
    }

    @Test
    fun halloweenThenTheDayOfTheDead() {
        assertOn(null, "2026-10-30")
        assertOn(Holiday.HALLOWEEN, "2026-10-31")
        assertOn(Holiday.DAY_OF_THE_DEAD, "2026-11-01", "2026-11-02")
        assertOn(null, "2026-11-03")
    }

    @Test
    fun fixedDays() {
        assertOn(Holiday.VALENTINES, "2026-02-14")
        assertOn(Holiday.PI_DAY, "2026-03-14")
        assertOn(Holiday.ST_PATRICKS, "2026-03-17")
        assertOn(Holiday.EARTH_DAY, "2026-04-22")
        assertOn(Holiday.CHRISTMAS, "2026-12-24", "2026-12-25", "2026-12-26")
        assertOn(Holiday.WINTER, "2026-12-01", "2026-12-23", "2026-12-27")
    }

    @Test
    fun ordinaryDaysHaveNoHoliday() {
        assertOn(null, "2026-06-15", "2026-09-10", "2027-07-04", "2026-11-30")
    }

    @Test
    fun lunarTablesIn2026And2027() {
        assertOn(null, "2026-02-16")
        assertOn(Holiday.LUNAR_NEW_YEAR, "2026-02-17", "2026-02-19")
        assertOn(null, "2026-02-20")
        assertOn(Holiday.LUNAR_NEW_YEAR, "2027-02-06", "2027-02-08")

        assertOn(Holiday.DIWALI, "2026-11-07", "2026-11-08", "2026-11-09")
        assertOn(null, "2026-11-10")
        assertOn(Holiday.DIWALI, "2027-10-28", "2027-10-29", "2027-10-30")

        assertOn(Holiday.WINTER, "2026-12-03")
        assertOn(Holiday.HANUKKAH, "2026-12-04", "2026-12-12")
        assertOn(Holiday.WINTER, "2026-12-13")

        assertOn(Holiday.EID_AL_FITR, "2026-03-20", "2026-03-22")
        assertOn(null, "2026-03-23")
        assertOn(Holiday.EID_AL_FITR, "2027-03-09", "2027-03-11")
    }

    @Test
    fun theMoreSpecificHolidayWins() {
        // Hanukkah 2027 starts on Christmas Eve and runs into the new year.
        assertOn(Holiday.CHRISTMAS, "2027-12-24", "2027-12-26")
        assertOn(Holiday.HANUKKAH, "2027-12-27", "2027-12-30")
        assertOn(Holiday.NEW_YEAR, "2027-12-31", "2028-01-01")
        assertOn(null, "2028-01-02")
        // Valentine's Day falls in the Lunar New Year's three days in 2029, Earth Day on Easter Monday in 2030.
        assertOn(Holiday.LUNAR_NEW_YEAR, "2029-02-13")
        assertOn(Holiday.VALENTINES, "2029-02-14")
        assertOn(Holiday.EASTER, "2030-04-21")
        assertOn(Holiday.EASTER, "2030-04-22")
        // Diwali's three days take in Halloween in 2035.
        assertOn(Holiday.DIWALI, "2035-10-30")
        assertOn(Holiday.HALLOWEEN, "2035-10-31")
    }

    @Test
    fun everyDayFrom2026To2040HasAnAnswerAndEveryHolidayComesUp() {
        val seen = mutableMapOf<Holiday, Int>()
        var date = day("2026-01-01")
        while (date.year <= 2040) {
            holidayOn(date)?.let { seen[it] = (seen[it] ?: 0) + 1 }
            date = date.plusDays(1)
        }
        for (holiday in Holiday.entries) {
            assertTrue("$holiday never comes up", (seen[holiday] ?: 0) > 0)
        }
    }

    @Test
    fun everyLunarTableHasOneEntryAYear() {
        for ((name, table) in mapOf("Lunar New Year" to LUNAR_NEW_YEARS, "Diwali" to DIWALI_DAYS, "Hanukkah" to HANUKKAH_FIRST_CANDLES)) {
            assertEquals(name, (2026..2040).toList(), table.map { it.year })
        }
        assertEquals((2026..2040).toList(), EID_AL_FITR_DAYS.map { it.year }.distinct())
        assertEquals(EID_AL_FITR_DAYS.sorted(), EID_AL_FITR_DAYS)
    }

    private fun assertOn(expected: Holiday?, vararg days: String) {
        for (each in days) {
            val holiday = holidayOn(day(each))
            if (expected == null) assertNull(each, holiday) else assertEquals(each, expected, holiday)
        }
    }

    private fun day(iso: String) = LocalDate.parse(iso)
}
