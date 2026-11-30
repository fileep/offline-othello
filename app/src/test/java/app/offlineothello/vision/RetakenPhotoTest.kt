package app.offlineothello.vision

import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The developer's own photos taken again a little differently, as the camera might take them on
 * another try: each turned up to 4°, tilted, held further off and moved, its exposure changed and
 * saved as a JPEG, at the 750 by 1000 pixels the app reads a camera photo at. The board must be
 * found on every try, since a reader that finds it in one photo but not the next is no help.
 */
class RetakenPhotoTest {

    @Test
    fun findsTheBoardOnEveryTry() {
        val labels = PhotoLabels.load().filter { it.name in PHOTOS }
        assumeTrue("The developer's own photos are not in the public repository", labels.isNotEmpty())
        val random = Random(SEED)
        val table = StringBuilder()
        val failures = ArrayList<String>()
        for (label in labels) {
            val image = PhotoLabels.open(label).use { ImageIO.read(it) }
            val source = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
            repeat(TRIES) { attempt ->
                val (pixels, corners) = retake(source, image.width, image.height, label.corners, random)
                val retaken = PhotoLabel(label.name, label.check, corners, label.squares)
                val search = BoardRecognizer.locate(pixels, WIDTH, HEIGHT)
                val reading = search.reading ?: search.outline?.let { BoardRecognizer.readSquares(pixels, WIDTH, HEIGHT, it) }
                val score = reading?.let { PhotoLabels.score(it, retaken, 1f) }
                val stem = label.name.substringBefore('.')
                savePhoto(File("build/vision/retaken-$stem-$attempt.png"), pixels, WIDTH, HEIGHT, reading?.corners, corners)
                val line = String.format("%-24s try %d  %2d/64  corners %s", label.name, attempt, score?.right ?: 0, score?.let { "%.2f".format(it.cornerError) } ?: "-")
                table.appendLine(line)
                val enough = PhotoLabels.MINIMUM_RIGHT.getValue(label.name) - SLACK
                if (score == null || !score.cornersRight || score.right < enough) failures += line
            }
        }
        File("build/vision").mkdirs()
        File("build/vision/retaken.txt").writeText(table.toString())
        println(table)
        assertTrue("Not found on every try:\n${failures.joinToString("\n")}\n\n$table", failures.isEmpty())
    }

    /**
     * [source], [width] by [height], seen again from a little further off, turned and tilted, as
     * ARGB pixels [WIDTH] by [HEIGHT], with [corners] where they land.
     */
    private fun retake(source: IntArray, width: Int, height: Int, corners: List<PhotoPoint>, random: Random): Pair<IntArray, List<PhotoPoint>> {
        fun between(low: Double, high: Double) = low + (high - low) * random.nextDouble()
        val zoom = between(0.75, 1.0)
        val angle = Math.toRadians(between(-4.0, 4.0))
        val cx = WIDTH / 2 + between(-0.08, 0.08) * WIDTH
        val cy = HEIGHT / 2 + between(-0.06, 0.06) * HEIGHT
        // Where the photo's own corners land: turned, shrunk, moved, and each pulled a little apart for tilt.
        val frame = FloatArray(8)
        for ((i, f) in listOf(-0.5 to -0.5, 0.5 to -0.5, 0.5 to 0.5, -0.5 to 0.5).withIndex()) {
            val x = f.first * WIDTH * zoom * (1 + between(-0.06, 0.06))
            val y = f.second * HEIGHT * zoom * (1 + between(-0.06, 0.06))
            frame[2 * i] = (cx + x * cos(angle) - y * sin(angle)).toFloat()
            frame[2 * i + 1] = (cy + x * sin(angle) + y * cos(angle)).toFloat()
        }
        // Both maps work on coordinates scaled to about 0 to 8, which keeps the fit well conditioned.
        val sourceRect = floatArrayOf(0f, 0f, 8f, 0f, 8f, 8f, 0f, 8f)
        val framed = FloatArray(8) { if (it % 2 == 0) frame[it] / WIDTH * 8 else frame[it] / HEIGHT * 8 }
        val back = checkNotNull(fitHomography(framed, sourceRect))
        val forward = checkNotNull(fitHomography(sourceRect, framed))
        val gamma = between(0.75, 1.35)
        val gain = between(0.85, 1.12)
        val point = FloatArray(2)
        val out = IntArray(WIDTH * HEIGHT)
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
            back.map((x + 0.5f) / WIDTH * 8, (y + 0.5f) / HEIGHT * 8, point)
            val sx = point[0] / 8 * width - 0.5f
            val sy = point[1] / 8 * height - 0.5f
            out[y * WIDTH + x] = if (sx < 0 || sy < 0 || sx >= width - 1 || sy >= height - 1) BACKGROUND else exposed(sample(source, width, sx, sy), gamma, gain)
        }
        val moved = corners.map { c ->
            forward.map(c.x / width * 8, c.y / height * 8, point)
            PhotoPoint(point[0] / 8 * WIDTH, point[1] / 8 * HEIGHT)
        }
        return jpegRoundTrip(out, WIDTH, HEIGHT, random.nextInt(60, 93) / 100f) to moved
    }

    /** The color at [x], [y] in [pixels], [width] wide, blended from the four pixels around it. */
    private fun sample(pixels: IntArray, width: Int, x: Float, y: Float): Int {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        var argb = 0xFF shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            fun at(px: Int, py: Int) = (pixels[py * width + px] shr shift) and 255
            val top = at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx
            val bottom = at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx
            argb = argb or ((top * (1 - fy) + bottom * fy).roundToInt().coerceIn(0, 255) shl shift)
        }
        return argb
    }

    private fun exposed(argb: Int, gamma: Double, gain: Double): Int {
        var out = 0xFF shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            val value = ((argb shr shift) and 255) / 255.0
            out = out or ((gain * value.pow(gamma)).coerceIn(0.0, 1.0) * 255).roundToInt().shl(shift)
        }
        return out
    }

    private companion object {
        val PHOTOS = setOf("user-monitor-photo.jpg", "user-light-board.jpg", "user-green-site.jpg")
        const val TRIES = 6
        const val SEED = 7
        const val WIDTH = 750
        const val HEIGHT = 1000

        /** A try may read a few squares fewer than the photo itself must. */
        const val SLACK = 4
        val BACKGROUND = 0xFF14161A.toInt()
    }
}
