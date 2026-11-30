package app.offlineothello.vision

import java.io.InputStream
import kotlin.math.hypot

/** A board image in `photos/`, with its corners and squares labelled by hand. */
internal class PhotoLabel(val name: String, val check: Boolean, val corners: List<PhotoPoint>, val squares: String) {
    /** The squares labelled, all but those marked `?`. */
    val known: Int get() = squares.count { it != '?' }
}

/** How a reading compares with its label. */
internal class PhotoScore(
    val right: Int,
    /** The worst corner's distance from the truth, in squares. */
    val cornerError: Float,
) {
    val cornersRight: Boolean get() = cornerError <= PhotoLabels.CORNERS_RIGHT
}

/**
 * The hand-labelled photos of boards, screenshots and diagrams in `photos/labels.txt` (sources in
 * `photos/SOURCES.md`), shared by RealPhotoTest on the computer and PhotoDeviceTest on a phone.
 */
internal object PhotoLabels {

    /**
     * The developer's own phone photos. They are kept out of the public repository, so a copy
     * without them leaves them out here instead of failing; every other photo must be present.
     */
    val DEVELOPER_PHOTOS = setOf("user-monitor-photo.jpg", "user-light-board.jpg", "user-green-site.jpg")

    private fun present(name: String) = javaClass.classLoader!!.getResource("photos/$name") != null

    fun open(label: PhotoLabel): InputStream =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream("photos/${label.name}")) { label.name }

    fun load(): List<PhotoLabel> {
        val text = checkNotNull(javaClass.classLoader!!.getResourceAsStream("photos/labels.txt")).bufferedReader().readText()
        val labels = ArrayList<PhotoLabel>()
        var fields = HashMap<String, String>()
        fun finish() {
            if (fields.isEmpty()) return
            val numbers = fields.getValue("corners").split(' ').map { it.toFloat() }
            val squares = fields.getValue("rows").replace(" ", "")
            require(squares.length == 64) { "${fields["photo"]}: ${squares.length} squares" }
            labels += PhotoLabel(fields.getValue("photo"), fields["set"] == "check", List(4) { PhotoPoint(numbers[2 * it], numbers[2 * it + 1]) }, squares)
            fields = HashMap()
        }
        for (line in text.lines().map { it.trim() }) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val key = line.substringBefore(' ')
            if (key == "photo") finish()
            fields[key] = line.substringAfter(' ')
        }
        finish()
        return labels.filter { it.name !in DEVELOPER_PHOTOS || present(it.name) }
    }

    /** [label]'s corners on the photo shrunk by [shrink], as the reader sees it. */
    fun truthCorners(label: PhotoLabel, shrink: Float): List<PhotoPoint> = label.corners.map { PhotoPoint(it.x * shrink, it.y * shrink) }

    /** How many squares [reading] got right, and how far its corners are off, on the photo shrunk by [shrink]. */
    fun score(reading: BoardReading, label: PhotoLabel, shrink: Float): PhotoScore {
        val truthCorners = truthCorners(label, shrink)
        val cell = (0 until 4).sumOf { i ->
            val a = truthCorners[i]
            val b = truthCorners[(i + 1) % 4]
            hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        }.toFloat() / 32f
        // The board may be read from any of its four sides; the turn whose corners fit best is the one compared.
        val turn = (0 until 4).minBy { k -> cornerError(reading.corners, truthCorners, k) }
        val error = cornerError(reading.corners, truthCorners, turn) / cell
        var right = 0
        for (square in 0 until 64) {
            var file = square % 8
            var rank = square / 8
            repeat(turn) { val next = 7 - rank; rank = file; file = next }
            val truth = label.squares[rank * 8 + file]
            val read = when (reading.squares[square]) {
                SquareReading.BLACK -> 'B'
                SquareReading.WHITE -> 'W'
                SquareReading.EMPTY -> '.'
            }
            if (truth == read) right++
        }
        return PhotoScore(right, error)
    }

    /** The farthest any corner found is from the true one, with the found corners turned on by [turn]. */
    private fun cornerError(found: List<PhotoPoint>, truth: List<PhotoPoint>, turn: Int): Float =
        (0 until 4).maxOf { i -> hypot(found[i].x - truth[(i + turn) % 4].x, found[i].y - truth[(i + turn) % 4].y) }

    /** Corners within this share of a square of the truth count as found. */
    const val CORNERS_RIGHT = 0.5f

    /**
     * The fewest squares each photo must read right on the computer, a little under what it reads
     * now, so a change that reads them worse shows. Not read yet: the wooden board with holes for
     * pegs, where an empty hole looks like a dark disc; the photo of a board far off with a hand over
     * it and the dim photo of a full board, whose boards are not found; the Oric screen, whose white
     * discs are outlines; and the diagram with outlined white discs, whose grid is found a square off.
     * The phones show the board's green above the grid too, and the grid is found a row too high,
     * so what they read swings with small changes to the reader: the first phone, whose discs are
     * all black, reads a few half-covered squares as a faint second kind of disc.
     *
     * The developer's own photos must read all but a few squares, with both colors: this app on a
     * monitor, where discs crowd the board and the screen's own green runs past it; a pale web
     * board whose white discs are hardly lighter than it and streaked with moire; and a green web
     * board in a dark frame of coordinates.
     */
    val MINIMUM_RIGHT = mapOf(
        "cannes-blue.jpg" to 62,
        "green-start.jpg" to 62,
        "teal-felt-hand.jpg" to 60,
        "lime-white-lines.jpg" to 62,
        "tournament-b.jpg" to 62,
        "tournament-d.jpg" to 62,
        "wooden-pegs.jpg" to 8,
        "maroon-cloth.jpg" to 50,
        "cookies-midgame.jpg" to 50,
        "phone-screen-1.jpg" to 46,
        "tournament-a.jpg" to 60,
        "magnetic-on-bed.jpg" to 62,
        "cookies-start.jpg" to 60,
        "phone-screen-2.jpg" to 50,
        "diagram-wood-frame.png" to 62,
        "diagram-hollow-a.png" to 22,
        "diagram-hollow-start.png" to 58,
        "app-lime-highlight.png" to 62,
        "app-lime-full.png" to 62,
        "gnome-reversi.jpg" to 62,
        "iagno-stars.png" to 62,
        "iagno-start.png" to 62,
        "iagno-navy.png" to 62,
        "iagno-full.png" to 62,
        "ntest-window.png" to 62,
        "diagram-thai-mid.png" to 62,
        "diagram-thai-late.png" to 62,
        "diagram-white-lines.png" to 60,
        "oric-reversi.png" to 0,
        "family-floor.jpg" to 0,
        "family-late-c.jpg" to 0,
        "user-monitor-photo.jpg" to 60,
        "user-light-board.jpg" to 60,
        "user-green-site.jpg" to 61,
    )

    /**
     * The fewest squares some photos must read when framed in the camera's guide, where the guide
     * finds boards that clutter hides otherwise; every other photo must still read [MINIMUM_RIGHT].
     * The Oric screen's outline is still a square off in the guide, so its count swings a little.
     */
    val MINIMUM_RIGHT_GUIDED = mapOf(
        "family-floor.jpg" to 56,
        "family-late-c.jpg" to 56,
        "oric-reversi.png" to 52,
    )

    /** Photos whose corners must be found. */
    val CORNERS_FOUND = setOf(
        "cannes-blue.jpg", "green-start.jpg", "lime-white-lines.jpg", "tournament-b.jpg",
        "tournament-d.jpg", "wooden-pegs.jpg", "magnetic-on-bed.jpg", "cookies-start.jpg",
        "diagram-wood-frame.png", "diagram-hollow-start.png", "app-lime-highlight.png", "app-lime-full.png",
        "gnome-reversi.jpg", "iagno-stars.png", "iagno-start.png", "iagno-navy.png", "iagno-full.png",
        "ntest-window.png", "diagram-thai-mid.png", "diagram-thai-late.png", "diagram-white-lines.png",
        "user-monitor-photo.jpg", "user-light-board.jpg", "user-green-site.jpg",
    )

    /**
     * A square guide around [label]'s board on the photo shrunk by [shrink], a little larger than
     * the board, as a player would frame it in the camera.
     */
    fun guideAround(label: PhotoLabel, shrink: Float): List<PhotoPoint> {
        val corners = truthCorners(label, shrink)
        val middleX = corners.sumOf { it.x.toDouble() }.toFloat() / 4f
        val middleY = corners.sumOf { it.y.toDouble() }.toFloat() / 4f
        val half = GUIDE_MARGIN * maxOf(corners.maxOf { it.x } - corners.minOf { it.x }, corners.maxOf { it.y } - corners.minOf { it.y }) / 2f
        return listOf(
            PhotoPoint(middleX - half, middleY - half), PhotoPoint(middleX + half, middleY - half),
            PhotoPoint(middleX + half, middleY + half), PhotoPoint(middleX - half, middleY + half),
        )
    }

    /** How much larger than the board a player frames it in the guide. */
    private const val GUIDE_MARGIN = 1.15f
}
