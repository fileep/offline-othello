package app.offlineothello.vision

import app.offlineothello.game.Disc
import app.offlineothello.game.Position
import app.offlineothello.game.Squares
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What a square of a photographed board holds. */
enum class SquareReading { EMPTY, BLACK, WHITE }

/** A point in a photo, in pixels from its top left corner. */
data class PhotoPoint(val x: Float, val y: Float)

/**
 * A board read from a photo. [corners] are the board's a1, h1, h8 and a8 corners, which is top
 * left, top right, bottom right and bottom left as the app draws a board. [squares] and
 * [confidence] are indexed like [Squares], and a confidence runs from 0, a guess, to 1, sure.
 */
class BoardReading(
    val corners: List<PhotoPoint>,
    val squares: List<SquareReading>,
    val confidence: List<Float>,
) {
    val blackCount: Int get() = squares.count { it == SquareReading.BLACK }
    val whiteCount: Int get() = squares.count { it == SquareReading.WHITE }
    val overallConfidence: Float get() = confidence.average().toFloat()

    /** Squares that were hard to read, as a bitboard, so they can be pointed out for checking. */
    val doubtful: Long
        get() = confidence.foldIndexed(0L) { square, bits, sure -> if (sure < DOUBTFUL) bits or Squares.bit(square) else bits }

    /** The position read, with [sideToMove] to move, since a photo cannot show whose turn it is. */
    fun position(sideToMove: Disc = Disc.BLACK): Position {
        var black = 0L
        var white = 0L
        squares.forEachIndexed { square, reading ->
            when (reading) {
                SquareReading.BLACK -> black = black or Squares.bit(square)
                SquareReading.WHITE -> white = white or Squares.bit(square)
                SquareReading.EMPTY -> Unit
            }
        }
        return Position(black, white, sideToMove)
    }

    companion object {
        const val DOUBTFUL = 0.75f
    }
}

/**
 * Where the board is in a photo: [reading] when a board was found and read with confidence, and
 * otherwise [outline], the corners of the likeliest board-shaped patch for the player to drag
 * into place, or null when nothing in the photo looks like a board.
 */
class BoardSearch(val reading: BoardReading?, val outline: List<PhotoPoint>?)

/**
 * Reads a Reversi board from a photo, given as ARGB pixels the way Android's Bitmap.getPixels
 * returns them. Works on any board color, since each square is judged against the board's
 * own color right around it.
 */
object BoardRecognizer {

    /**
     * Finds the board and reads it, or returns null when no board can be seen in the photo. A
     * patch of color counts as a board when most of its grid lines show, or, for a blurred
     * photo of faint lines, when nearly all its squares' corners show the board color and its
     * squares hold discs of both colors, each read with confidence.
     */
    fun recognize(pixels: IntArray, width: Int, height: Int): BoardReading? = locate(pixels, width, height).reading

    /**
     * Finds and reads the board as [recognize] does. When no outline passes as a board, the
     * likeliest one is still given, so the player starts from it rather than from nothing: discs
     * on a grid, or a single color all over with a few discs on it, or else the [guide].
     *
     * [guide] is the square the camera showed the player to frame the board in, in photo pixels:
     * outlines inside it count for more. An uploaded photo has none.
     */
    fun locate(pixels: IntArray, width: Int, height: Int, guide: List<PhotoPoint>? = null): BoardSearch {
        require(pixels.size >= width * height) { "Expected ${width * height} pixels" }
        val outlines = BoardFinder(pixels, width, height, guide?.flat()).find()
        for (outline in outlines) {
            // Most of a grid, sharply drawn, is a board even where a hand or a hinge hides some of its color.
            val clearGrid = outline.crossings >= CLEAR_GRID_AGREEMENT && outline.linesShown >= MIN_LINES &&
                outline.gridRatio >= if (outline.linesShown >= CLEAR_LINES) CLEAR_GRID_RATIO else SHARP_GRID_RATIO
            val grid = clearGrid || outline.gridRatio >= MIN_GRID_RATIO && outline.linesShown >= MIN_LINES && outline.crossings >= GRID_AGREEMENT
            if (!grid && outline.agreement < PLAIN_AGREEMENT) continue
            val reading = SquareReader(pixels, width, height, outline.corners).read(outline.corners.points())
            if (grid || looksLikeDiscs(reading, outline.linesShown >= PART_GRID_LINES)) return BoardSearch(reading, reading.corners)
        }
        // Discs on a grid say a board is there even when it cannot be read for sure.
        val likeliest = outlines.firstOrNull { outline ->
            outline.fromDiscs ||
                outline.agreement >= GUESS_AGREEMENT &&
                SquareReader(pixels, width, height, outline.corners).read(outline.corners.points())
                    .let { it.blackCount + it.whiteCount >= GUESS_DISCS }
        }
        // With a guide, the corners go where the player framed the board rather than nowhere.
        return BoardSearch(null, likeliest?.corners?.points() ?: guide)
    }

    /**
     * Discs of both colors, each read with confidence, unless [partGrid] says some of the grid
     * shows too: then a slightly misplaced outline may leave a few discs less certain.
     */
    private fun looksLikeDiscs(reading: BoardReading, partGrid: Boolean): Boolean {
        if (reading.blackCount < 1 || reading.whiteCount < 1 || reading.blackCount + reading.whiteCount < PLAIN_DISCS) return false
        val discs = reading.squares.indices.filter { reading.squares[it] != SquareReading.EMPTY }
        return partGrid || discs.minOf { reading.confidence[it] } >= PLAIN_CONFIDENCE
    }

    private const val MIN_GRID_RATIO = 1.3f
    private const val MIN_LINES = 10
    private const val GRID_AGREEMENT = 0.65f
    private const val CLEAR_GRID_RATIO = 4f

    /** With fewer lines showing on their own, those that show must stand out this much more. */
    private const val SHARP_GRID_RATIO = 10f
    private const val CLEAR_LINES = 12
    private const val CLEAR_GRID_AGREEMENT = 0.5f
    private const val PLAIN_AGREEMENT = 0.9f
    private const val PLAIN_DISCS = 6
    private const val PLAIN_CONFIDENCE = 0.9f
    private const val PART_GRID_LINES = 6

    /**
     * An outline that is not surely a board is still offered as one when nearly every square's
     * corners show one color and a few discs stand out from it: the starting four do. Patches
     * of a cluttered table reach about 0.9 at most.
     */
    private const val GUESS_AGREEMENT = 0.95f
    private const val GUESS_DISCS = 2

    /** Reads the squares inside [corners], given as a1, h1, h8 and a8, for example after the player moved them. */
    fun readSquares(pixels: IntArray, width: Int, height: Int, corners: List<PhotoPoint>): BoardReading {
        require(corners.size == 4) { "A board has four corners" }
        require(pixels.size >= width * height) { "Expected ${width * height} pixels" }
        return SquareReader(pixels, width, height, corners.flat()).read(corners)
    }
}

/**
 * Compares the middle of each square with the board color around its four corners, where no
 * disc sits, so shade, glare and color casts change both alike. The differences, in CIELAB so
 * that a black disc on a dark board stands out as plainly as a white one, then fall into up to
 * three groups: none, for empty squares, and one each for the two kinds of disc, told apart by
 * which way they differ from the board. CIELAB shows little between very light colors, such as
 * the Sketch theme's white discs on its paper, so a kind of disc also counts when it stands out
 * in plain light.
 */
private class SquareReader(
    private val pixels: IntArray,
    private val width: Int,
    private val height: Int,
    corners: FloatArray,
) {
    private val homography = Homography(corners)
    private val cellPixels = (0 until 4).sumOf { i ->
        val j = (i + 1) % 4
        hypot(corners[2 * j] - corners[2 * i], corners[2 * j + 1] - corners[2 * i + 1]).toDouble()
    }.toFloat() / 32f
    private val box = (cellPixels * BOX_SHARE).roundToInt().coerceIn(0, MAX_BOX)

    fun read(corners: List<PhotoPoint>): BoardReading {
        val features = Array(Squares.COUNT) { FloatArray(3) }
        val deviations = FloatArray(Squares.COUNT * 4)
        val sample = FloatArray(3)
        val ring = Array(3) { FloatArray(RING_SAMPLES) }
        val patches = Array(Squares.COUNT) { Array(4) { FloatArray(3) } }
        val spots = Array(3) { FloatArray(PATCH_SPOTS.size) }
        // Every spot of every corner patch, by square, corner, spot and channel.
        val allSpots = FloatArray(Squares.COUNT * 4 * PATCH_SPOTS.size * 3)
        val centres = Array(Squares.COUNT) { FloatArray(3) }
        // The same in linear light, for the plain-light view.
        val light = FloatArray(3)
        val ringLight = Array(3) { FloatArray(RING_SAMPLES) }
        val centresLight = Array(Squares.COUNT) { FloatArray(3) }
        for (square in 0 until Squares.COUNT) {
            val file = Squares.file(square)
            val rank = Squares.rank(square)
            var index = 0
            for ((radius, count) in RINGS) {
                for (step in 0 until count) {
                    val angle = (step + if (radius == RINGS[1].first) 0.5f else 0f) * 2f * Math.PI.toFloat() / count
                    val u = file + 0.5f + radius * cos(angle)
                    val v = rank + 0.5f + radius * sin(angle)
                    average(homography.x(u, v), homography.y(u, v), box, sample, light)
                    for (k in 0..2) {
                        ring[k][index] = sample[k]
                        ringLight[k][index] = light[k]
                    }
                    index++
                }
            }
            for (corner in 0 until 4) {
                val right = corner == 1 || corner == 2
                val low = corner >= 2
                // A patch beside the board's own edge sits a little further in, clear of a frame
                // line drawn just inside the edge, as the Sketch theme's is.
                val insetU = PATCH_INSET + if ((right && file == 7) || (!right && file == 0)) EDGE_SHIFT else 0f
                val insetV = PATCH_INSET + if ((low && rank == 7) || (!low && rank == 0)) EDGE_SHIFT else 0f
                val u = file + if (right) 1 - insetU else insetU
                val v = rank + if (low) 1 - insetV else insetV
                // Five spots around the corner, so a grid line or a star point under one or two
                // of them does not change the board color found.
                for ((spot, offset) in PATCH_SPOTS.withIndex()) {
                    val su = u + offset.first * if (right) -1 else 1
                    val sv = v + offset.second * if (low) -1 else 1
                    average(homography.x(su, sv), homography.y(su, sv), box, sample)
                    for (k in 0..2) {
                        spots[k][spot] = sample[k]
                        allSpots[((square * 4 + corner) * PATCH_SPOTS.size + spot) * 3 + k] = sample[k]
                    }
                }
                for (k in 0..2) patches[square][corner][k] = median(spots[k], PATCH_SPOTS.size)
            }
            for (k in 0..2) {
                centres[square][k] = median(ring[k], index)
                centresLight[square][k] = median(ringLight[k], index)
            }
        }
        // The board's color over the whole board: the one most corner patches share. On a crowded
        // board, or with discs thick enough to lean over a corner as seen from the side, discs cover
        // many patches, and around some squares most of them, but not most patches over the board.
        val everyPatch = Array(3) { k -> FloatArray(Squares.COUNT * 4) { patches[it / 4][it % 4][k] } }
        val overall = FloatArray(3)
        commonColor(everyPatch, Squares.COUNT * 4, overall)
        val pool = Array(3) { FloatArray(16 * PATCH_SPOTS.size) }
        val board = FloatArray(3)
        val boardLight = FloatArray(3)
        val patchLight = FloatArray(3)
        val lightFeatures = Array(Squares.COUNT) { FloatArray(3) }
        val lightDeviations = FloatArray(Squares.COUNT * 4)
        for (square in 0 until Squares.COUNT) {
            // Each square's own board color, for the shade and glare on it, from the spots around it
            // that look most like the board does overall.
            boardColor(pool, poolAround(square, allSpots, pool), overall, board)
            // The square's own corners that show that color then give it more exactly, as glare that
            // peaks over this square lights them more than the spots further away.
            val near = board.copyOf()
            var own = 0
            board.fill(0f)
            for (corner in 0 until 4) {
                val p = patches[square][corner]
                if (!showsBoard(p, near)) continue
                for (k in 0..2) board[k] += p[k]
                own++
            }
            for (k in 0..2) board[k] = if (own > 0) board[k] / own else near[k]
            for (k in 0..2) features[square][k] = centres[square][k] - board[k]
            linearOf(board, boardLight)
            for (k in 0..2) lightFeatures[square][k] = centresLight[square][k] - boardLight[k]
            for (corner in 0 until 4) {
                val p = patches[square][corner]
                deviations[square * 4 + corner] = length(p[0] - board[0], p[1] - board[1], p[2] - board[2])
                linearOf(p, patchLight)
                lightDeviations[square * 4 + corner] =
                    length(patchLight[0] - boardLight[0], patchLight[1] - boardLight[1], patchLight[2] - boardLight[2])
            }
        }
        deviations.sort()
        lightDeviations.sort()
        val noise = max(deviations[(deviations.size * NOISE_QUANTILE).toInt()], MIN_NOISE)
        val lightNoise = max(lightDeviations[(lightDeviations.size * NOISE_QUANTILE).toInt()], MIN_LIGHT_NOISE)
        val (squares, confidence) = classify(features, noise, lightFeatures, lightNoise)
        return BoardReading(corners, squares, confidence)
    }

    /**
     * Gathers into [pool] every spot of the patches around [square]'s four corners, its
     * neighbours' as well as its own, and returns how many there are: up to 80.
     */
    private fun poolAround(square: Int, allSpots: FloatArray, pool: Array<FloatArray>): Int {
        val file = Squares.file(square)
        val rank = Squares.rank(square)
        var count = 0
        for (gy in rank..rank + 1) for (gx in file..file + 1) {
            for ((dx, dy, corner) in AROUND) {
                val cellX = gx + dx
                val cellY = gy + dy
                if (cellX !in 0 until 8 || cellY !in 0 until 8) continue
                val owner = Squares.of(cellX, cellY)
                for (spot in PATCH_SPOTS.indices) {
                    for (k in 0..2) pool[k][count] = allSpots[((owner * 4 + corner) * PATCH_SPOTS.size + spot) * 3 + k]
                    count++
                }
            }
        }
        return count
    }

    /**
     * The color most of the first [count] spots in [pool] share, written to [out]: the mean of the
     * spots near the one with the most others near it. Spots a disc or a grid line covers differ
     * from the board each in their own way, while the rest agree.
     */
    private fun commonColor(pool: Array<FloatArray>, count: Int, out: FloatArray) {
        var best = 0
        var bestNear = -1
        for (i in 0 until count) {
            var near = 0
            for (j in 0 until count) if (spotDistance(pool, i, j) < COMMON_RADIUS) near++
            if (near > bestNear) {
                best = i
                bestNear = near
            }
        }
        out.fill(0f)
        var n = 0
        for (j in 0 until count) {
            if (spotDistance(pool, best, j) >= COMMON_RADIUS) continue
            for (k in 0..2) out[k] += pool[k][j]
            n++
        }
        for (k in 0..2) out[k] /= n
    }

    /**
     * The board's color among the first [count] spots in [pool], written to [out]. The spots fall
     * into groups of one color each, the board's and those of the discs and lines that cover some
     * spots, and the board's is the group most like [overall], the board's color over the whole
     * board. Glare or shade on this part of the board changes its lightness more than its hue, so
     * lightness counts for less in that likeness.
     */
    private fun boardColor(pool: Array<FloatArray>, count: Int, overall: FloatArray, out: FloatArray) {
        val taken = BooleanArray(count)
        val mean = FloatArray(3)
        var bestDistance = Float.MAX_VALUE
        repeat(MAX_GROUPS) {
            // The spot with the most untaken spots near it starts the next group.
            var seed = -1
            var seedNear = 0
            for (i in 0 until count) {
                if (taken[i]) continue
                var near = 0
                for (j in 0 until count) if (!taken[j] && spotDistance(pool, i, j) < COMMON_RADIUS) near++
                if (near > seedNear) {
                    seed = i
                    seedNear = near
                }
            }
            if (seed < 0 || seedNear < MIN_GROUP) return@repeat
            mean.fill(0f)
            for (j in 0 until count) {
                if (taken[j] || spotDistance(pool, seed, j) >= COMMON_RADIUS) continue
                taken[j] = true
                for (k in 0..2) mean[k] += pool[k][j] / seedNear
            }
            val distance = shadedDistance(mean, overall)
            if (distance < bestDistance) {
                bestDistance = distance
                mean.copyInto(out)
            }
        }
        if (bestDistance == Float.MAX_VALUE) overall.copyInto(out)
    }

    /**
     * Whether a corner [patch] shows the [board] color. Glare can light it well beyond that
     * color, while a patch much darker is more likely the edge of a black disc on a dark board.
     */
    private fun showsBoard(patch: FloatArray, board: FloatArray): Boolean =
        shadedDistance(patch, board) < if (patch[0] > board[0]) LIGHTER_CORNER else DARKER_CORNER

    /** Color distance that cares less about lightness, so a board in shade still counts as one color. */
    private fun shadedDistance(a: FloatArray, b: FloatArray): Float = length((a[0] - b[0]) * SHADE_WEIGHT, a[1] - b[1], a[2] - b[2])

    /** [shadedDistance] between two spots in a pool. */
    private fun spotDistance(pool: Array<FloatArray>, i: Int, j: Int): Float =
        length((pool[0][i] - pool[0][j]) * SHADE_WEIGHT, pool[1][i] - pool[1][j], pool[2][i] - pool[2][j])

    /**
     * The CIELAB color of the mean light of the pixels within [radius] of the nearest pixel to
     * [x], [y], and that light itself, as linear red, green and blue, in [light] when given.
     */
    private fun average(x: Float, y: Float, radius: Int, out: FloatArray, light: FloatArray? = null) {
        val cx = x.roundToInt().coerceIn(0, width - 1)
        val cy = y.roundToInt().coerceIn(0, height - 1)
        var r = 0f
        var g = 0f
        var b = 0f
        var count = 0
        for (yy in max(0, cy - radius)..min(height - 1, cy + radius)) {
            val row = yy * width
            for (xx in max(0, cx - radius)..min(width - 1, cx + radius)) {
                val p = pixels[row + xx]
                r += LINEAR[(p shr 16) and 255]
                g += LINEAR[(p shr 8) and 255]
                b += LINEAR[p and 255]
                count++
            }
        }
        labOf(r / count, g / count, b / count, out)
        if (light != null) {
            light[0] = r / count
            light[1] = g / count
            light[2] = b / count
        }
    }

    /** One way of grouping the squares: each one's group, each group's middle and spread, which are in use, and how badly it fits. */
    private class Grouping(val labels: IntArray, val means: Array<FloatArray>, val spreads: Array<FloatArray>, val active: BooleanArray) {
        var cost = 0f
    }

    /**
     * Groups the squares as a mixture of three round clusters: empty, fixed at no difference from
     * the board, and black and white. A disc cluster too close to the board, or pointing the same
     * way as the other one, is dropped, so a board with only one kind of disc, or none, still reads
     * correctly.
     *
     * Grouping like this can settle on a poor split, so it starts from a few pairs of squares and
     * keeps the grouping that fits best: the darkest and lightest squares that stand out, which
     * suits most boards; the darkest and the square most unlike both it and the board, for a pale
     * board where both kinds are darker than an empty square and the lightest square is only a
     * faint marker dot; and the same from the lightest, for a dark board whose black discs barely
     * show. On a pale board with white discs only a little lighter than it, the second start can
     * land on a black disc in another light, and the first one is then the better fit.
     */
    private fun classify(
        features: Array<FloatArray>,
        noise: Float,
        lightFeatures: Array<FloatArray>,
        lightNoise: Float,
    ): Pair<List<SquareReading>, List<Float>> {
        val n = features.size
        val discFloor = max(DISC_NOISE_RATIO * noise, MIN_DISC_CONTRAST)
        val lightFloor = max(LIGHT_NOISE_RATIO * lightNoise, MIN_LIGHT_CONTRAST)
        val clearest = features.maxOf { norm(it) }
        val clearestLight = lightFeatures.maxOf { norm(it) }

        /**
         * Whether a difference from the board, [lab] in CIELAB and [plain] in linear light, is big
         * enough to be a disc's in either, and at least [share] of the clearest square's there.
         */
        fun standsOut(lab: FloatArray, plain: FloatArray, share: Float = 0f): Boolean =
            norm(lab) >= max(discFloor, share * clearest) || norm(plain) >= max(lightFloor, share * clearestLight)

        // A square has to differ by a share of the clearest disc to start a kind of disc, or on a
        // near-black board an empty square with a neighbour's glow spilling into it could.
        val standing = features.indices.filter { standsOut(features[it], lightFeatures[it], STANDING_SHARE) }
            .ifEmpty { features.indices.toList() }
        val darkest = standing.minBy { brightness(features[it]) }
        val lightest = standing.maxBy { brightness(features[it]) }
        val unlikeDarkest = standing.maxBy { min(norm(features[it]), distance(features[it], features[darkest])) }
        val unlikeLightest = standing.maxBy { min(norm(features[it]), distance(features[it], features[lightest])) }
        val starts = listOf(darkest to lightest, darkest to unlikeDarkest, unlikeLightest to lightest).distinct()

        fun group(blackStart: Int, whiteStart: Int): Grouping {
            val means = Array(3) { FloatArray(3) }
            val lightMeans = Array(3) { FloatArray(3) }
            // Each group's spread in lightness and in color apart: moire streaks a disc's color
            // much more than its lightness, and the two kinds of disc differ most in lightness.
            val spreads = Array(3) { FloatArray(2) }
            val active = booleanArrayOf(true, true, true)
            features[blackStart].copyInto(means[BLACK])
            features[whiteStart].copyInto(means[WHITE])
            lightFeatures[blackStart].copyInto(lightMeans[BLACK])
            lightFeatures[whiteStart].copyInto(lightMeans[WHITE])
            spreads[EMPTY].fill(2f * noise)
            for (c in intArrayOf(BLACK, WHITE)) {
                spreads[c].fill(max(noise, SPREAD_SHARE * norm(means[c])))
                if (!standsOut(means[c], lightMeans[c])) active[c] = false
            }
            val labels = IntArray(n) { -1 }
            for (round in 0 until MAX_ROUNDS) {
                var changed = false
                for (i in 0 until n) {
                    val best = (0..2).filter { active[it] }.minBy { cost(features[i], means[it], spreads[it]) }
                    if (best != labels[i]) changed = true
                    labels[i] = best
                }
                for (c in 0..2) {
                    val members = (0 until n).filter { labels[it] == c }
                    if (members.isEmpty()) {
                        if (c != EMPTY) active[c] = false
                        continue
                    }
                    if (c != EMPTY) {
                        for (k in 0..2) means[c][k] = members.sumOf { features[it][k].toDouble() }.toFloat() / members.size
                        for (k in 0..2) lightMeans[c][k] = members.sumOf { lightFeatures[it][k].toDouble() }.toFloat() / members.size
                    }
                    val m = means[c]
                    val lightness = members.sumOf { i -> ((features[i][0] - m[0]) * (features[i][0] - m[0])).toDouble() }.toFloat()
                    val color = members.sumOf { i ->
                        val d = features[i]
                        ((d[1] - m[1]) * (d[1] - m[1]) + (d[2] - m[2]) * (d[2] - m[2])).toDouble()
                    }.toFloat()
                    val found = floatArrayOf(sqrt(lightness / members.size), sqrt(color / (2f * members.size)))
                    for (k in 0..1) {
                        spreads[c][k] = if (c == EMPTY) {
                            found[k].coerceIn(noise, max(noise, discFloor / EMPTY_SPREAD_LIMIT))
                        } else {
                            max(found[k], max(noise, SPREAD_SHARE * norm(means[c])))
                        }
                    }
                }
                for (c in intArrayOf(BLACK, WHITE)) {
                    if (active[c] && !standsOut(means[c], lightMeans[c])) {
                        active[c] = false
                        changed = true
                    }
                }
                if (active[BLACK] && active[WHITE] && alike(means[BLACK], means[WHITE])) {
                    // One kind of disc split in two: keep it whole, as black when darker than the board.
                    val members = (0 until n).filter { labels[it] == BLACK || labels[it] == WHITE }
                    val merged = FloatArray(3) { k -> members.sumOf { features[it][k].toDouble() }.toFloat() / members.size }
                    val keep = if (brightness(merged) < 0f) BLACK else WHITE
                    merged.copyInto(means[keep])
                    active[if (keep == BLACK) WHITE else BLACK] = false
                    changed = true
                }
                if (active[BLACK] && active[WHITE] && brightness(means[BLACK]) > brightness(means[WHITE])) {
                    val swap = means[BLACK].copyOf()
                    means[WHITE].copyInto(means[BLACK])
                    swap.copyInto(means[WHITE])
                    spreads[BLACK] = spreads[WHITE].also { spreads[WHITE] = spreads[BLACK] }
                    changed = true
                }
                if (!changed) break
            }
            val grouping = Grouping(labels, means, spreads, active)
            // How badly the squares fit, with a charge for each kind of disc, so that one kind is
            // not split in two only to fit a little better.
            grouping.cost = (0 until n).sumOf { i ->
                (0..2).filter { active[it] }.minOf { cost(features[i], means[it], spreads[it]) }.toDouble()
            }.toFloat() + KIND_COST * (if (active[BLACK]) 1 else 0) + KIND_COST * (if (active[WHITE]) 1 else 0)
            return grouping
        }

        val chosen = starts.map { (black, white) -> group(black, white) }.minBy { it.cost }
        val readings = ArrayList<SquareReading>(n)
        val confidence = ArrayList<Float>(n)
        for (i in 0 until n) {
            val costs = FloatArray(3) { if (chosen.active[it]) cost(features[i], chosen.means[it], chosen.spreads[it]) else Float.MAX_VALUE }
            val best = costs.indices.minBy { costs[it] }
            var total = 0.0
            for (c in 0..2) if (chosen.active[c]) total += exp((costs[best] - costs[c]).toDouble())
            readings += when (best) {
                BLACK -> SquareReading.BLACK
                WHITE -> SquareReading.WHITE
                else -> SquareReading.EMPTY
            }
            confidence += (1.0 / total).toFloat()
        }
        return readings to confidence
    }

    /**
     * The negative log likelihood of [f] in a cluster around [mean] that spreads by [spread]'s
     * first number in lightness and its second in color.
     */
    private fun cost(f: FloatArray, mean: FloatArray, spread: FloatArray): Float {
        val d0 = f[0] - mean[0]
        val d1 = f[1] - mean[1]
        val d2 = f[2] - mean[2]
        return d0 * d0 / (2f * spread[0] * spread[0]) + (d1 * d1 + d2 * d2) / (2f * spread[1] * spread[1]) + ln(spread[0]) + 2f * ln(spread[1])
    }

    /** Two disc clusters that differ from the board the same way and by about as much. */
    private fun alike(a: FloatArray, b: FloatArray): Boolean {
        val na = norm(a)
        val nb = norm(b)
        val cosine = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]) / (na * nb)
        return cosine > SAME_DIRECTION && max(na, nb) < SAME_SIZE * min(na, nb)
    }

    private companion object {
        const val EMPTY = 0
        const val BLACK = 1
        const val WHITE = 2

        /** Rings around a square's middle, in squares: outside any marker dot, inside any disc. */
        val RINGS = listOf(0.19f to 8, 0.25f to 12, 0.31f to 16)
        val RING_SAMPLES = RINGS.sumOf { it.second }
        const val PATCH_INSET = 0.14f

        /** Offsets from a corner patch's middle, in squares, towards the middle of the square. */
        val PATCH_SPOTS = listOf(0f to 0f, 0.05f to 0f, 0f to 0.05f, -0.04f to 0.03f, 0.03f to -0.04f)
        const val BOX_SHARE = 0.035f
        const val MAX_BOX = 4

        /** The least noise taken, in CIELAB units, as are the differences below. */
        const val MIN_NOISE = 1f

        /** Most corners are clean board, so a low share of their spread is the photo's noise. */
        const val NOISE_QUANTILE = 0.3f

        /** A kind of disc differs from the board by at least this many times the noise, and at least the contrast after it. */
        const val DISC_NOISE_RATIO = 3f
        const val MIN_DISC_CONTRAST = 8f

        /** The same in linear light, 0 to 1, where differences between very light colors stay large. */
        const val MIN_LIGHT_NOISE = 0.004f
        const val LIGHT_NOISE_RATIO = 5f
        const val MIN_LIGHT_CONTRAST = 0.025f
        const val SPREAD_SHARE = 0.15f
        const val EMPTY_SPREAD_LIMIT = 2.5f
        const val STANDING_SHARE = 0.05f
        const val EDGE_SHIFT = 0.04f

        /** Spots this close, in CIELAB, show the same color. */
        const val COMMON_RADIUS = 10f

        /** The most groups of one color the spots around a square are sorted into, and the fewest spots in one. */
        const val MAX_GROUPS = 4
        const val MIN_GROUP = 4

        /** How far, in [shadedDistance], a square's own corner patch lighter or darker than the board around it may be. */
        const val LIGHTER_CORNER = 25f
        const val DARKER_CORNER = 10f

        /** How much lightness counts when telling board spots apart: shade changes it most. */
        const val SHADE_WEIGHT = 0.5f

        /**
         * The four patches around a grid crossing, as the cell's offset from the crossing and the
         * patch's corner of that cell: top left 0, top right 1, bottom right 2, bottom left 3.
         */
        val AROUND = listOf(Triple(-1, -1, 2), Triple(0, -1, 3), Triple(-1, 0, 1), Triple(0, 0, 0))
        const val SAME_DIRECTION = 0.8f
        const val SAME_SIZE = 2.5f
        const val MAX_ROUNDS = 25

        /**
         * What a kind of disc costs a grouping, in the units of [cost]: half its four numbers
         * (middle and spread) times the log of the 64 squares, as the Bayesian information
         * criterion charges.
         */
        const val KIND_COST = 8.3f
    }
}

/**
 * How much lighter than the board a color difference is. Redder counts as lighter too, so the
 * app's kiwi slices, a deep green, read as darker than its orange slices, as black is to white.
 */
private fun brightness(f: FloatArray): Float = f[0] + RED_LIGHTNESS * f[1]

/** How much a step towards red, in CIELAB's a, counts as lighter. */
private const val RED_LIGHTNESS = 0.25f

private fun norm(f: FloatArray): Float = length(f[0], f[1], f[2])

private fun distance(a: FloatArray, b: FloatArray): Float = length(a[0] - b[0], a[1] - b[1], a[2] - b[2])

private fun length(a: Float, b: Float, c: Float): Float = sqrt(a * a + b * b + c * c)

private fun median(values: FloatArray, count: Int): Float {
    val sorted = values.copyOf(count)
    sorted.sort()
    return if (count % 2 == 1) sorted[count / 2] else (sorted[count / 2 - 1] + sorted[count / 2]) / 2f
}
