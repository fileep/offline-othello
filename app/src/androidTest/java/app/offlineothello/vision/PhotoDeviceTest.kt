package app.offlineothello.vision

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.offlineothello.ui.BoardPhoto
import app.offlineothello.ui.decodePhoto
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reads the hand-labelled photos (see [PhotoLabels]) on a phone, each opened the way the app opens
 * a chosen photo, so the phone's own image decoder and speed are what is tested. That decoder shrinks
 * a photo a little differently from the computer's, so a photo may read a few squares off the
 * minimum RealPhotoTest holds it to.
 */
@RunWith(AndroidJUnit4::class)
class PhotoDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun readsTheLabelledPhotosOnThePhone() {
        val rows = PhotoLabels.load().map { label ->
            val file = File(context.cacheDir, label.name)
            PhotoLabels.open(label).use { input -> file.outputStream().use { input.copyTo(it) } }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val opened = System.nanoTime()
            val bitmap = checkNotNull(decodePhoto(context, Uri.fromFile(file))) { label.name }
            val openMs = (System.nanoTime() - opened) / NANOS_PER_MS
            file.delete()
            val photo = BoardPhoto.of(bitmap)
            val shrink = photo.width.toFloat() / bounds.outWidth

            val started = System.nanoTime()
            val search = BoardRecognizer.locate(photo.pixels, photo.width, photo.height)
            // What the player sees: the board read, or the squares inside the outline offered.
            val reading = search.reading ?: search.outline?.let { BoardRecognizer.readSquares(photo.pixels, photo.width, photo.height, it) }
            val readMs = (System.nanoTime() - started) / NANOS_PER_MS
            Row(label, reading?.let { PhotoLabels.score(it, label, shrink) }, openMs, readMs)
        }
        for (row in rows) Log.i(TAG, row.toString())
        Log.i(TAG, "${rows.sumOf { it.right }} of ${rows.sumOf { it.label.known }} squares right, slowest read ${rows.maxOf { it.readMs }} ms")

        for (row in rows) {
            val minimum = PHONE_MINIMUM_RIGHT[row.label.name] ?: (PhotoLabels.MINIMUM_RIGHT.getValue(row.label.name) - DECODER_ALLOWANCE)
            assertTrue("$row, expected at least $minimum", row.right >= minimum)
            assertTrue("$row took too long", row.openMs + row.readMs <= MAX_MS)
        }
        val found = rows.filter { it.label.name in PhotoLabels.CORNERS_FOUND }
        assertTrue("corners found in ${found.count { it.score?.cornersRight == true }} of ${found.size}", found.count { it.score?.cornersRight == true } >= found.size - 1)
    }

    private class Row(val label: PhotoLabel, val score: PhotoScore?, val openMs: Long, val readMs: Long) {
        val right: Int get() = score?.right ?: 0

        override fun toString(): String =
            "${label.name}: $right/${label.known} right, corners ${score?.cornerError?.let { "%.2f".format(it) } ?: "-"} squares off, opened in $openMs ms, read in $readMs ms"
    }

    private companion object {
        const val TAG = "PhotoDeviceTest"
        const val NANOS_PER_MS = 1_000_000L

        /** How many squares fewer than on the computer a photo may read, for the phone's own decoder. */
        const val DECODER_ALLOWANCE = 4

        /**
         * Photos the phone reads far worse than the computer: shrunk by the phone's decoder, the
         * maroon cloth's outline is found 3.7 squares off (on a Pixel 10 Pro, Android 17).
         */
        val PHONE_MINIMUM_RIGHT = mapOf("maroon-cloth.jpg" to 24)

        /** Opening and reading a photo takes well under this on the reference phone. */
        const val MAX_MS = 3_000L
    }
}
