package app.offlineothello.vision

import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import java.io.File
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reads synthetic photos of boards with known positions: many board colors, tilted and turned,
 * with glare, shade, blur, noise and JPEG, and photos of screens. Each photo is saved with the
 * outline found (pink) and the true one (blue) to `app/build/vision`, and the scores to
 * `app/build/vision/accuracy.txt`.
 */
class BoardRecognizerTest {

    private class Scenario(val name: String, val hard: Boolean, val make: () -> Pair<SyntheticPhoto, IntArray>)

    private class Result(val name: String, val hard: Boolean, val correct: Int, val cornerError: Float, val ms: Long)

    @Test
    fun readsEveryScenario() {
        val results = scenarios().map(::run)
        val table = buildString {
            appendLine(String.format("%-46s %-5s %7s %10s %6s", "Scenario", "Kind", "Squares", "Corner off", "ms"))
            for (r in results) {
                val corners = if (r.cornerError.isNaN()) "-" else String.format("%.2f sq", r.cornerError)
                appendLine(String.format("%-46s %-5s %4d/64 %10s %6d", r.name, if (r.hard) "hard" else "clean", r.correct, corners, r.ms))
            }
            val clean = results.filter { !it.hard }
            val hard = results.filter { it.hard }
            appendLine(String.format("Clean: %d of %d photos read perfectly", clean.count { it.correct == 64 }, clean.size))
            appendLine(String.format("Hard: %d of %d photos with 62 or more right, %d perfect", hard.count { it.correct >= 62 }, hard.size, hard.count { it.correct == 64 }))
        }
        File("build/vision").mkdirs()
        File("build/vision/accuracy.txt").writeText(table)
        println(table)
        val failures = results.filter { it.correct < if (it.hard) 62 else 64 }
        assertTrue("Misread:\n$table", failures.isEmpty())
    }

    private fun run(scenario: Scenario): Result {
        val (photo, truth) = scenario.make()
        val start = System.nanoTime()
        val reading = BoardRecognizer.recognize(photo.pixels, photo.width, photo.height)
        val ms = (System.nanoTime() - start) / 1_000_000
        val correct = reading?.squares?.withIndex()?.count { (square, read) -> read.ordinal == truth[square] } ?: 0
        val cell = (0 until 4).sumOf { i ->
            val a = photo.corners[i]
            val b = photo.corners[(i + 1) % 4]
            hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        }.toFloat() / 32f
        val error = reading?.corners?.zip(photo.corners)?.maxOf { (a, b) -> hypot(a.x - b.x, a.y - b.y) / cell } ?: Float.NaN
        savePhoto(File("build/vision/${slug(scenario.name)}.png"), photo.pixels, photo.width, photo.height, reading?.corners, photo.corners)
        return Result(scenario.name, scenario.hard, correct, error, ms)
    }

    @Test
    fun readsSquaresInsideCornersGivenByHand() {
        val truth = randomPosition(30, seed = 7)
        val photo = photographBoard(physical(truth, GREEN, GREEN_LINE), Shot(tiltX = 15.0, roll = 2.0, seed = 7), clutter(1000, 750, 7))
        val exact = BoardRecognizer.readSquares(photo.pixels, photo.width, photo.height, photo.corners)
        assertEquals(truth.toList(), exact.squares.map { it.ordinal })
        // A finger is not exact: each corner a tenth of a square out still reads the same.
        val cell = hypot(photo.corners[1].x - photo.corners[0].x, photo.corners[1].y - photo.corners[0].y) / 8f
        val random = Random(3)
        val nudged = photo.corners.map { PhotoPoint(it.x + (random.nextFloat() - 0.5f) * 0.2f * cell, it.y + (random.nextFloat() - 0.5f) * 0.2f * cell) }
        val rough = BoardRecognizer.readSquares(photo.pixels, photo.width, photo.height, nudged)
        assertEquals(truth.toList(), rough.squares.map { it.ordinal })
        assertEquals(nudged, rough.corners)
    }

    @Test
    fun saysSoWhenThereIsNoBoard() {
        for (seed in 1..8) {
            val pixels = photographNothing(clutter(1000, 750, 100 + seed), Shot(seed = seed)).pixels
            val search = BoardRecognizer.locate(pixels, 1000, 750)
            if (search.outline != null) savePhoto(File("build/vision/no-board-$seed.png"), pixels, 1000, 750, search.outline, null)
            assertNull("Clutter $seed", search.reading)
            // Nor is a patch of clutter offered as a likely board.
            assertNull("Clutter $seed outline", search.outline)
        }
        val wall = photographNothing(plain(1000, 750, 0xFFB8B0A0.toInt()), Shot(noise = 3.0)).pixels
        assertNull("Plain wall", BoardRecognizer.recognize(wall, 1000, 750))
    }

    @Test
    fun givesTheLikeliestOutlineWhenItCannotReadTheBoard() {
        val onClutter = Shot(tiltX = 15.0, roll = 3.0, seed = 31)
        for ((name, photo) in listOf("plain" to unsureBoard(), "clutter" to unsureBoard(onClutter, clutter(1000, 750, 31)))) {
            assertNull("$name: too little to be sure of", BoardRecognizer.recognize(photo.pixels, photo.width, photo.height))
            val search = BoardRecognizer.locate(photo.pixels, photo.width, photo.height)
            assertNull(search.reading)
            val outline = search.outline
            savePhoto(File("build/vision/unsure-board-$name.png"), photo.pixels, photo.width, photo.height, outline, photo.corners)
            assertNotNull(name, outline)
            val cell = hypot(photo.corners[1].x - photo.corners[0].x, photo.corners[1].y - photo.corners[0].y) / 8f
            for ((found, truth) in outline!!.zip(photo.corners)) {
                assertTrue("$name: $found is off from $truth", hypot(found.x - truth.x, found.y - truth.y) < 0.3f * cell)
            }
        }

        // A board read for sure gives its own corners, and a photo with no board gives none.
        val sure = photographBoard(physical(randomPosition(20, 1), GREEN, GREEN_LINE), Shot(seed = 1), clutter(1000, 750, 1))
        val found = BoardRecognizer.locate(sure.pixels, sure.width, sure.height)
        assertEquals(found.reading!!.corners, found.outline)
        val wall = photographNothing(plain(1000, 750, 0xFFB8B0A0.toInt()), Shot(noise = 3.0)).pixels
        assertNull(BoardRecognizer.locate(wall, 1000, 750).outline)
    }

    @Test
    fun positionHasBlackToMove() {
        val truth = randomPosition(12, seed = 4)
        val photo = photographBoard(physical(truth, BLUE, BLUE_LINE), Shot(seed = 4), clutter(1000, 750, 4))
        val reading = BoardRecognizer.recognize(photo.pixels, photo.width, photo.height)!!
        val position = reading.position()
        assertEquals(Disc.BLACK, position.sideToMove)
        assertEquals(truth.count { it == 1 }, position.blackCount)
        assertEquals(truth.count { it == 2 }, position.whiteCount)
        assertEquals(0L, reading.doubtful)
    }

    private fun scenarios(): List<Scenario> = listOf(
        board("Green, straight on", false, GREEN, GREEN_LINE, moves = 20, shot = Shot(coverage = 0.75, seed = 1)),
        board("Green, tilted 18°", false, GREEN, GREEN_LINE, moves = 26, shot = Shot(tiltX = 18.0, tiltY = -6.0, roll = 3.0, seed = 2)),
        board("Blue, portrait photo", false, BLUE, BLUE_LINE, moves = 32, shot = Shot(width = 750, height = 1000, tiltX = 12.0, roll = -2.0, coverage = 0.8, seed = 3)),
        board("Wood with grain and a darker frame", false, WOOD, WOOD_LINE, moves = 24, frame = WOOD_FRAME, grain = true, shot = Shot(tiltX = 15.0, tiltY = 5.0, seed = 4)),
        board("Purple, board 40% of the frame", false, PURPLE, PURPLE_LINE, moves = 18, shot = Shot(coverage = 0.42, tiltX = 8.0, seed = 5)),
        board("Purple, board 90% of the frame", false, PURPLE, PURPLE_LINE, moves = 36, frameWidth = 0.15, shot = Shot(coverage = 0.9, roll = 1.5, seed = 6)),
        app("App Deep Tide theme, tilted", false, TEAL, TEAL_LINE, moves = 22, shot = Shot(tiltX = 10.0, seed = 7)),
        app("App Walnut theme, tilted", false, WALNUT, WALNUT_LINE, moves = 30, shot = Shot(tiltX = 8.0, tiltY = 6.0, seed = 8)),
        app("App Dusk theme", false, DUSK, DUSK_LINE, moves = 40, shot = Shot(roll = -2.0, seed = 9)),
        fruit("Pale tan with fruit slices", false, moves = 28, shot = Shot(tiltX = 10.0, roll = 2.0, seed = 10)),
        board("Green, full board", false, GREEN, GREEN_LINE, moves = 64, shot = Shot(tiltX = 10.0, seed = 11)),
        board("Blue, starting position", false, BLUE, BLUE_LINE, moves = 0, shot = Shot(tiltX = 14.0, seed = 12)),

        board("Green, 25° tilt, turned, blur, noise", true, GREEN, GREEN_LINE, moves = 34,
            shot = Shot(tiltX = 25.0, tiltY = 8.0, roll = 5.0, blur = 2.0, noise = 5.0, jpeg = 0.6f, seed = 13)),
        board("Blue, glare", true, BLUE, BLUE_LINE, moves = 30,
            shot = Shot(tiltX = 12.0, glare = Glare(0.42, 0.45, 0.13, 0.55), noise = 3.0, seed = 14)),
        board("Wood, uneven light", true, WOOD, WOOD_LINE, moves = 38, frame = WOOD_FRAME, grain = true,
            shot = Shot(tiltX = 14.0, unevenness = 0.55, noise = 4.0, seed = 15)),
        board("Purple, glare, uneven light, blur", true, PURPLE, PURPLE_LINE, moves = 28,
            shot = Shot(tiltX = 16.0, roll = -3.0, glare = Glare(0.6, 0.35, 0.12, 0.5), unevenness = 0.45, blur = 1.8, seed = 16)),
        app("App Deep Tide, 25° tilt, noise, JPEG", true, TEAL, TEAL_LINE, moves = 34,
            shot = Shot(tiltX = 25.0, tiltY = -5.0, noise = 6.0, jpeg = 0.5f, seed = 17)),
        fruit("Fruit, 22° tilt, blur, noise, warm cast", true, moves = 40,
            shot = Shot(tiltX = 22.0, roll = 3.0, blur = 2.0, noise = 5.0, jpeg = 0.6f, cast = doubleArrayOf(1.1, 1.0, 0.8), seed = 18)),
        board("Wood, frame the same color", true, WOOD, WOOD_LINE, moves = 26, frame = WOOD, frameWidth = 0.6, grain = true,
            shot = Shot(tiltX = 15.0, roll = -2.0, seed = 19)),
        board("Green, 25° sideways tilt, 6° turn, clutter", true, GREEN, GREEN_LINE, moves = 30,
            shot = Shot(tiltY = 25.0, roll = 6.0, coverage = 0.5, noise = 3.0, seed = 20)),
        board("Wood, glare over a corner", true, WOOD, WOOD_LINE, moves = 32, frame = WOOD_FRAME, grain = true,
            shot = Shot(tiltX = 12.0, glare = Glare(0.3, 0.2, 0.14, 0.6), noise = 3.0, seed = 24)),
        board("Purple, 40% of the frame, 25° tilt, JPEG 50%", true, PURPLE, PURPLE_LINE, moves = 36,
            shot = Shot(coverage = 0.45, tiltX = 25.0, roll = -4.0, noise = 4.0, jpeg = 0.5f, seed = 25)),
        app("App Dusk theme, uneven light and glare", true, DUSK, DUSK_LINE, moves = 30,
            shot = Shot(tiltX = 14.0, unevenness = 0.5, glare = Glare(0.55, 0.55, 0.12, 0.45), noise = 3.0, seed = 26)),
        phoneScreen("Screen: app on a phone, subpixels, blue cast", moves = 26,
            shot = Shot(width = 750, height = 1000, tiltX = 12.0, coverage = 0.62, cast = doubleArrayOf(0.85, 1.0, 1.25), noise = 3.0, blur = 1.0, samples = 4, seed = 21)),
        monitor("Screen: web board, white page, moiré, warm", moves = 30,
            shot = Shot(tiltX = 15.0, roll = -3.0, coverage = 0.55, cast = doubleArrayOf(1.15, 1.0, 0.8), noise = 3.0, jpeg = 0.7f, blur = 1.0, samples = 4, seed = 22)),
        coarseScreen("Screen: visible pixels, dark bezel, cast", moves = 24,
            shot = Shot(tiltX = 8.0, coverage = 0.62, cast = doubleArrayOf(0.9, 1.05, 1.15), seed = 23)),
        paleWebBoard("Web: pale board, coordinate cells, faint moiré discs", moves = 40,
            shot = Shot(width = 750, height = 1000, tiltX = 14.0, coverage = 0.85, noise = 3.0, jpeg = 0.7f, blur = 0.8, samples = 4, seed = 27)),
        paleWebBoard("Web: pale board beside another, tilted, warm", moves = 50,
            shot = Shot(tiltX = 18.0, tiltY = -8.0, roll = 3.0, coverage = 0.8, cast = doubleArrayOf(1.1, 1.0, 0.85), noise = 3.0, jpeg = 0.6f, samples = 4, seed = 28)),
        framedWebBoard("Web: green board in a dark frame with coordinates", moves = 46,
            shot = Shot(width = 750, height = 1000, tiltX = -12.0, coverage = 0.8, noise = 3.0, jpeg = 0.7f, blur = 0.8, samples = 4, seed = 29)),
    )

    private fun board(
        name: String,
        hard: Boolean,
        board: Int,
        line: Int,
        moves: Int,
        shot: Shot,
        frame: Int? = DARK_FRAME,
        frameWidth: Double = 0.45,
        grain: Boolean = false,
    ) = Scenario(name, hard) {
        val truth = randomPosition(moves, shot.seed)
        val surface = physical(truth, board, line, frame, frameWidth, grain)
        photographBoard(surface, shot, clutter(shot.width, shot.height, shot.seed)) to truth
    }

    private fun app(name: String, hard: Boolean, board: Int, line: Int, moves: Int, shot: Shot) = Scenario(name, hard) {
        val truth = randomPosition(moves, shot.seed)
        photographBoard(appBoard(truth, board, line), shot, plain(shot.width, shot.height, APP_BACKGROUND)) to truth
    }

    private fun fruit(name: String, hard: Boolean, moves: Int, shot: Shot) = Scenario(name, hard) {
        val truth = randomPosition(moves, shot.seed)
        val surface = BoardSurface(truth, TAN, TAN_LINE, lineWidth = 0.012, outerLines = false, discRadius = 0.41, look = DiscLook.FRUIT, shadow = 0.2)
        photographBoard(surface, shot, plain(shot.width, shot.height, LIGHT_BACKGROUND)) to truth
    }

    /** The app's dark screen on a phone with a black bezel, held over a cluttered table. */
    private fun phoneScreen(name: String, moves: Int, shot: Shot) = Scenario(name, true) {
        val truth = randomPosition(moves, shot.seed)
        val board = appBoard(truth, TEAL, TEAL_LINE, lineWidth = 0.021)
        val page = linear(APP_BACKGROUND)
        val card = linear(0xFF14191F.toInt())
        val screen = ScreenSurface(1080, 2000, bezel = 60.0, subpixels = true) { x, y, out ->
            when {
                x in 40.0..1040.0 && y in 500.0..1500.0 -> board.color((x - 40) / 125, (y - 500) / 125, out)
                y in 1600.0..1780.0 && x in 40.0..1040.0 -> out.set3(card)
                else -> out.set3(page)
            }
        }
        val corners = doubleArrayOf(40.0, 500.0, 1040.0, 500.0, 1040.0, 1500.0, 40.0, 1500.0)
        photograph(screen, corners, doubleArrayOf(-60.0, -60.0, 1140.0, 2060.0), shot, clutter(shot.width, shot.height, shot.seed)) to truth
    }

    /** A green board on a white web page, on a monitor whose pixels beat against the camera's. */
    private fun monitor(name: String, moves: Int, shot: Shot) = Scenario(name, true) {
        val truth = randomPosition(moves, shot.seed)
        val board = BoardSurface(truth, WEB_GREEN, GREEN_LINE, lineWidth = 0.03, discRadius = 0.42, look = DiscLook.FLAT, shadow = 0.0)
        val white = linear(0xFFF4F4F4.toInt())
        val text = linear(0xFF9A9A9A.toInt())
        val screen = ScreenSurface(1600, 1000, bezel = 30.0, subpixels = true) { x, y, out ->
            when {
                x in 450.0..1150.0 && y in 150.0..850.0 -> board.color((x - 450) / 87.5, (y - 150) / 87.5, out)
                (x in 1200.0..1520.0 || x in 80.0..400.0) && (y.toInt() / 18) % 3 == 0 && y in 160.0..700.0 -> out.set3(text)
                else -> out.set3(white)
            }
        }
        val corners = doubleArrayOf(450.0, 150.0, 1150.0, 150.0, 1150.0, 850.0, 450.0, 850.0)
        photograph(screen, corners, doubleArrayOf(-30.0, -30.0, 1630.0, 1030.0), shot, plain(shot.width, shot.height, 0xFF3A3530.toInt())) to truth
    }

    /**
     * A pale mint board as some websites draw one, its frame divided into cells for the
     * coordinates and its white discs hardly lighter than it, photographed off a monitor, with a
     * second board half in view beside it.
     */
    private fun paleWebBoard(name: String, moves: Int, shot: Shot) = Scenario(name, true) {
        val truth = randomPosition(moves, shot.seed)
        fun pale(squares: IntArray) = WebBoard(
            squares, PALE_FIELD, PALE_LINE, PALE_FRAME, PALE_GLYPH, PALE_BEVEL,
            frameWidth = 0.8, linesInFrame = true, whiteDisc = PALE_WHITE, moire = 0.12,
        )
        val board = pale(truth)
        val other = pale(randomPosition(moves / 2, shot.seed + 1))
        val page = linear(0xFF1C2430.toInt())
        val screen = ScreenSurface(1600, 1000, bezel = 30.0, subpixels = true) { x, y, out ->
            val u = (x - 620) / 70
            val v = (y - 220) / 70
            val ou = (x + 130) / 70
            val ov = (y - 250) / 70
            when {
                u in -0.8..8.8 && v in -0.8..8.8 -> board.color(u, v, out)
                ou in -0.8..8.8 && ov in -0.8..8.8 -> other.color(ou, ov, out)
                else -> out.set3(page)
            }
        }
        val corners = doubleArrayOf(620.0, 220.0, 1180.0, 220.0, 1180.0, 780.0, 620.0, 780.0)
        photograph(screen, corners, doubleArrayOf(-30.0, -30.0, 1630.0, 1030.0), shot, plain(shot.width, shot.height, 0xFF2A2622.toInt())) to truth
    }

    /** A green board in a dark bevelled frame with yellow coordinates, on a teal web page on a laptop. */
    private fun framedWebBoard(name: String, moves: Int, shot: Shot) = Scenario(name, true) {
        val truth = randomPosition(moves, shot.seed)
        val board = WebBoard(truth, SITE_GREEN, SITE_LINE, SITE_FRAME, SITE_GLYPH, SITE_BEVEL, frameWidth = 0.6, lineWidth = 0.03)
        val page = linear(0xFF2BB5A8.toInt())
        val panel = linear(0xFF1D5E66.toInt())
        val screen = ScreenSurface(1600, 1000, bezel = 30.0, subpixels = true) { x, y, out ->
            val u = (x - 300) / 85
            val v = (y - 140) / 85
            when {
                u in -0.6..8.6 && v in -0.6..8.6 -> board.color(u, v, out)
                x in 1080.0..1520.0 && y in 140.0..820.0 -> out.set3(panel)
                else -> out.set3(page)
            }
        }
        val corners = doubleArrayOf(300.0, 140.0, 980.0, 140.0, 980.0, 820.0, 300.0, 820.0)
        photograph(screen, corners, doubleArrayOf(-30.0, -30.0, 1630.0, 1030.0), shot, plain(shot.width, shot.height, 0xFF202226.toInt())) to truth
    }

    /** A low resolution screen close up, so each pixel and its three stripes show. */
    private fun coarseScreen(name: String, moves: Int, shot: Shot) = Scenario(name, true) {
        val truth = randomPosition(moves, shot.seed)
        val board = appBoard(truth, WALNUT, WALNUT_LINE, lineWidth = 0.05)
        val page = linear(APP_BACKGROUND)
        val screen = ScreenSurface(260, 220, bezel = 14.0, subpixels = true) { x, y, out ->
            if (x in 50.0..210.0 && y in 30.0..190.0) board.color((x - 50) / 20, (y - 30) / 20, out) else out.set3(page)
        }
        val corners = doubleArrayOf(50.0, 30.0, 210.0, 30.0, 210.0, 190.0, 50.0, 190.0)
        photograph(screen, corners, doubleArrayOf(-14.0, -14.0, 274.0, 234.0), shot, clutter(shot.width, shot.height, shot.seed)) to truth
    }

    private companion object {
        val GREEN = 0xFF1F7A43.toInt()
        val GREEN_LINE = 0xFF0E1A12.toInt()
        val WEB_GREEN = 0xFF2E8B57.toInt()
        val BLUE = 0xFF2B5FAE.toInt()
        val BLUE_LINE = 0xFF12264A.toInt()
        val WOOD = 0xFFA0703C.toInt()
        val WOOD_LINE = 0xFF3B2410.toInt()
        val WOOD_FRAME = 0xFF5E3A1C.toInt()
        val PURPLE = 0xFF6B3FA0.toInt()
        val PURPLE_LINE = 0xFF2C1747.toInt()
        val DARK_FRAME = 0xFF242424.toInt()
        val TEAL = 0xFF1E4D5E.toInt()
        val TEAL_LINE = 0xFF143845.toInt()
        val PALE_FIELD = 0xFFDCEFCB.toInt()
        val PALE_LINE = 0xFF9CC88A.toInt()
        val PALE_FRAME = 0xFFC8E4B4.toInt()
        val PALE_GLYPH = 0xFF2E5A2E.toInt()
        val PALE_BEVEL = 0xFFF2FAEC.toInt()
        val PALE_WHITE = 0xFFF6F6F2.toInt()
        val SITE_GREEN = 0xFF1C9A3A.toInt()
        val SITE_LINE = 0xFF62CC72.toInt()
        val SITE_FRAME = 0xFF111A28.toInt()
        val SITE_GLYPH = 0xFFE6BE3C.toInt()
        val SITE_BEVEL = 0xFF8C9AAA.toInt()
        val WALNUT = 0xFF5B4031.toInt()
        val WALNUT_LINE = 0xFF412C20.toInt()
        val DUSK = 0xFF3B3963.toInt()
        val DUSK_LINE = 0xFF2A284B.toInt()
        val TAN = 0xFFEBDDBC.toInt()
        val TAN_LINE = 0xFFCDB98F.toInt()
        val APP_BACKGROUND = 0xFF080B0E.toInt()
        val LIGHT_BACKGROUND = 0xFFF3F5F6.toInt()
    }
}

internal fun physical(
    squares: IntArray,
    board: Int,
    line: Int,
    frame: Int? = 0xFF242424.toInt(),
    frameWidth: Double = 0.45,
    grain: Boolean = false,
) = BoardSurface(squares, board, line, frame = frame, frameWidth = if (frame == null) 0.0 else frameWidth, grain = grain, starPoints = true)

/** A board drawn the way the app draws one: flat discs, thin lines and no outer border. */
internal fun appBoard(squares: IntArray, board: Int, line: Int, lineWidth: Double = 0.012) = BoardSurface(
    squares, board, line,
    lineWidth = lineWidth,
    outerLines = false,
    discRadius = 0.41,
    look = DiscLook.FLAT,
    blackDisc = 0xFF15181C.toInt(),
    whiteDisc = 0xFFF2F4F6.toInt(),
    shadow = 0.33,
)

/** A photo of only [background], with no board in it. */
internal fun photographNothing(background: Array<DoubleArray>, shot: Shot): SyntheticPhoto =
    photograph({ _, _, _ -> }, doubleArrayOf(0.0, 0.0, 8.0, 0.0, 8.0, 8.0, 0.0, 8.0), doubleArrayOf(0.0, 0.0, 0.0, 0.0), shot, background)

internal fun photographBoard(surface: BoardSurface, shot: Shot, background: Array<DoubleArray>): SyntheticPhoto {
    val f = surface.extent
    return photograph(surface, doubleArrayOf(0.0, 0.0, 8.0, 0.0, 8.0, 8.0, 0.0, 8.0), doubleArrayOf(-f, -f, 8 + f, 8 + f), shot, background)
}

/** The position after [moves] random legal moves, as 0 for empty, 1 for black and 2 for white. */
internal fun randomPosition(moves: Int, seed: Int): IntArray {
    val random = Random(seed)
    var position = Position.START
    repeat(moves) {
        if (position.isGameOver) return@repeat
        if (position.mustPass) position = position.pass()
        val legal = position.legalSquares()
        position = position.play(legal[random.nextInt(legal.size)])
    }
    return IntArray(64) {
        when (position.discAt(it)) {
            Disc.BLACK -> 1
            Disc.WHITE -> 2
            null -> 0
        }
    }
}

/**
 * A plain green board with no grid lines and only the four starting discs, tilted, on a grey table:
 * too little to be sure it is a board, though its outline is plain to see.
 */
internal fun unsureBoard(
    shot: Shot = Shot(tiltX = 12.0, roll = 2.0, seed = 30),
    background: Array<DoubleArray> = plain(shot.width, shot.height, 0xFF8A8580.toInt()),
): SyntheticPhoto {
    val green = 0xFF1F7A43.toInt()
    val surface = BoardSurface(randomPosition(0, 1), green, green, lineWidth = 0.0)
    return photographBoard(surface, shot, background)
}

internal fun DoubleArray.set3(c: DoubleArray) { this[0] = c[0]; this[1] = c[1]; this[2] = c[2] }

private fun slug(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
