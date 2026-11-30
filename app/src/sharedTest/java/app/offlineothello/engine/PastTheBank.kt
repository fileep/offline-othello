package app.offlineothello.engine

import java.time.LocalDate

/**
 * A day past the shipped daily puzzles, and its puzzle as [PuzzleBank.encode] writes it, built by
 * the engine on the computer. Every phone must build the very same one (see PuzzleDeviceTest).
 */
internal object PastTheBank {
    val DAY: Long = LocalDate.of(2033, 3, 1).toEpochDay()

    const val PUZZLE = "2033-03-01|3f3a00e8d0f8247e|57f172f061800|B|g7:4,a3:-2,b2:-10,h7:-10,a2:-16|1|CORNER_GIFT||||"
}
