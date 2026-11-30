package app.offlineothello.vision

import app.offlineothello.ui.PHOTO_SIDE
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reads real photos of boards, screenshots and diagrams, labelled by hand (see [PhotoLabels]), the
 * way the app does: shrunk to [PHOTO_SIDE] and then located and read, as an upload with no guide
 * and as a camera photo framed in the guide. Prints how many squares each read right and how far
 * its corners were off, tuned and held-back images apart, and saves each with the outline found
 * (pink) and the true one (blue) to `app/build/vision`. PhotoDeviceTest reads the same images on a
 * phone.
 */
class RealPhotoTest {

    private class Result(
        val label: PhotoLabel,
        /** How the board was found: read, a likely outline offered, or nothing. */
        val found: String,
        val right: Int,
        /** The worst corner's distance from the truth, in squares, or NaN with no outline. */
        val cornerError: Float,
        val black: Int,
        val white: Int,
        val ms: Long,
    ) {
        val cornersRight: Boolean get() = cornerError <= PhotoLabels.CORNERS_RIGHT
    }

    @Test
    fun readsRealPhotos() {
        val results = PhotoLabels.load().map { read(it, guided = false) }
        val table = table(results)
        File("build/vision").mkdirs()
        File("build/vision/real-photos.txt").writeText(table)
        println(table)
        for (r in results) {
            val minimum = PhotoLabels.MINIMUM_RIGHT.getValue(r.label.name)
            assertTrue("${r.label.name}: ${r.right} right, expected at least $minimum\n$table", r.right >= minimum)
            if (r.label.name in PhotoLabels.CORNERS_FOUND) assertTrue("${r.label.name}: corners ${r.cornerError} squares off\n$table", r.cornersRight)
        }
    }

    /** Framing the board in the camera's guide never reads it worse, and finds some boards clutter hides. */
    @Test
    fun readsRealPhotosFramedInTheGuide() {
        val results = PhotoLabels.load().map { read(it, guided = true) }
        val table = table(results)
        File("build/vision").mkdirs()
        File("build/vision/real-photos-guided.txt").writeText(table)
        println(table)
        for (r in results) {
            val minimum = PhotoLabels.MINIMUM_RIGHT_GUIDED[r.label.name] ?: PhotoLabels.MINIMUM_RIGHT.getValue(r.label.name)
            assertTrue("${r.label.name}: ${r.right} right in the guide, expected at least $minimum\n$table", r.right >= minimum)
            if (r.label.name in PhotoLabels.CORNERS_FOUND) assertTrue("${r.label.name}: corners ${r.cornerError} squares off in the guide\n$table", r.cornersRight)
        }
    }

    private fun table(results: List<Result>): String =
        buildString {
            appendLine(String.format("%-20s %-5s %-6s %7s %8s %13s %13s %6s", "Photo", "Set", "Found", "Squares", "Corners", "Black read", "White read", "ms"))
            for (r in results) {
                val truth = r.label.squares
                val corners = if (r.cornerError.isNaN()) "-" else String.format("%.2f sq", r.cornerError)
                appendLine(
                    String.format(
                        "%-20s %-5s %-6s %3d/%-3d %8s %6d of %-4d %6d of %-4d %6d",
                        r.label.name, if (r.label.check) "check" else "tune", r.found, r.right, r.label.known, corners,
                        r.black, truth.count { it == 'B' }, r.white, truth.count { it == 'W' }, r.ms,
                    ),
                )
            }
            for ((set, rows) in results.groupBy { if (it.label.check) "Check" else "Tune" }) {
                appendLine(
                    String.format(
                        "%s: %d of %d squares right (%.1f%%), corners found in %d of %d photos",
                        set, rows.sumOf { it.right }, rows.sumOf { it.label.known }, 100.0 * rows.sumOf { it.right } / rows.sumOf { it.label.known },
                        rows.count { it.cornersRight }, rows.size,
                    ),
                )
            }
        }

    private fun read(label: PhotoLabel, guided: Boolean): Result {
        val original = PhotoLabels.open(label).use { ImageIO.read(it) }
        val shrink = minOf(1f, PHOTO_SIDE.toFloat() / maxOf(original.width, original.height))
        val width = (original.width * shrink).roundToInt()
        val height = (original.height * shrink).roundToInt()
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            drawImage(original.getScaledInstance(width, height, Image.SCALE_AREA_AVERAGING), 0, 0, null)
            dispose()
        }
        val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        val truthCorners = PhotoLabels.truthCorners(label, shrink)
        val guide = if (guided) PhotoLabels.guideAround(label, shrink) else null

        val start = System.nanoTime()
        val search = BoardRecognizer.locate(pixels, width, height, guide)
        // What the player sees: the board read, or the squares inside the outline offered.
        val reading = search.reading ?: search.outline?.let { BoardRecognizer.readSquares(pixels, width, height, it) }
        val ms = (System.nanoTime() - start) / 1_000_000
        val found = when {
            search.reading != null -> "read"
            search.outline != null -> "guess"
            else -> "none"
        }
        val stem = "build/vision/real-${label.name.substringBefore('.')}" + if (guided) "-guided" else ""
        savePhoto(File("$stem.png"), pixels, width, height, reading?.corners, truthCorners)
        // The outlines considered say whether a misread came from the outline or from reading the squares.
        File("$stem-outlines.txt").writeText(
            "true corners ${truthCorners.map { "${it.x.roundToInt()},${it.y.roundToInt()}" }}\n" +
                BoardFinder(pixels, width, height, guide?.flat()).find().joinToString("\n") {
                    "${it.corners.toList().map { c -> c.roundToInt() }} score ${it.score} grid ${it.gridRatio} lines ${it.linesShown} agreement ${it.agreement}"
                } + "\n",
        )

        if (reading == null) return Result(label, found, 0, Float.NaN, 0, 0, ms)
        val score = PhotoLabels.score(reading, label, shrink)
        return Result(label, found, score.right, score.cornerError, reading.blackCount, reading.whiteCount, ms)
    }
}
