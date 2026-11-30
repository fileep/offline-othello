package app.offlineothello.vision

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow

/** sRGB levels 0 to 255 as linear light, 0 to 1. */
internal val LINEAR = FloatArray(256) { level ->
    val c = level / 255f
    if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

/** Writes the CIELAB color of linear [r], [g] and [b] to [out] at [offset], as L, a and b. */
internal fun labOf(r: Float, g: Float, b: Float, out: FloatArray, offset: Int = 0) {
    val fx = labCurve((0.4124f * r + 0.3576f * g + 0.1805f * b) / 0.95047f)
    val fy = labCurve(0.2126f * r + 0.7152f * g + 0.0722f * b)
    val fz = labCurve((0.0193f * r + 0.1192f * g + 0.9505f * b) / 1.08883f)
    out[offset] = 116f * fy - 16f
    out[offset + 1] = 500f * (fx - fy)
    out[offset + 2] = 200f * (fy - fz)
}

private fun labCurve(t: Float): Float = if (t > 0.008856f) cbrt(t) else 7.787f * t + 16f / 116f

/** Writes the linear red, green and blue of the CIELAB color [lab] to [out]: the reverse of [labOf]. */
internal fun linearOf(lab: FloatArray, out: FloatArray) {
    val fy = (lab[0] + 16f) / 116f
    val x = 0.95047f * labCurveBack(fy + lab[1] / 500f)
    val y = labCurveBack(fy)
    val z = 1.08883f * labCurveBack(fy - lab[2] / 200f)
    out[0] = 3.2406f * x - 1.5372f * y - 0.4986f * z
    out[1] = -0.9689f * x + 1.8758f * y + 0.0415f * z
    out[2] = 0.0557f * x - 0.2040f * y + 1.0570f * z
}

private fun labCurveBack(f: Float): Float = if (f > 0.206893f) f * f * f else (f - 16f / 116f) / 7.787f

/**
 * Maps board coordinates, 0 to 8 across from a1 and 0 to 8 down, to photo pixels through the
 * perspective that puts the board's corners at [corners]: a1, h1, h8 and a8, as x and y pairs.
 */
internal class Homography(corners: FloatArray) {
    private val a: Double
    private val b: Double
    private val c: Double
    private val d: Double
    private val e: Double
    private val f: Double
    private val g: Double
    private val h: Double

    init {
        val x0 = corners[0].toDouble()
        val y0 = corners[1].toDouble()
        val x1 = corners[2].toDouble()
        val y1 = corners[3].toDouble()
        val x2 = corners[4].toDouble()
        val y2 = corners[5].toDouble()
        val x3 = corners[6].toDouble()
        val y3 = corners[7].toDouble()
        val sx = x0 - x1 + x2 - x3
        val sy = y0 - y1 + y2 - y3
        val dx1 = x1 - x2
        val dx2 = x3 - x2
        val dy1 = y1 - y2
        val dy2 = y3 - y2
        val den = dx1 * dy2 - dx2 * dy1
        if ((abs(sx) < 1e-9 && abs(sy) < 1e-9) || abs(den) < 1e-12) {
            g = 0.0
            h = 0.0
        } else {
            g = (sx * dy2 - dx2 * sy) / den
            h = (dx1 * sy - sx * dy1) / den
        }
        // Scaled from the unit square to the 8 by 8 board.
        a = (x1 - x0 + g * x1) / BOARD
        b = (x3 - x0 + h * x3) / BOARD
        c = x0
        d = (y1 - y0 + g * y1) / BOARD
        e = (y3 - y0 + h * y3) / BOARD
        f = y0
    }

    private val gs = g / BOARD
    private val hs = h / BOARD

    fun x(u: Float, v: Float): Float = ((a * u + b * v + c) / (gs * u + hs * v + 1.0)).toFloat()

    fun y(u: Float, v: Float): Float = ((d * u + e * v + f) / (gs * u + hs * v + 1.0)).toFloat()

    private companion object {
        const val BOARD = 8.0
    }
}

/** The four corners as x and y pairs. */
internal fun List<PhotoPoint>.flat(): FloatArray = FloatArray(8) { if (it % 2 == 0) this[it / 2].x else this[it / 2].y }

internal fun FloatArray.points(): List<PhotoPoint> = List(4) { PhotoPoint(this[2 * it], this[2 * it + 1]) }
