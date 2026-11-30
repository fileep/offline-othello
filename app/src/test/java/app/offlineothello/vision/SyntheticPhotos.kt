package app.offlineothello.vision

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Photos of boards with known positions, drawn without Android: a flat surface is placed in
 * front of a pinhole camera, tilted and turned, and drawn pixel by pixel in linear light, then
 * lit unevenly, blurred, given noise and saved as a JPEG like a phone would.
 */

/** Something flat to photograph, colored in linear light at its own coordinates. */
internal fun interface Surface {
    fun color(u: Double, v: Double, out: DoubleArray)
}

internal fun linear(argb: Int): DoubleArray = doubleArrayOf(
    LINEAR[(argb shr 16) and 255].toDouble(),
    LINEAR[(argb shr 8) and 255].toDouble(),
    LINEAR[argb and 255].toDouble(),
)

private fun encode(c: Double): Int {
    val v = c.coerceIn(0.0, 1.0)
    val s = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055
    return (s * 255).roundToInt().coerceIn(0, 255)
}

private fun DoubleArray.set(c: DoubleArray) { this[0] = c[0]; this[1] = c[1]; this[2] = c[2] }

private fun DoubleArray.mix(c: DoubleArray, t: Double) {
    this[0] += (c[0] - this[0]) * t
    this[1] += (c[1] - this[1]) * t
    this[2] += (c[2] - this[2]) * t
}

private fun DoubleArray.scale(k: Double) { this[0] *= k; this[1] *= k; this[2] *= k }

private fun smooth(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

internal enum class DiscLook { SHADED, FLAT, FRUIT }

/**
 * An 8 by 8 board, a1 at the top left, in units of one square, with an optional frame around
 * it. [squares] holds 0 for empty, 1 for black and 2 for white, indexed rank * 8 + file.
 */
internal class BoardSurface(
    val squares: IntArray,
    board: Int,
    line: Int,
    val lineWidth: Double = 0.035,
    val outerLines: Boolean = true,
    val discRadius: Double = 0.43,
    val look: DiscLook = DiscLook.SHADED,
    frame: Int? = null,
    val frameWidth: Double = 0.0,
    val grain: Boolean = false,
    val starPoints: Boolean = false,
    blackDisc: Int = 0xFF1A1A1C.toInt(),
    whiteDisc: Int = 0xFFEDEDE8.toInt(),
    val shadow: Double = 0.45,
) : Surface {
    private val boardColor = linear(board)
    private val lineColor = linear(line)
    private val frameColor = frame?.let(::linear)
    private val black = linear(blackDisc)
    private val white = linear(whiteDisc)
    private val rim = linear(0xFF6E7B87.toInt())

    val extent: Double get() = frameWidth

    override fun color(u: Double, v: Double, out: DoubleArray) {
        if (u < 0 || v < 0 || u >= 8 || v >= 8) {
            out.set(frameColor ?: boardColor)
            if (frameColor != null) {
                // A bevel that catches the light along the frame's inner edge.
                val inner = max(max(-u, u - 8), max(-v, v - 8))
                if (inner < 0.08) out.scale(0.75)
                if (grain) woodGrain(u, v, out)
            }
            return
        }
        val file = floor(u).toInt()
        val rank = floor(v).toInt()
        val du = u - file - 0.5
        val dv = v - rank - 0.5
        val r = hypot(du, dv)
        val disc = squares[rank * 8 + file]
        if (disc != 0 && r < discRadius) {
            drawDisc(disc, du / discRadius, dv / discRadius, out)
            return
        }
        out.set(boardColor)
        if (grain) woodGrain(u, v, out)
        val nearU = abs(u - Math.round(u))
        val nearV = abs(v - Math.round(v))
        val onOuter = u < lineWidth / 2 || v < lineWidth / 2 || u > 8 - lineWidth / 2 || v > 8 - lineWidth / 2
        if ((nearU < lineWidth / 2 || nearV < lineWidth / 2) && (outerLines || !onOuter)) {
            out.set(lineColor)
            return
        }
        if (starPoints) {
            for ((sx, sy) in STARS) if (hypot(u - sx, v - sy) < 0.07) { out.set(lineColor); return }
        }
        // The disc's shadow falls down and to the right.
        if (disc != 0 && hypot(du - 0.03, dv - 0.05) < discRadius * 1.03) out.scale(1 - shadow)
    }

    private fun woodGrain(u: Double, v: Double, out: DoubleArray) {
        val wave = sin(u * 9.0 + 2.2 * sin(v * 1.3 + u * 0.4) + sin(v * 7.0) * 0.3)
        out.scale(1 + 0.12 * wave + 0.04 * sin(v * 23.0 + u * 3))
    }

    private fun drawDisc(disc: Int, x: Double, y: Double, out: DoubleArray) {
        val rho = hypot(x, y)
        when (look) {
            DiscLook.SHADED -> if (disc == 1) {
                out.set(black)
                // A soft highlight up and to the left, and a lighter bevel at the edge.
                val glint = smooth(1 - hypot(x + 0.4, y + 0.4) / 0.75)
                out[0] += 0.06 * glint; out[1] += 0.06 * glint; out[2] += 0.065 * glint
                if (rho > 0.88) out.scale(1.6)
            } else {
                out.set(white)
                out.scale(1 - 0.22 * smooth((x + y) / 1.6 + 0.3))
                if (rho > 0.9) out.scale(0.8)
            }
            DiscLook.FLAT -> {
                out.set(if (disc == 1) black else white)
                if (disc == 1 && rho > 0.955) out.set(rim)
            }
            DiscLook.FRUIT -> if (disc == 1) kiwi(x, y, rho, out) else orange(x, y, rho, out)
        }
    }

    private fun kiwi(x: Double, y: Double, rho: Double, out: DoubleArray) {
        if (rho > 0.9) { out.set(KIWI_SKIN); return }
        if (rho < 0.2) { out.set(KIWI_CORE); return }
        gradient(rho / 0.9, KIWI_STOPS, out)
        val angle = atan2(y, x)
        for (seed in 0 until 18) {
            val a = 2 * PI * seed / 18
            val distance = if (seed % 2 == 0) 0.38 else 0.47
            val along = x * cos(a) + y * sin(a) - distance
            val across = -x * sin(a) + y * cos(a)
            if ((along / 0.075).pow(2) + (across / 0.034).pow(2) < 1) { out.set(KIWI_SEED); return }
        }
        val ray = ((angle / (2 * PI) * 18) % 1 + 1) % 1
        if (abs(ray - 0.5) < 0.04 && rho > 0.25 && rho < 0.87) out.mix(KIWI_RAY, 0.22)
    }

    private fun orange(x: Double, y: Double, rho: Double, out: DoubleArray) {
        when {
            rho > 0.87 -> out.set(ORANGE_RIND)
            rho > 0.79 || rho < 0.08 -> out.set(ORANGE_PITH)
            else -> {
                val angle = atan2(y, x)
                val spoke = ((angle / (2 * PI) * 10) % 1 + 1) % 1
                val off = min(spoke, 1 - spoke) * 2 * PI / 10
                if (rho * sin(off) < 0.03) out.set(ORANGE_PITH) else gradient(rho / 0.79, ORANGE_STOPS, out)
            }
        }
    }

    private fun gradient(t: Double, stops: List<Pair<Double, DoubleArray>>, out: DoubleArray) {
        if (t <= stops.first().first) { out.set(stops.first().second); return }
        for (i in 1 until stops.size) {
            val (t1, c1) = stops[i]
            val (t0, c0) = stops[i - 1]
            if (t <= t1) {
                val k = (t - t0) / (t1 - t0)
                for (j in 0..2) out[j] = c0[j] + (c1[j] - c0[j]) * k
                return
            }
        }
        out.set(stops.last().second)
    }

    companion object {
        val STARS = listOf(2.0 to 2.0, 6.0 to 2.0, 2.0 to 6.0, 6.0 to 6.0)
        val KIWI_SKIN = linear(0xFF7A5934.toInt())
        val KIWI_SEED = linear(0xFF2A1E12.toInt())
        val KIWI_RAY = linear(0xFFFFFFF0.toInt())
        val KIWI_CORE = linear(0xFFF4F1D0.toInt())
        val KIWI_STOPS = listOf(0.2 to linear(0xFFE4EFB4.toInt()), 0.45 to linear(0xFFAED662.toInt()), 0.75 to linear(0xFF86BF3C.toInt()), 1.0 to linear(0xFF6DA62E.toInt()))
        val ORANGE_RIND = linear(0xFFEF7D12.toInt())
        val ORANGE_PITH = linear(0xFFFFF3DA.toInt())
        val ORANGE_STOPS = listOf(0.0 to linear(0xFFFFC560.toInt()), 1.0 to linear(0xFFFF9A22.toInt()))
    }
}

/**
 * A board as Reversi websites draw one: a field with grid lines inside a frame [frameWidth]
 * squares wide that holds the coordinates, letters along the top and bottom and numbers down the
 * sides, drawn here as small rings and bars, with a light bevel along the frame's edges and, with
 * [linesInFrame], the grid lines carried on through it as cells for the coordinates. [moire]
 * streaks the white discs with color, as a screen photographed close up does.
 */
internal class WebBoard(
    val squares: IntArray,
    field: Int,
    line: Int,
    frame: Int,
    glyph: Int,
    bevel: Int,
    val frameWidth: Double = 0.7,
    val lineWidth: Double = 0.04,
    val linesInFrame: Boolean = false,
    val discRadius: Double = 0.42,
    blackDisc: Int = 0xFF141414.toInt(),
    whiteDisc: Int = 0xFFF0F0EC.toInt(),
    val moire: Double = 0.0,
) : Surface {
    private val fieldColor = linear(field)
    private val lineColor = linear(line)
    private val frameColor = linear(frame)
    private val glyphColor = linear(glyph)
    private val bevelColor = linear(bevel)
    private val black = linear(blackDisc)
    private val white = linear(whiteDisc)

    override fun color(u: Double, v: Double, out: DoubleArray) {
        val f = frameWidth
        if (u < -f || v < -f || u >= 8 + f || v >= 8 + f) { out.set(frameColor); return }
        if (u < 0 || v < 0 || u >= 8 || v >= 8) {
            out.set(frameColor)
            val inner = max(max(-u, u - 8), max(-v, v - 8))
            // Light bevels along the frame's inner and outer edges.
            if (inner < 0.06 || inner > f - 0.06) { out.set(bevelColor); return }
            val nearU = abs(u - Math.round(u))
            val nearV = abs(v - Math.round(v))
            if (linesInFrame && (nearU < lineWidth / 2 && u in 0.0..8.0 || nearV < lineWidth / 2 && v in 0.0..8.0)) { out.set(lineColor); return }
            // A coordinate in the middle of its cell of the frame: a ring for a letter, a bar for a number.
            val alongTop = u in 0.0..8.0
            val cu = if (alongTop) floor(u) + 0.5 else if (u < 0) -f / 2 else 8 + f / 2
            val cv = if (alongTop) (if (v < 0) -f / 2 else 8 + f / 2) else floor(v) + 0.5
            val du = u - cu
            val dv = v - cv
            val mark = if (alongTop) abs(hypot(du, dv) - 0.13) < 0.035 else abs(du) < 0.035 && abs(dv) < 0.16
            if (mark) out.set(glyphColor)
            return
        }
        val file = floor(u).toInt()
        val rank = floor(v).toInt()
        val du = u - file - 0.5
        val dv = v - rank - 0.5
        val disc = squares[rank * 8 + file]
        if (disc != 0 && hypot(du, dv) < discRadius) {
            if (disc == 1) { out.set(black); return }
            out.set(white)
            if (moire > 0) for (k in 0..2) out[k] *= 1 - moire + moire * sin(23 * u + 31 * v + 2.1 * k)
            if (hypot(du, dv) > discRadius - 0.03) out.scale(0.85)
            return
        }
        out.set(fieldColor)
        val nearU = abs(u - Math.round(u))
        val nearV = abs(v - Math.round(v))
        if (nearU < lineWidth / 2 || nearV < lineWidth / 2) out.set(lineColor)
    }
}

/**
 * A screen showing [content], which is colored in screen pixels, inside a dark bezel. Each
 * screen pixel shows one color, and with [subpixels] it is split into red, green and blue
 * stripes with dark gaps between rows, which a camera turns into moiré.
 */
internal class ScreenSurface(
    val screenWidth: Int,
    val screenHeight: Int,
    val bezel: Double,
    bezelColor: Int = 0xFF0C0C0E.toInt(),
    val subpixels: Boolean = false,
    val brightness: Double = 1.0,
    val content: (Double, Double, DoubleArray) -> Unit,
) : Surface {
    private val frame = linear(bezelColor)

    override fun color(u: Double, v: Double, out: DoubleArray) {
        if (u < 0 || v < 0 || u >= screenWidth || v >= screenHeight) {
            out.set(frame)
            // A faint sheen across the bezel.
            out.scale(1 + 0.6 * smooth(1 - abs(u + v - screenWidth) / screenWidth))
            return
        }
        val px = floor(u)
        val py = floor(v)
        content(px + 0.5, py + 0.5, out)
        out.scale(brightness)
        if (!subpixels) return
        val fx = u - px
        val fy = v - py
        if (fy < 0.12 || fy > 0.88) { out.scale(0.0); return }
        val lit = (fx * 3).toInt().coerceIn(0, 2)
        for (k in 0..2) out[k] = if (k == lit) out[k] * 3 / 0.76 else 0.0
    }
}

/** A busy table top: a gradient with random boxes, discs and stripes in many colors. */
internal fun clutter(width: Int, height: Int, seed: Int): Array<DoubleArray> {
    val random = Random(seed)
    val pixels = Array(width * height) { DoubleArray(3) }
    val top = DoubleArray(3) { 0.05 + 0.5 * random.nextDouble() }
    val bottom = DoubleArray(3) { 0.05 + 0.5 * random.nextDouble() }
    for (y in 0 until height) for (x in 0 until width) {
        val t = (x + y).toDouble() / (width + height)
        for (k in 0..2) pixels[y * width + x][k] = top[k] + (bottom[k] - top[k]) * t
    }
    repeat(45) {
        val color = DoubleArray(3) { random.nextDouble().pow(1.8) }
        val cx = random.nextDouble() * width
        val cy = random.nextDouble() * height
        val size = (0.03 + 0.18 * random.nextDouble()) * min(width, height)
        val kind = random.nextInt(3)
        val angle = random.nextDouble() * PI
        for (y in max(0, (cy - size).toInt()) until min(height, (cy + size).toInt())) {
            for (x in max(0, (cx - size).toInt()) until min(width, (cx + size).toInt())) {
                val dx = x - cx
                val dy = y - cy
                val inside = when (kind) {
                    0 -> abs(dx * cos(angle) + dy * sin(angle)) < size * 0.8 && abs(-dx * sin(angle) + dy * cos(angle)) < size * 0.5
                    1 -> hypot(dx, dy) < size * 0.7
                    else -> abs(dx * cos(angle) + dy * sin(angle)) < size && ((-dx * sin(angle) + dy * cos(angle)) / 6).toInt() % 2 == 0
                }
                if (inside) pixels[y * width + x].set(color)
            }
        }
    }
    return pixels
}

internal fun plain(width: Int, height: Int, argb: Int): Array<DoubleArray> {
    val color = linear(argb)
    return Array(width * height) { i ->
        val t = 0.85 + 0.3 * (i % width).toDouble() / width
        DoubleArray(3) { color[it] * t }
    }
}

internal class Glare(val x: Double, val y: Double, val radius: Double, val strength: Double)

/** How a photo is taken: the camera's angle and distance, the light and the camera's flaws. */
internal class Shot(
    val width: Int = 1000,
    val height: Int = 750,
    /** Turns the surface away about the photo's horizontal and vertical axes, in degrees. */
    val tiltX: Double = 0.0,
    val tiltY: Double = 0.0,
    val roll: Double = 0.0,
    /** The board's width or height on the photo, whichever is larger, over the photo's short side. */
    val coverage: Double = 0.7,
    val shiftX: Double = 0.0,
    val shiftY: Double = 0.0,
    val blur: Double = 0.0,
    val noise: Double = 0.0,
    val jpeg: Float? = 0.85f,
    val glare: Glare? = null,
    /** Light falls off by up to this share from one corner of the photo to the other. */
    val unevenness: Double = 0.0,
    val cast: DoubleArray? = null,
    val seed: Int = 1,
    /** Samples per pixel across and down. A phone shrinking a 12 megapixel photo averages many. */
    val samples: Int = 2,
)

internal class SyntheticPhoto(val pixels: IntArray, val width: Int, val height: Int, val corners: List<PhotoPoint>)

/**
 * Photographs [surface], whose board has corners [boardCorners] (a1, h1, h8, a8 in surface
 * coordinates) and which covers [bounds] (left, top, right, bottom), in front of [background].
 */
internal fun photograph(
    surface: Surface,
    boardCorners: DoubleArray,
    bounds: DoubleArray,
    shot: Shot,
    background: Array<DoubleArray>,
): SyntheticPhoto {
    val w = shot.width
    val h = shot.height
    val cx = (boardCorners[0] + boardCorners[2] + boardCorners[4] + boardCorners[6]) / 4
    val cy = (boardCorners[1] + boardCorners[3] + boardCorners[5] + boardCorners[7]) / 4
    val size = hypot(boardCorners[2] - boardCorners[0], boardCorners[3] - boardCorners[1])
    val projected = DoubleArray(8)
    val ax = shot.tiltX * PI / 180
    val ay = shot.tiltY * PI / 180
    val az = shot.roll * PI / 180
    for (i in 0 until 4) {
        var x = (boardCorners[2 * i] - cx) / size
        var y = (boardCorners[2 * i + 1] - cy) / size
        var z = 0.0
        // Tilt about the horizontal axis, then the vertical one, then roll.
        val y1 = y * cos(ax) - z * sin(ax)
        val z1 = y * sin(ax) + z * cos(ax)
        y = y1; z = z1
        val x2 = x * cos(ay) + z * sin(ay)
        val z2 = -x * sin(ay) + z * cos(ay)
        x = x2; z = z2
        val x3 = x * cos(az) - y * sin(az)
        val y3 = x * sin(az) + y * cos(az)
        projected[2 * i] = x3 / (z + CAMERA_DISTANCE)
        projected[2 * i + 1] = y3 / (z + CAMERA_DISTANCE)
    }
    val minX = (0 until 4).minOf { projected[2 * it] }
    val maxX = (0 until 4).maxOf { projected[2 * it] }
    val minY = (0 until 4).minOf { projected[2 * it + 1] }
    val maxY = (0 until 4).maxOf { projected[2 * it + 1] }
    val k = shot.coverage * min(w, h) / max(maxX - minX, maxY - minY)
    val photoCorners = DoubleArray(8)
    for (i in 0 until 4) {
        photoCorners[2 * i] = w / 2.0 + shot.shiftX * w + k * (projected[2 * i] - (minX + maxX) / 2) - 0.5
        photoCorners[2 * i + 1] = h / 2.0 + shot.shiftY * h + k * (projected[2 * i + 1] - (minY + maxY) / 2) - 0.5
    }
    val toPhoto = Mat3.quadToQuad(boardCorners, photoCorners)
    val toSurface = toPhoto.inverse()

    val light = Array(w * h) { DoubleArray(3) }
    val sample = DoubleArray(3)
    val point = DoubleArray(2)
    val offsets = DoubleArray(shot.samples) { (it + 0.5) / shot.samples - 0.5 }
    val share = 1.0 / (shot.samples * shot.samples)
    for (y in 0 until h) for (x in 0 until w) {
        val acc = light[y * w + x]
        for (oy in offsets) for (ox in offsets) {
            toSurface.map(x + ox, y + oy, point)
            val u = point[0]
            val v = point[1]
            if (u >= bounds[0] && v >= bounds[1] && u < bounds[2] && v < bounds[3]) {
                surface.color(u, v, sample)
            } else {
                sample.set(background[y * w + x])
            }
            acc[0] += sample[0] * share; acc[1] += sample[1] * share; acc[2] += sample[2] * share
        }
    }
    if (shot.blur > 0) blur(light, w, h, shot.blur)
    val random = Random(shot.seed)
    val pixels = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val c = light[y * w + x]
        val falloff = 1 - shot.unevenness * (x.toDouble() / w + y.toDouble() / h) / 2
        var extra = 0.0
        shot.glare?.let { g ->
            val d = hypot(x - g.x * w, y - g.y * h) / (g.radius * min(w, h))
            extra = g.strength * exp(-d * d * 2)
        }
        val channels = IntArray(3) { ch ->
            val gain = shot.cast?.get(ch) ?: 1.0
            val level = encode((c[ch] * falloff + extra) * gain) + if (shot.noise > 0) random.nextGaussian(shot.noise) else 0.0
            level.roundToInt().coerceIn(0, 255)
        }
        pixels[y * w + x] = (0xFF shl 24) or (channels[0] shl 16) or (channels[1] shl 8) or channels[2]
    }
    val stored = shot.jpeg?.let { jpegRoundTrip(pixels, w, h, it) } ?: pixels
    return SyntheticPhoto(stored, w, h, List(4) { PhotoPoint(photoCorners[2 * it].toFloat(), photoCorners[2 * it + 1].toFloat()) })
}

private fun Random.nextGaussian(sigma: Double): Double {
    val a = nextDouble().coerceAtLeast(1e-12)
    val b = nextDouble()
    return sigma * sqrt(-2 * kotlin.math.ln(a)) * cos(2 * PI * b)
}

/** Three passes of a box blur, a soft blur roughly [radius] pixels across. */
private fun blur(light: Array<DoubleArray>, w: Int, h: Int, radius: Double) {
    val r = max(1, (radius / sqrt(3.0)).roundToInt())
    val temp = Array(w * h) { DoubleArray(3) }
    repeat(3) {
        for (y in 0 until h) for (x in 0 until w) {
            val out = temp[y * w + x]
            out.fill(0.0)
            for (dx in -r..r) {
                val c = light[y * w + (x + dx).coerceIn(0, w - 1)]
                out[0] += c[0]; out[1] += c[1]; out[2] += c[2]
            }
            out.scale(1.0 / (2 * r + 1))
        }
        for (y in 0 until h) for (x in 0 until w) {
            val out = light[y * w + x]
            out.fill(0.0)
            for (dy in -r..r) {
                val c = temp[(y + dy).coerceIn(0, h - 1) * w + x]
                out[0] += c[0]; out[1] += c[1]; out[2] += c[2]
            }
            out.scale(1.0 / (2 * r + 1))
        }
    }
}

internal fun jpegRoundTrip(pixels: IntArray, w: Int, h: Int, quality: Float): IntArray {
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, w, h, pixels, 0, w)
    val writer = ImageIO.getImageWritersByFormatName("jpg").next()
    val bytes = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(bytes).use { stream ->
        writer.output = stream
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        writer.write(null, IIOImage(image, null, null), param)
    }
    writer.dispose()
    val back = ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
    return back.getRGB(0, 0, w, h, null, 0, w).map { it or (0xFF shl 24) }.toIntArray()
}

/** Saves [pixels] as a PNG with the board outline [found], and the true one in [truth], drawn on. */
internal fun savePhoto(file: File, pixels: IntArray, w: Int, h: Int, found: List<PhotoPoint>?, truth: List<PhotoPoint>?) {
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, w, h, pixels, 0, w)
    val g = image.createGraphics()
    g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
    fun outline(points: List<PhotoPoint>, color: java.awt.Color) {
        g.color = color
        g.stroke = java.awt.BasicStroke(2f)
        for (i in 0 until 4) {
            val a = points[i]
            val b = points[(i + 1) % 4]
            g.drawLine(a.x.roundToInt(), a.y.roundToInt(), b.x.roundToInt(), b.y.roundToInt())
        }
        g.fillOval(points[0].x.roundToInt() - 5, points[0].y.roundToInt() - 5, 10, 10)
    }
    truth?.let { outline(it, java.awt.Color(0, 160, 255)) }
    found?.let { outline(it, java.awt.Color(255, 40, 160)) }
    g.dispose()
    file.parentFile?.mkdirs()
    ImageIO.write(image, "png", file)
}

private const val CAMERA_DISTANCE = 1.6

/** A 3 by 3 projective transform of the plane. */
internal class Mat3(private val m: DoubleArray) {
    fun map(x: Double, y: Double, out: DoubleArray) {
        val w = m[6] * x + m[7] * y + m[8]
        out[0] = (m[0] * x + m[1] * y + m[2]) / w
        out[1] = (m[3] * x + m[4] * y + m[5]) / w
    }

    operator fun times(o: Mat3): Mat3 = Mat3(DoubleArray(9) { i ->
        val r = i / 3
        val c = i % 3
        m[3 * r] * o.m[c] + m[3 * r + 1] * o.m[3 + c] + m[3 * r + 2] * o.m[6 + c]
    })

    fun inverse(): Mat3 {
        val a = m
        val det = a[0] * (a[4] * a[8] - a[5] * a[7]) - a[1] * (a[3] * a[8] - a[5] * a[6]) + a[2] * (a[3] * a[7] - a[4] * a[6])
        return Mat3(doubleArrayOf(
            (a[4] * a[8] - a[5] * a[7]) / det, (a[2] * a[7] - a[1] * a[8]) / det, (a[1] * a[5] - a[2] * a[4]) / det,
            (a[5] * a[6] - a[3] * a[8]) / det, (a[0] * a[8] - a[2] * a[6]) / det, (a[2] * a[3] - a[0] * a[5]) / det,
            (a[3] * a[7] - a[4] * a[6]) / det, (a[1] * a[6] - a[0] * a[7]) / det, (a[0] * a[4] - a[1] * a[3]) / det,
        ))
    }

    companion object {
        /** The unit square onto [q], corners in order (0,0), (1,0), (1,1), (0,1). */
        fun squareToQuad(q: DoubleArray): Mat3 {
            val (x0, y0) = q[0] to q[1]
            val (x1, y1) = q[2] to q[3]
            val (x2, y2) = q[4] to q[5]
            val (x3, y3) = q[6] to q[7]
            val sx = x0 - x1 + x2 - x3
            val sy = y0 - y1 + y2 - y3
            val dx1 = x1 - x2
            val dx2 = x3 - x2
            val dy1 = y1 - y2
            val dy2 = y3 - y2
            val den = dx1 * dy2 - dx2 * dy1
            val g = (sx * dy2 - dx2 * sy) / den
            val hh = (dx1 * sy - sx * dy1) / den
            return Mat3(doubleArrayOf(
                x1 - x0 + g * x1, x3 - x0 + hh * x3, x0,
                y1 - y0 + g * y1, y3 - y0 + hh * y3, y0,
                g, hh, 1.0,
            ))
        }

        fun quadToQuad(from: DoubleArray, to: DoubleArray): Mat3 = squareToQuad(to) * squareToQuad(from).inverse()
    }
}
