package app.offlineothello.engine

import app.offlineothello.game.SearchLimits

/** Fits a search to the device: one thread per core at most, and a hash table it can spare. */
internal class DeviceLimits(
    private val cores: Int,
    private val memoryBytes: Long,
    private val is64Bit: Boolean,
) {
    private val largestHashBits: Int = run {
        val entries = (memoryBytes / MEMORY_SHARE / BYTES_PER_HASH_ENTRY).coerceAtLeast(1L)
        val fitting = Long.SIZE_BITS - 1 - entries.countLeadingZeroBits()
        val addressLimit = if (is64Bit) Int.MAX_VALUE else MAX_HASH_BITS_32
        fitting.coerceAtLeast(MIN_HASH_BITS).coerceAtMost(addressLimit)
    }

    fun applyTo(limits: SearchLimits, batterySaver: Boolean = false): SearchLimits = limits.copy(
        threads = limits.threads.coerceAtMost(cores.coerceAtLeast(1)).coerceAtMost(if (batterySaver) BATTERY_SAVER_THREADS else Int.MAX_VALUE),
        hashBits = limits.hashBits.coerceAtMost(largestHashBits),
    )

    companion object {
        /**
         * Past two threads the reference phone searches barely faster (see ReferencePhone), so on
         * battery saver more would only spend charge.
         */
        const val BATTERY_SAVER_THREADS = 2

        private const val MEMORY_SHARE = 16L

        // 24-byte entries, plus the two smaller tables Edax sizes at a sixteenth each.
        private const val BYTES_PER_HASH_ENTRY = 27L
        private const val MIN_HASH_BITS = 16
        private const val MAX_HASH_BITS_32 = 22
    }
}
