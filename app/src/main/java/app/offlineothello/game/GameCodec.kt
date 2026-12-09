package app.offlineothello.game

data class SavedGame(
    val game: Game,
    val human: Disc,
    val difficultyStop: Int,
    val resultRecorded: Boolean,
    val mode: GameMode = GameMode.VS_ENGINE,
    val hardcore: Boolean = false,
    val fromSetup: Boolean = false,
    val analysisUsed: Boolean = false,
    /** A timed game's clocks, stopped, or null when it is not timed. */
    val clock: GameClock? = null,
    /** The side whose time ran out, which lost the game whatever the discs say. */
    val timedOut: Disc? = null,
    /** Hardcore from the first move and never switched off, so a win counts as a hardcore win. */
    val hardcoreWholeGame: Boolean = hardcore,
) {
    /** Until the player has put down a disc there is nothing worth continuing. */
    val playerHasMoved: Boolean get() = game.hasMoveBy(human, bothSides = mode != GameMode.VS_ENGINE)
}

/** A finished game, identified by [whenMs]. A resignation is a loss whatever the discs say, and so is running out of time. */
data class ArchivedGame(val whenMs: Long, val resigned: Boolean, val saved: SavedGame, val favorite: Boolean = false) {
    val result: GameResult
        get() = saved.game.resultFor(saved.human).let {
            val timedOut = saved.timedOut
            when {
                resigned -> it.copy(outcome = Outcome.LOSS)
                timedOut != null -> it.copy(outcome = if (timedOut == saved.human) Outcome.LOSS else Outcome.WIN)
                else -> it
            }
        }
}

object GameCodec {
    private const val VERSION = "4"
    private const val VERSION_WITHOUT_CLOCK = "3"
    private const val VERSION_WITHOUT_FLAGS = "2"
    private const val VERSION_WITHOUT_MODE = "1"
    private const val FIELD = ";"
    private const val MOVE = ","
    private const val FIELD_COUNT = 15
    private const val FIELD_COUNT_WITHOUT_CLOCK = 12
    private const val FIELD_COUNT_WITHOUT_FLAGS = 9
    private const val CLOCK_PARTS = 3
    private const val ARCHIVE_FIELD = "|"
    private const val ARCHIVE_FIELD_COUNT = 4
    private const val ARCHIVE_FIELD_COUNT_WITHOUT_FAVORITE = 3

    fun encode(saved: SavedGame): String = listOf(
        VERSION,
        java.lang.Long.toHexString(saved.game.start.black),
        java.lang.Long.toHexString(saved.game.start.white),
        saved.game.start.sideToMove.name,
        saved.human.name,
        saved.difficultyStop.toString(),
        flag(saved.resultRecorded),
        saved.game.history.joinToString(MOVE) { it.square.toString() },
        saved.mode.name,
        flag(saved.hardcore),
        flag(saved.fromSetup),
        flag(saved.analysisUsed),
        saved.clock?.let { listOf(it.limitMs, it.blackMs, it.whiteMs).joinToString(MOVE) }.orEmpty(),
        saved.timedOut?.name.orEmpty(),
        flag(saved.hardcoreWholeGame),
    ).joinToString(FIELD)

    private fun flag(on: Boolean): String = if (on) "1" else "0"

    /** A clock saved as its limit and each side's time left, or null for an empty field. */
    private fun decodeClock(text: String): GameClock? {
        if (text.isEmpty()) return null
        val (limit, black, white) = text.split(MOVE).also { require(it.size == CLOCK_PARTS) }.map { it.toLong() }
        return GameClock(limit, black, white)
    }

    fun encodeArchived(archived: ArchivedGame): String =
        listOf(archived.whenMs.toString(), flag(archived.resigned), encode(archived.saved), flag(archived.favorite))
            .joinToString(ARCHIVE_FIELD)

    /** Returns null for anything that is not a valid archived game. Games archived before favorites read as not favorite. */
    fun decodeArchived(text: String): ArchivedGame? {
        val fields = text.split(ARCHIVE_FIELD)
        if (fields.size != ARCHIVE_FIELD_COUNT && fields.size != ARCHIVE_FIELD_COUNT_WITHOUT_FAVORITE) return null
        val whenMs = fields[0].toLongOrNull() ?: return null
        val saved = decode(fields[2]) ?: return null
        return ArchivedGame(whenMs, fields[1] == "1", saved, favorite = fields.getOrNull(3) == "1")
    }

    /** Returns null for anything that is not a valid saved game. */
    fun decode(text: String): SavedGame? = try {
        val fields = text.split(FIELD)
        val hasClock = fields.size == FIELD_COUNT && fields[0] == VERSION
        val hasFlags = hasClock || (fields.size == FIELD_COUNT_WITHOUT_CLOCK && fields[0] == VERSION_WITHOUT_CLOCK)
        val hasMode = hasFlags || (fields.size == FIELD_COUNT_WITHOUT_FLAGS && fields[0] == VERSION_WITHOUT_FLAGS)
        require(hasMode || (fields.size == FIELD_COUNT_WITHOUT_FLAGS - 1 && fields[0] == VERSION_WITHOUT_MODE))
        val start = Position(
            black = java.lang.Long.parseUnsignedLong(fields[1], 16),
            white = java.lang.Long.parseUnsignedLong(fields[2], 16),
            sideToMove = Disc.valueOf(fields[3]),
        )
        val stop = fields[5].toInt()
        require(stop in Difficulties.MIN_STOP..Difficulties.MAX_STOP)
        val moves = if (fields[7].isEmpty()) emptyList() else fields[7].split(MOVE).map { it.toInt() }
        val hardcore = hasFlags && fields[9] == "1"
        SavedGame(
            game = Game.replay(start, moves),
            human = Disc.valueOf(fields[4]),
            difficultyStop = stop,
            resultRecorded = fields[6] == "1",
            mode = if (hasMode) GameMode.valueOf(fields[8]) else GameMode.VS_ENGINE,
            hardcore = hardcore,
            fromSetup = hasFlags && fields[10] == "1",
            analysisUsed = hasFlags && fields[11] == "1",
            clock = if (hasClock) decodeClock(fields[12]) else null,
            timedOut = if (hasClock && fields[13].isNotEmpty()) Disc.valueOf(fields[13]) else null,
            // Older saves did not track it, so their hardcore games are taken at their word.
            hardcoreWholeGame = if (hasClock) fields[14] == "1" else hardcore,
        )
    } catch (ignored: IllegalArgumentException) {
        null
    }
}
