package app.offlineothello.engine

import app.offlineothello.game.Difficulties
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceLimitsTest {

    private val strongest = Difficulties.forStop(30).limits()
    private val gigabyte = 1024L * 1024L * 1024L

    @Test
    fun aRoomyPhoneRunsTheSearchUnchanged() {
        assertEquals(strongest, DeviceLimits(8, 12 * gigabyte, is64Bit = true).applyTo(strongest))
    }

    @Test
    fun threadsNeverExceedCores() {
        assertEquals(4, DeviceLimits(4, 12 * gigabyte, is64Bit = true).applyTo(strongest).threads)
    }

    @Test
    fun hashTableShrinksWithMemory() {
        assertEquals(23, DeviceLimits(8, 4 * gigabyte, is64Bit = true).applyTo(strongest).hashBits)
        assertEquals(22, DeviceLimits(8, 3 * gigabyte, is64Bit = true).applyTo(strongest).hashBits)
        assertEquals(22, DeviceLimits(8, 2 * gigabyte, is64Bit = true).applyTo(strongest).hashBits)
        assertEquals(21, DeviceLimits(8, gigabyte, is64Bit = true).applyTo(strongest).hashBits)
    }

    @Test
    fun thirtyTwoBitDevicesKeepAddressSpaceFree() {
        assertEquals(22, DeviceLimits(8, 12 * gigabyte, is64Bit = false).applyTo(strongest).hashBits)
    }

    @Test
    fun aDeviceReportingNoMemoryStillSearches() {
        assertEquals(16, DeviceLimits(0, 0L, is64Bit = true).applyTo(strongest).hashBits)
        assertEquals(1, DeviceLimits(0, 0L, is64Bit = true).applyTo(strongest).threads)
    }

    @Test
    fun batterySaverKeepsSearchesToTwoThreadsWithTheSameBudget() {
        val roomy = DeviceLimits(8, 12 * gigabyte, is64Bit = true)
        val saving = roomy.applyTo(strongest, batterySaver = true)
        assertEquals(2, saving.threads)
        assertEquals(strongest.copy(threads = 2), saving)
        val small = Difficulties.forStop(3).limits()
        assertEquals(small, roomy.applyTo(small, batterySaver = true))
    }

    @Test
    fun smallSearchesAreLeftAlone() {
        val small = Difficulties.forStop(3).limits()
        assertEquals(small, DeviceLimits(2, gigabyte, is64Bit = false).applyTo(small))
    }
}
