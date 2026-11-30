package app.offlineothello.vision

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finds a board's four corners in a photo. A board is a large patch of one color with discs
 * on it and grid lines across it, so each color common near the middle of the photo is tried
 * in turn: the patch of that color gives a four-sided outline, scored by its size and by how
 * many of its squares' corners show that color. The best few outlines are then fitted to the
 * grid lines in the photo, and the one whose grid shows best wins.
 */
internal class BoardFinder(
    private val pixels: IntArray,
    private val width: Int,
    private val height: Int,
    /** Where the player framed the board, as four corners in photo pixels, when a camera guide was shown. */
    private val guide: FloatArray? = null,
) {
    private val scale = max(1, ceil(max(width, height) / WORK_SIDE.toDouble()).toInt())
    private val w = width / scale
    private val h = height / scale

    /** The photo shrunk by [scale], in CIELAB. */
    private val lab = FloatArray(w * h * 3)

    /**
     * [lab] blurred a little more, for choosing the colors to try: the stripes of a photographed
     * screen cannot beat against the blocks in it. The patches themselves come from [lab], whose
     * gaps between crowded discs are still the board's color.
     */
    private val smoothLab = FloatArray(w * h * 3)

    /** Full-size brightness, for finding grid lines. */
    private val brightness = FloatArray(width * height)

    /** [brightness] blurred by each radius, made when first needed. */
    private val blurred = arrayOfNulls<FloatArray>(MAX_BLUR + 1)

    /** The blurred brightness that grid lines are being looked for in. */
    private var luma = brightness

    /** A possible outline, with [prior] multiplying its score after the grid fit too. */
    private class Candidate(
        val corners: FloatArray,
        val score: Float,
        val prior: Float = 1f,
        val fromDiscs: Boolean = false,
        /** Whether discs over the whole board fix its corners, more exactly than its lines would. */
        val pinned: Boolean = false,
    )

    /**
     * A possible board: its corners in reading order, how board-like it looks, how much more
     * line there is along its grid lines than between them, how many of the 14 inner grid lines
     * show on their own, the share of its squares' corners that show the board color, and the
     * share of its grid's crossings with the board color in at least one corner beside them,
     * which discs crowding a board, or leaning over corners as seen from the side, cannot hide.
     */
    class Outline(
        val corners: FloatArray,
        val score: Float,
        val gridRatio: Float,
        val linesShown: Int,
        val agreement: Float,
        val crossings: Float,
        /** Whether the outline came from discs on a grid, which on their own say a board is there. */
        val fromDiscs: Boolean = false,
        /** Whether discs all over the board fix its corners. */
        val pinned: Boolean = false,
    )

    /** The likeliest boards, best first. */
    fun find(): List<Outline> {
        if (w < MIN_WORK_SIDE || h < MIN_WORK_SIDE) return emptyList()
        shrink()
        for (i in 0 until width * height) {
            val p = pixels[i]
            brightness[i] = 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)
        }
        val candidates = ArrayList<Candidate>()
        for (seed in seeds()) {
            for (tolerance in TOLERANCES) {
                val mask = mask(seed, tolerance)
                // A narrow closing keeps a board apart from things beside it; a wide one joins up a
                // board that discs crowd, or that a hinge or frame line splits, into one patch.
                for (radius in CLOSINGS) {
                    for (outline in outlines(closed(mask, radius))) {
                        val score = score(outline, seed, tolerance) ?: continue
                        val prior = guided(outline)
                        candidates += Candidate(outline, score * prior, prior)
                    }
                }
            }
        }
        // Discs on a grid mark out a crowded board that hides its lines and breaks up its color.
        // Where the discs leave edge rows empty, the board's color tells which way it lies around them.
        for (placements in DiscLattice.find(brightness, width, height)) {
            placements.mapNotNull { outline -> scoreAnyColor(outline)?.let { outline to it } }
                .sortedByDescending { it.second }.take(DISC_PLACEMENTS)
                .forEach { (outline, score) ->
                    // Discs over the whole board fix where it is; discs over part of it leave room to slip.
                    val prior = (if (placements.size == 1) DISC_PRIOR else PART_DISC_PRIOR) * guided(outline)
                    candidates += Candidate(outline, score * prior, prior, fromDiscs = true, pinned = placements.size == 1)
                }
        }
        // The square the player framed the board in is a place to look for its grid too.
        guide?.let { candidates += Candidate(it, (scoreAnyColor(it) ?: 0f) * GUIDE_PRIOR, GUIDE_PRIOR) }
        candidates.sortByDescending { it.score }
        val distinct = ArrayList<Candidate>()
        for (candidate in candidates) {
            if (distinct.none { sameOutline(it.corners, candidate.corners) }) distinct += candidate
            if (distinct.size == MAX_REFINED) break
        }
        val fitted = ArrayList<Outline>()
        for (candidate in distinct) {
            val outline = fitToGrid(candidate)
            fitted += outline
            // A whole, clear grid in the board's color is the board, so the rest need no fitting.
            if (outline.linesShown >= CLEAR_LINES && outline.gridRatio >= STRONG_GRID && outline.crossings >= CLEAR_AGREEMENT) break
        }
        // Discs all over the board fix where it is, so an outline somewhere else is a frame around
        // it, a patch beside it or another board, and counts for less.
        val pin = fitted.filter { it.pinned }.maxByOrNull { it.score }
        val weighed = if (pin == null) fitted else fitted.map { o ->
            if (o.pinned || sameBoard(pin.corners, o.corners)) o
            else Outline(o.corners, o.score * ELSEWHERE, o.gridRatio, o.linesShown, o.agreement, o.crossings, o.fromDiscs, o.pinned)
        }
        // Two outlines fitted to the same board keep the better fit, ranked as the better one was,
        // except that corners discs fix stay.
        val kept = ArrayList<Outline>()
        for (outline in weighed.sortedByDescending { it.score }) {
            val twin = kept.indexOfFirst { sameBoard(it.corners, outline.corners) }
            if (twin < 0) {
                kept += outline
                continue
            }
            val held = kept[twin]
            val better = if (held.pinned) held else if (outline.pinned || outline.gridRatio > held.gridRatio) outline else held
            if (better !== held) {
                kept[twin] = Outline(
                    better.corners, held.score, better.gridRatio, better.linesShown, better.agreement, better.crossings,
                    better.fromDiscs || held.fromDiscs, better.pinned,
                )
            }
        }
        return kept
    }

    /** How far the furthest corner of [b] is from [a]'s, in [a]'s squares. */
    private fun moved(a: FloatArray, b: FloatArray): Float {
        val square = (side(a, 0) + side(a, 1) + side(a, 2) + side(a, 3)) / 32f
        return (0 until 4).maxOf { hypot(a[2 * it] - b[2 * it], a[2 * it + 1] - b[2 * it + 1]) } / square
    }

    private fun sameBoard(a: FloatArray, b: FloatArray): Boolean {
        val limit = SAME_BOARD * (side(a, 0) + side(a, 1) + side(a, 2) + side(a, 3)) / 32f
        return (0 until 4).all { hypot(a[2 * it] - b[2 * it], a[2 * it + 1] - b[2 * it + 1]) < limit }
    }

    /**
     * Fits [candidate] to the grid lines, looking through a light blur first, which keeps faint
     * lines, and then, if the grid did not show clearly, through a heavier one, which hides the
     * pixels and stripes of a photographed screen.
     */
    private fun fitToGrid(candidate: Candidate): Outline {
        var best: Outline? = null
        var lastRadius = -1
        for (share in BLUR_SHARES) {
            val radius = blurRadius(candidate.corners, share)
            if (radius == lastRadius) continue
            lastRadius = radius
            luma = blurred[radius] ?: boxBlur(brightness, radius).also { blurred[radius] = it }
            val corners = refine(candidate.corners).let { fitted ->
                // A grid fitted to discs all over the board is exact to a small share of a square:
                // lines that pull it further are a frame line or a coordinate strip beside the board.
                if (candidate.pinned && moved(candidate.corners, fitted) > PINNED_SLACK) candidate.corners else fitted
            }
            val ratio = gridRatio(corners)
            val color = cornerColor(corners)
            val agreement = agreement(corners, color, FINAL_TOLERANCE)
            val crossings = crossings(corners, color, FINAL_TOLERANCE)
            val lines = linesShown(corners)
            // Clear lines count for more when most of the grid shows, not just a few lines of it.
            val shown = lines / 14f
            var grid = ratio.coerceIn(1f, MAX_GRID_BONUS) * (0.1f + 0.9f * shown * shown)
            // Discs all over the board show its grid as well as lines would, where its lines are faint.
            if (candidate.pinned) grid = max(grid, PINNED_GRID)
            val outline = Outline(
                clockwise(corners), shapeScore(corners, crossings) * grid * candidate.prior, ratio, lines, agreement, crossings,
                candidate.fromDiscs, candidate.pinned,
            )
            if (best == null || outline.score > best.score) best = outline
            if (ratio >= STRONG_GRID) break
        }
        return checkNotNull(best)
    }

    /**
     * How many of the 14 inner grid lines stand out on their own against the lines through the
     * middle of the squares. Stripes or edges elsewhere in a photo can line up with a few of a
     * board's lines by chance, but not with most of them.
     */
    private fun linesShown(corners: FloatArray): Int {
        val homography = Homography(corners)
        val between = FloatArray(2 * 8 * 8)
        var n = 0
        for (k in 0 until 8) for (cell in 0 until 8) {
            between[n++] = pieceOfLine(homography, k + 0.5f, cell, true)
            between[n++] = pieceOfLine(homography, k + 0.5f, cell, false)
        }
        between.sort()
        val reference = max(between[between.size / 2], MIN_LINE_CONTRAST / LINE_SHOWS)
        var shown = 0
        for (k in 1..7) for (down in booleanArrayOf(true, false)) {
            var sum = 0f
            for (cell in 0 until 8) sum += pieceOfLine(homography, k.toFloat(), cell, down)
            if (sum / 8 >= LINE_SHOWS * reference) shown++
        }
        return shown
    }

    /**
     * Larger, nearer the middle and with more of the board color at its squares' corners is
     * better. A patch cut off by the photo's edge is more often the table than a board, since a
     * board is photographed whole.
     */
    private fun shapeScore(corners: FloatArray, agreement: Float): Float {
        val area = quadArea(corners) / (width.toFloat() * height)
        val dx = ((corners[0] + corners[2] + corners[4] + corners[6]) / 4f - width / 2f) / width
        val dy = ((corners[1] + corners[3] + corners[5] + corners[7]) / 4f - height / 2f) / height
        // With a guide the player framed the board in, nearness to the photo's middle says nothing more.
        val centred = if (guide != null) 1f else 1f - 2f * (dx * dx + dy * dy)
        val onEdge = (0 until 4).count { i ->
            val x = corners[2 * i] / width
            val y = corners[2 * i + 1] / height
            x < ON_EDGE || x > 1 - ON_EDGE || y < ON_EDGE || y > 1 - ON_EDGE
        }
        return sqrt(area) * agreement * agreement * centred * if (onEdge >= 2) EDGE_PENALTY else 1f
    }

    /** Outlines of one patch found at different color tolerances, so only one of them is fitted. */
    private fun sameOutline(a: FloatArray, b: FloatArray): Boolean {
        val limit = SAME_OUTLINE * (side(a, 0) + side(a, 1) + side(a, 2) + side(a, 3)) / 4f
        return (0 until 4).all { hypot(a[2 * it] - b[2 * it], a[2 * it + 1] - b[2 * it + 1]) < limit }
    }

    private fun gridRatio(corners: FloatArray): Float = gridContrast(corners, 0f) / max(gridContrast(corners, 0.5f), MIN_BETWEEN)

    private fun shrink() {
        val sums = FloatArray(w * h * 3)
        for (y in 0 until h * scale) {
            val row = (y / scale) * w
            for (x in 0 until w * scale) {
                val p = pixels[y * width + x]
                val i = (row + x / scale) * 3
                sums[i] += LINEAR[(p shr 16) and 255]
                sums[i + 1] += LINEAR[(p shr 8) and 255]
                sums[i + 2] += LINEAR[p and 255]
            }
        }
        val block = (scale * scale).toFloat()
        val color = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val i = 3 * (y * w + x)
            labOf(sums[i] / block, sums[i + 1] / block, sums[i + 2] / block, lab, i)
            color.fill(0f)
            for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                val j = 3 * (yy.coerceIn(0, h - 1) * w + xx.coerceIn(0, w - 1))
                color[0] += sums[j]; color[1] += sums[j + 1]; color[2] += sums[j + 2]
            }
            labOf(color[0] / (9f * block), color[1] / (9f * block), color[2] / (9f * block), smoothLab, i)
        }
    }

    /** A blur radius of [share] of a square of the board outlined by [corners]. */
    private fun blurRadius(corners: FloatArray, share: Float): Int {
        val cell = (side(corners, 0) + side(corners, 1) + side(corners, 2) + side(corners, 3)) / 32f
        return (cell * share).roundToInt().coerceIn(1, MAX_BLUR)
    }

    private fun boxBlur(source: FloatArray, radius: Int): FloatArray {
        val across = FloatArray(width * height)
        val span = 2f * radius + 1f
        for (y in 0 until height) {
            val row = y * width
            var sum = 0f
            for (x in -radius..radius) sum += source[row + x.coerceIn(0, width - 1)]
            for (x in 0 until width) {
                across[row + x] = sum / span
                sum += source[row + min(width - 1, x + radius + 1)] - source[row + max(0, x - radius)]
            }
        }
        val result = FloatArray(width * height)
        for (x in 0 until width) {
            var sum = 0f
            for (y in -radius..radius) sum += across[y.coerceIn(0, height - 1) * width + x]
            for (y in 0 until height) {
                result[y * width + x] = sum / span
                sum += across[min(height - 1, y + radius + 1) * width + x] - across[max(0, y - radius) * width + x]
            }
        }
        return result
    }

    /**
     * The colors that cover most of the middle of the photo, most common first. Pixels count
     * for less the further they are from the middle, where a board is usually framed.
     */
    private fun seeds(): List<FloatArray> {
        val bins = L_BINS * AB_BINS * AB_BINS
        val weights = FloatArray(bins)
        val sums = FloatArray(bins * 3)
        var total = 0f
        val (middleX, middleY, spread) = middle()
        for (y in 0 until h) {
            val dy = (y + 0.5f) / h - middleY
            for (x in 0 until w) {
                val dx = (x + 0.5f) / w - middleX
                val i = 3 * (y * w + x)
                val l = smoothLab[i]
                val a = smoothLab[i + 1]
                val b = smoothLab[i + 2]
                val li = (l / L_STEP).toInt().coerceIn(0, L_BINS - 1)
                val ai = ((a + AB_RANGE) / AB_STEP).toInt().coerceIn(0, AB_BINS - 1)
                val bi = ((b + AB_RANGE) / AB_STEP).toInt().coerceIn(0, AB_BINS - 1)
                val bin = (li * AB_BINS + ai) * AB_BINS + bi
                val weight = exp(-(dx * dx + dy * dy) / (2f * spread * spread))
                weights[bin] += weight
                sums[3 * bin] += l * weight
                sums[3 * bin + 1] += a * weight
                sums[3 * bin + 2] += b * weight
                total += weight
            }
        }
        // The heaviest bins first, each kept unless its color is close to one kept already. A
        // dark board beside a black screen edge can sit in the bin next to it and still count.
        val seeds = ArrayList<FloatArray>()
        for (bin in weights.indices.sortedByDescending { weights[it] }) {
            if (weights[bin] < total * MIN_SEED_SHARE || seeds.size == MAX_SEEDS) break
            val color = recentre(FloatArray(3) { sums[3 * bin + it] / weights[bin] })
            if (seeds.none { distance(it, color[0], color[1], color[2]) < SEED_MERGE }) seeds += color
        }
        return seeds
    }

    /**
     * Moves [color] to the mean of the nearby colors in the photo, twice, so a seed sits in
     * the middle of a board's spread of shades rather than at the edge of one bin.
     */
    private fun recentre(color: FloatArray): FloatArray {
        val current = color.copyOf()
        repeat(RECENTRE_ROUNDS) {
            var weight = 0f
            val sum = FloatArray(3)
            for (y in 0 until h) {
                val dy = (y + 0.5f) / h - 0.5f
                for (x in 0 until w) {
                    val i = 3 * (y * w + x)
                    if (distance(current, lab[i], lab[i + 1], lab[i + 2]) > RECENTRE_RADIUS) continue
                    val dx = (x + 0.5f) / w - 0.5f
                    val near = exp(-(dx * dx + dy * dy) / (2f * CENTRE_SPREAD * CENTRE_SPREAD))
                    sum[0] += lab[i] * near
                    sum[1] += lab[i + 1] * near
                    sum[2] += lab[i + 2] * near
                    weight += near
                }
            }
            if (weight > 0f) for (k in 0..2) current[k] = sum[k] / weight
        }
        return current
    }

    /**
     * Where a board is most likely, as shares of the photo's width and height, and how far around
     * it to look: the middle of the photo, or the middle of the [guide] and about its size.
     */
    private fun middle(): Triple<Float, Float, Float> {
        val g = guide ?: return Triple(0.5f, 0.5f, CENTRE_SPREAD)
        val size = sqrt(quadArea(g) / (width.toFloat() * height))
        return Triple((g[0] + g[2] + g[4] + g[6]) / 4f / width, (g[1] + g[3] + g[5] + g[7]) / 4f / height, max(GUIDE_SPREAD * size, 0.05f))
    }

    /**
     * How much likelier [outline] is a board given the [guide]: the player framed the board in it,
     * so an outline inside the guide counts most, unless it fills too little of it. A board seen at
     * a slant fills only part of a square guide, so a part is enough.
     */
    private fun guided(outline: FloatArray): Float {
        val g = guide ?: return 1f
        val inside = shareInside(outline, g)
        val filled = min(1f, shareInside(g, outline) / GUIDE_FILL)
        return GUIDE_FLOOR + (1f - GUIDE_FLOOR) * inside * filled
    }

    /** The share of points spread over [a] that fall inside [b]. */
    private fun shareInside(a: FloatArray, b: FloatArray): Float {
        val map = Homography(a)
        var inside = 0
        for (i in 0 until OVERLAP_SAMPLES) for (j in 0 until OVERLAP_SAMPLES) {
            val u = (i + 0.5f) * 8f / OVERLAP_SAMPLES
            val v = (j + 0.5f) * 8f / OVERLAP_SAMPLES
            if (contains(b, map.x(u, v), map.y(u, v))) inside++
        }
        return inside / (OVERLAP_SAMPLES * OVERLAP_SAMPLES).toFloat()
    }

    /** Whether the convex outline [q] holds the point [x], [y]. */
    private fun contains(q: FloatArray, x: Float, y: Float): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val cross = (q[2 * j] - q[2 * i]) * (y - q[2 * i + 1]) - (q[2 * j + 1] - q[2 * i + 1]) * (x - q[2 * i])
            val s = if (cross > 0) 1 else -1
            if (sign != 0 && s != sign) return false
            sign = s
        }
        return true
    }

    /** Scores an outline found other than by its color, by the color its squares' corners share. */
    private fun scoreAnyColor(corners: FloatArray): Float? {
        if (!plausibleShape(corners)) return null
        val area = quadArea(corners) / (width.toFloat() * height)
        if (area < MIN_BOARD_SHARE || area > MAX_BOARD_SHARE) return null
        return shapeScore(corners, crossings(corners, cornerColor(corners), FINAL_TOLERANCE))
    }

    /** Color distance that cares less about brightness, so shade across a board stays one color. */
    private fun distance(seed: FloatArray, l: Float, a: Float, b: Float): Float {
        val dl = (l - seed[0]) * LIGHTNESS_WEIGHT
        val da = a - seed[1]
        val db = b - seed[2]
        return sqrt(dl * dl + da * da + db * db)
    }

    private fun mask(seed: FloatArray, tolerance: Float): BooleanArray =
        BooleanArray(w * h) { distance(seed, lab[3 * it], lab[3 * it + 1], lab[3 * it + 2]) < tolerance }

    /**
     * [mask] with gaps up to twice [radius] wide filled, such as grid lines, the edges of discs
     * that touch or the hinge of a folding board, and its edges then trimmed back.
     */
    private fun closed(mask: BooleanArray, radius: Int): BooleanArray = spread(spread(mask, radius, true), radius, false)

    /** Grows the set pixels of [mask] by a square of [radius] when [grow], or shrinks them when not. */
    private fun spread(mask: BooleanArray, radius: Int, grow: Boolean): BooleanArray {
        val across = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var hit = !grow
            for (xx in max(0, x - radius)..min(w - 1, x + radius)) if (mask[y * w + xx] == grow) { hit = grow; break }
            across[y * w + x] = hit
        }
        val result = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var hit = !grow
            for (yy in max(0, y - radius)..min(h - 1, y + radius)) if (across[yy * w + x] == grow) { hit = grow; break }
            result[y * w + x] = hit
        }
        return result
    }

    /** A four-sided outline, in full-size pixels, for each large patch in [mask]. */
    private fun outlines(mask: BooleanArray): List<FloatArray> {
        val labels = IntArray(w * h)
        val queue = IntArray(w * h)
        val sizes = ArrayList<Int>()
        for (start in 0 until w * h) {
            if (!mask[start] || labels[start] != 0) continue
            val label = sizes.size + 1
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = label
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                if (x > 0 && mask[p - 1] && labels[p - 1] == 0) { labels[p - 1] = label; queue[tail++] = p - 1 }
                if (x < w - 1 && mask[p + 1] && labels[p + 1] == 0) { labels[p + 1] = label; queue[tail++] = p + 1 }
                if (p >= w && mask[p - w] && labels[p - w] == 0) { labels[p - w] = label; queue[tail++] = p - w }
                if (p < w * (h - 1) && mask[p + w] && labels[p + w] == 0) { labels[p + w] = label; queue[tail++] = p + w }
            }
            sizes += tail
        }
        val minSize = (w * h * MIN_PATCH_SHARE).toInt()
        val outlines = ArrayList<FloatArray>()
        for (index in sizes.indices) {
            if (sizes[index] < minSize) continue
            val edge = edgePoints(labels, index + 1)
            val quad = largestQuad(hull(edge)) ?: continue
            outlines += clockwise(toFullSize(fitSides(quad, edge)))
        }
        return outlines
    }

    /** The left and right ends of each row of a patch, and the top and bottom of each column, on the pixel edges. */
    private fun edgePoints(labels: IntArray, label: Int): FloatArray {
        val points = ArrayList<Float>()
        for (y in 0 until h) {
            var first = -1
            var last = -1
            for (x in 0 until w) if (labels[y * w + x] == label) { if (first < 0) first = x; last = x }
            if (first >= 0) {
                points += first - 0.5f; points += y.toFloat()
                points += last + 0.5f; points += y.toFloat()
            }
        }
        for (x in 0 until w) {
            var first = -1
            var last = -1
            for (y in 0 until h) if (labels[y * w + x] == label) { if (first < 0) first = y; last = y }
            if (first >= 0) {
                points += x.toFloat(); points += first - 0.5f
                points += x.toFloat(); points += last + 0.5f
            }
        }
        return points.toFloatArray()
    }

    private fun toFullSize(quad: FloatArray): FloatArray = FloatArray(8) { (quad[it] + 0.5f) * scale - 0.5f }

    /** Scores an outline by how much it looks like a board, or returns null when it cannot be one. */
    private fun score(corners: FloatArray, seed: FloatArray, tolerance: Float): Float? {
        if (!plausibleShape(corners)) return null
        val area = quadArea(corners) / (width.toFloat() * height)
        // A patch filling the photo is more often the table or a wall than a board, but a screenshot
        // can be cut to the board itself, so it is kept, and ranked low by its corners on the edge.
        if (area < MIN_BOARD_SHARE || area > MAX_BOARD_SHARE) return null
        val crossings = crossings(corners, seed, tolerance)
        if (crossings < MIN_AGREEMENT) return null
        return shapeScore(corners, crossings)
    }

    /**
     * The color most of the 256 square corners inside [corners] share: the board's color, if it is
     * a board, even when discs cover nearly half the corners.
     */
    private fun cornerColor(corners: FloatArray): FloatArray {
        val homography = Homography(corners)
        val colors = Array(256) { FloatArray(3) }
        var n = 0
        for (rank in 0 until 8) for (file in 0 until 8) {
            for (corner in 0 until 4) {
                val u = file + if (corner == 1 || corner == 2) 1 - PATCH_INSET else PATCH_INSET
                val v = rank + if (corner >= 2) 1 - PATCH_INSET else PATCH_INSET
                workLab(homography.x(u, v), homography.y(u, v), colors[n++])
            }
        }
        var best = colors[0]
        var bestNear = -1
        for (a in colors) {
            val near = colors.count { b -> distance(a, b[0], b[1], b[2]) < FINAL_TOLERANCE }
            if (near > bestNear) {
                best = a
                bestNear = near
            }
        }
        val mean = FloatArray(3)
        for (b in colors) if (distance(best, b[0], b[1], b[2]) < FINAL_TOLERANCE) for (k in 0..2) mean[k] += b[k] / bestNear
        return mean
    }

    /**
     * The share of the 81 crossings of the grid inside [corners] where at least one of the square
     * corners beside it shows the [seed] color. A disc covers the corners of its own square nearest
     * it, and a thick one seen from the side leans over two of them, but a crossing has up to four.
     */
    private fun crossings(corners: FloatArray, seed: FloatArray, tolerance: Float): Float {
        val homography = Homography(corners)
        val color = FloatArray(3)
        var showing = 0
        for (row in 0..8) for (column in 0..8) {
            var shows = false
            for (dv in 0..1) for (du in 0..1) {
                val file = column - du
                val rank = row - dv
                if (shows || file !in 0 until 8 || rank !in 0 until 8) continue
                // The corner nearest the crossing of the square up and to the left of it, and so on.
                val u = column + if (du == 1) -PATCH_INSET else PATCH_INSET
                val v = row + if (dv == 1) -PATCH_INSET else PATCH_INSET
                workLab(homography.x(u, v), homography.y(u, v), color)
                if (distance(seed, color[0], color[1], color[2]) < tolerance * PATCH_TOLERANCE) shows = true
            }
            if (shows) showing++
        }
        return showing / 81f
    }

    /** The share of the 256 square corners inside [corners] that show the [seed] color. */
    private fun agreement(corners: FloatArray, seed: FloatArray, tolerance: Float): Float {
        val homography = Homography(corners)
        var matching = 0
        val color = FloatArray(3)
        for (rank in 0 until 8) for (file in 0 until 8) {
            for (corner in 0 until 4) {
                val u = file + if (corner == 1 || corner == 2) 1 - PATCH_INSET else PATCH_INSET
                val v = rank + if (corner >= 2) 1 - PATCH_INSET else PATCH_INSET
                workLab(homography.x(u, v), homography.y(u, v), color)
                if (distance(seed, color[0], color[1], color[2]) < tolerance * PATCH_TOLERANCE) matching++
            }
        }
        return matching / 256f
    }

    private fun plausibleShape(corners: FloatArray): Boolean {
        // The whole board has to be in the photo.
        val marginX = OUTSIDE * width
        val marginY = OUTSIDE * height
        for (i in 0 until 4) {
            if (corners[2 * i] < -marginX || corners[2 * i] > width - 1 + marginX) return false
            if (corners[2 * i + 1] < -marginY || corners[2 * i + 1] > height - 1 + marginY) return false
        }
        var sign = 0
        for (i in 0 until 4) {
            val ax = corners[2 * ((i + 1) % 4)] - corners[2 * i]
            val ay = corners[2 * ((i + 1) % 4) + 1] - corners[2 * i + 1]
            val bx = corners[2 * ((i + 2) % 4)] - corners[2 * ((i + 1) % 4)]
            val by = corners[2 * ((i + 2) % 4) + 1] - corners[2 * ((i + 1) % 4) + 1]
            val cross = ax * by - ay * bx
            val turn = if (cross > 0) 1 else -1
            if (sign != 0 && turn != sign) return false
            sign = turn
            val cosine = -(ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by))
            if (abs(cosine) > MAX_CORNER_COSINE) return false
        }
        val sides = FloatArray(4) { side(corners, it) }
        if (min(sides[0], sides[2]) * MAX_SIDE_RATIO < max(sides[0], sides[2])) return false
        if (min(sides[1], sides[3]) * MAX_SIDE_RATIO < max(sides[1], sides[3])) return false
        return min(sides[0] + sides[2], sides[1] + sides[3]) * MAX_ASPECT >= max(sides[0] + sides[2], sides[1] + sides[3])
    }

    private fun workLab(x: Float, y: Float, out: FloatArray) {
        val fx = ((x + 0.5f) / scale - 0.5f).coerceIn(0f, w - 1f)
        val fy = ((y + 0.5f) / scale - 0.5f).coerceIn(0f, h - 1f)
        val x0 = min(fx.toInt(), w - 2).coerceAtLeast(0)
        val y0 = min(fy.toInt(), h - 2).coerceAtLeast(0)
        val tx = fx - x0
        val ty = fy - y0
        for (k in 0..2) {
            val top = lab[3 * (y0 * w + x0) + k] * (1 - tx) + lab[3 * (y0 * w + x0 + 1) + k] * tx
            val bottom = lab[3 * ((y0 + 1) * w + x0) + k] * (1 - tx) + lab[3 * ((y0 + 1) * w + x0 + 1) + k] * tx
            out[k] = top * (1 - ty) + bottom * ty
        }
    }

    private fun lumaAt(x: Float, y: Float): Float {
        val fx = x.coerceIn(0f, width - 1f)
        val fy = y.coerceIn(0f, height - 1f)
        val x0 = min(fx.toInt(), width - 2)
        val y0 = min(fy.toInt(), height - 2)
        val tx = fx - x0
        val ty = fy - y0
        val i = y0 * width + x0
        val top = luma[i] * (1 - tx) + luma[i + 1] * tx
        val bottom = luma[i + width] * (1 - tx) + luma[i + width + 1] * tx
        return top * (1 - ty) + bottom * ty
    }

    /**
     * How strongly thin lines show along the seven inner grid lines each way, or, with an
     * [offset] of half a square, through the middle of the squares, where a board has none.
     */
    private fun gridContrast(corners: FloatArray, offset: Float): Float {
        val homography = Homography(corners)
        var sum = 0f
        var count = 0
        val lines = if (offset == 0f) 7 else 8
        for (k in 0 until lines) {
            val line = if (offset == 0f) k + 1f else k + offset
            for (cell in 0 until 8) {
                sum += pieceOfLine(homography, line, cell, true) + pieceOfLine(homography, line, cell, false)
                count += 2
            }
        }
        return sum / count
    }

    private val pieces = FloatArray(PIECE_POINTS.size)

    /**
     * How clearly line [k] shows beside square [cell], running down the board or across it: the
     * middle of seven measurements along it. A straight line shows at all seven, while the
     * curved rim of a disc or fruit slice that touches it shows at only two or three.
     */
    private fun pieceOfLine(homography: Homography, k: Float, cell: Int, down: Boolean): Float {
        for (i in PIECE_POINTS.indices) {
            val t = cell + PIECE_POINTS[i]
            pieces[i] = if (down) ridge(homography, k, t, LINE_SIDE, 0f) else ridge(homography, t, k, 0f, LINE_SIDE)
        }
        // Insertion sort of seven values, then the middle one.
        for (i in 1 until pieces.size) {
            val value = pieces[i]
            var j = i - 1
            while (j >= 0 && pieces[j] > value) { pieces[j + 1] = pieces[j]; j-- }
            pieces[j + 1] = value
        }
        return pieces[pieces.size / 2]
    }

    /**
     * How much the photo at [u], [v] stands out from a step of [du], [dv] either side of it, as a
     * thin line does: darker than both sides or lighter than both. The edge of a disc, darker on
     * one side only, does not count.
     */
    private fun ridge(homography: Homography, u: Float, v: Float, du: Float, dv: Float): Float {
        val middle = lumaAt(homography.x(u, v), homography.y(u, v))
        val before = lumaAt(homography.x(u - du, v - dv), homography.y(u - du, v - dv)) - middle
        val after = lumaAt(homography.x(u + du, v + dv), homography.y(u + du, v + dv)) - middle
        return when {
            before > 0f && after > 0f -> min(before, after)
            before < 0f && after < 0f -> min(-before, -after)
            else -> 0f
        }
    }

    /**
     * Moves the outline onto the grid lines. A board with a frame of its own color shows up as
     * a larger patch, so the grid is also looked for inset by up to most of a square; each try
     * finds the grid lines near where it puts them and fits the outline to where they cross.
     */
    private fun refine(start: FloatArray): FloatArray {
        val outer = Homography(start)
        var best = start
        var bestScore = 0f
        var bestContrast = 0f
        for (inset in INSETS) {
            var corners = inset(outer, inset)
            traced = 0
            for (reach in REACHES) corners = alignToLines(corners, reach) ?: break
            val contrast = gridContrast(corners, 0f)
            // More lines found counts first: a fit that missed a line may have locked onto a frame.
            val score = contrast * traced / 14f
            if (score > bestScore && plausibleShape(corners)) {
                best = corners
                bestScore = score
                bestContrast = contrast
            }
            // A whole, clear grid right inside the color outline needs no search for a frame.
            if (inset == 0f && traced == 14 && contrast > STRONG_GRID * gridContrast(corners, 0.5f)) break
        }
        val between = gridContrast(best, 0.5f)
        // Without visible lines the fit only follows noise, so the color outline stays.
        return if (bestContrast > between * MIN_GRID_RATIO && bestContrast > MIN_LINE_CONTRAST) best else start
    }

    /** How many of the 14 inner grid lines the latest fit to the lines found. */
    private var traced = 0

    private fun inset(outer: Homography, inset: Float): FloatArray {
        val far = 8f - inset
        return floatArrayOf(
            outer.x(inset, inset), outer.y(inset, inset),
            outer.x(far, inset), outer.y(far, inset),
            outer.x(far, far), outer.y(far, far),
            outer.x(inset, far), outer.y(inset, far),
        )
    }

    /**
     * Looks for each inner grid line within [reach] squares of where [corners] put it, fits a
     * straight line to what it finds, and fits new corners to where those lines cross. Returns
     * null when too few lines show.
     */
    private fun alignToLines(corners: FloatArray, reach: Float): FloatArray? {
        val homography = Homography(corners)
        val down = Array(8) { k -> if (k == 0) null else traceLine(homography, k, reach, true) }
        val across = Array(8) { k -> if (k == 0) null else traceLine(homography, k, reach, false) }
        traced = down.count { it != null } + across.count { it != null }
        val from = ArrayList<Float>()
        val to = ArrayList<Float>()
        for (k in 1..7) for (m in 1..7) {
            // Down line k is u = k + a + b v, across line m is v = m + c + d u.
            val (a, b) = down[k] ?: continue
            val (c, d) = across[m] ?: continue
            val det = 1f - b * d
            if (abs(det) < 0.5f) continue
            val u = (k + a + b * (m + c)) / det
            val v = m + c + d * u
            from += k.toFloat(); from += m.toFloat()
            to += u; to += v
        }
        if (from.size / 2 < MIN_CROSSINGS) return null
        val fit = fitHomography(from.toFloatArray(), to.toFloatArray()) ?: return null
        val result = FloatArray(8)
        val point = FloatArray(2)
        for (corner in 0 until 4) {
            fit.map(if (corner == 1 || corner == 2) 8f else 0f, if (corner >= 2) 8f else 0f, point)
            result[2 * corner] = homography.x(point[0], point[1])
            result[2 * corner + 1] = homography.y(point[0], point[1])
        }
        val cell = (side(corners, 0) + side(corners, 1) + side(corners, 2) + side(corners, 3)) / 32f
        val moved = (0 until 4).maxOf { hypot(result[2 * it] - corners[2 * it], result[2 * it + 1] - corners[2 * it + 1]) }
        return if (moved <= MAX_SHIFT * cell) result else null
    }

    /**
     * Finds grid line [k], running down the board or across it, within [reach] of where it
     * should be. Beside each square the few strongest line-like spots are kept; the rim of a
     * disc or slice can outshine a faint grid line there, but only the grid line runs straight
     * past nearly every square, so the straight line that most squares agree on wins. Returns
     * it as an offset and a slope against the other direction, or null when it does not show.
     */
    private fun traceLine(homography: Homography, k: Int, reach: Float, down: Boolean): FloatArray? {
        val steps = (2 * reach / TRACE_STEP).roundToInt()
        val profile = FloatArray(steps + 1)
        val offsets = Array(8) { FloatArray(MAX_PEAKS) }
        val strengths = Array(8) { FloatArray(MAX_PEAKS) }
        val counts = IntArray(8)
        for (cell in 0 until 8) {
            for (i in 0..steps) profile[i] = pieceOfLine(homography, k - reach + i * TRACE_STEP, cell, down)
            while (counts[cell] < MAX_PEAKS) {
                var best = -1
                for (i in 0..steps) if (profile[i] >= MIN_PEAK && (best < 0 || profile[i] > profile[best])) best = i
                if (best < 0) break
                // The middle of the crest around the peak, since a blurred line gives a flat top.
                val peak = profile[best]
                var from = best
                while (from > 0 && profile[from - 1] >= CREST * peak) from--
                var to = best
                while (to < steps && profile[to + 1] >= CREST * peak) to++
                var weight = 0f
                var sum = 0f
                for (i in from..to) { weight += profile[i]; sum += profile[i] * i }
                offsets[cell][counts[cell]] = -reach + sum / weight * TRACE_STEP
                strengths[cell][counts[cell]] = peak
                counts[cell]++
                for (i in max(0, from - SUPPRESS)..min(steps, to + SUPPRESS)) profile[i] = 0f
            }
        }
        var bestSupport = 0
        var bestStrength = 0f
        var bestA = 0f
        var bestB = 0f
        for (c1 in 0 until 8) for (p1 in 0 until counts[c1]) for (c2 in c1 until 8) for (p2 in 0 until counts[c2]) {
            if (c1 == c2 && p1 != p2) continue
            val slope = if (c1 == c2) 0f else (offsets[c2][p2] - offsets[c1][p1]) / (c2 - c1)
            if (abs(slope) > MAX_SLOPE) continue
            val a = offsets[c1][p1] - slope * (c1 + 0.5f)
            var support = 0
            var strength = 0f
            for (c in 0 until 8) {
                val expected = a + slope * (c + 0.5f)
                var here = 0f
                for (p in 0 until counts[c]) if (abs(offsets[c][p] - expected) <= AGREE) here = max(here, strengths[c][p])
                if (here > 0f) { support++; strength += here }
            }
            if (support > bestSupport || (support == bestSupport && strength > bestStrength)) {
                bestSupport = support
                bestStrength = strength
                bestA = a
                bestB = slope
            }
        }
        if (bestSupport < MIN_SEGMENTS) return null
        // A least-squares line through the agreeing spots, one per square.
        val xs = FloatArray(8)
        val ys = FloatArray(8)
        var n = 0
        for (c in 0 until 8) {
            val expected = bestA + bestB * (c + 0.5f)
            var closest = -1
            for (p in 0 until counts[c]) {
                val off = abs(offsets[c][p] - expected)
                if (off <= AGREE && (closest < 0 || off < abs(offsets[c][closest] - expected))) closest = p
            }
            if (closest >= 0) { xs[n] = c + 0.5f; ys[n] = offsets[c][closest]; n++ }
        }
        return straightLine(xs, ys, n) ?: floatArrayOf(bestA, bestB)
    }

    private companion object {
        /** The long side of the shrunken photo the board is first looked for in. */
        const val WORK_SIDE = 256
        const val MIN_WORK_SIDE = 24
        const val L_BINS = 8
        const val L_STEP = 12.5f
        const val AB_BINS = 20
        const val AB_STEP = 8f
        const val AB_RANGE = 80f
        const val CENTRE_SPREAD = 0.3f

        /** How far around the guide colors are taken from, in guide sizes. */
        const val GUIDE_SPREAD = 0.6f

        /** How much an outline far from the guide still counts, and the points per side spread over outlines to compare them. */
        const val GUIDE_FLOOR = 0.15f
        const val OVERLAP_SAMPLES = 12

        /** The share of the guide a board fills at least, even seen at a slant. */
        const val GUIDE_FILL = 0.3f

        /** How much more an outline counts when discs on a grid give it, or when it is the guide itself. */
        const val DISC_PRIOR = 2f
        const val PART_DISC_PRIOR = 0.5f

        /** How far, in squares, lines may move the corners that discs all over the board fix. */
        const val PINNED_SLACK = 0.12f

        /** The least grid a board fixed by its discs counts as showing, and what an outline elsewhere counts for then. */
        const val PINNED_GRID = 1f
        const val ELSEWHERE = 0.25f

        /** How many of the ways a board can lie around one grid of discs are tried. */
        const val DISC_PLACEMENTS = 2
        const val GUIDE_PRIOR = 0.5f
        const val MIN_SEED_SHARE = 0.006f
        const val SEED_MERGE = 8f
        const val MAX_SEEDS = 12
        const val RECENTRE_ROUNDS = 2
        const val RECENTRE_RADIUS = 10f
        const val LIGHTNESS_WEIGHT = 0.5f
        val TOLERANCES = floatArrayOf(9f, 13f, 18f, 24f)

        /** Half the widest gap in a patch of one color that is closed, in pixels of the shrunken photo. */
        val CLOSINGS = intArrayOf(1, 3)
        const val MIN_PATCH_SHARE = 0.01f
        const val MIN_BOARD_SHARE = 0.02f

        /** How far into a square, from its corner, the board color is checked: well clear of any disc. */
        const val PATCH_INSET = 0.13f
        const val PATCH_TOLERANCE = 1.3f
        const val MIN_AGREEMENT = 0.45f

        /** About 35 to 145 degrees at each corner. */
        const val MAX_CORNER_COSINE = 0.82f
        const val MAX_SIDE_RATIO = 3f

        /** How far either side of a grid line its surroundings are looked at, in squares. */
        const val LINE_SIDE = 0.07f

        /** Where the grid is looked for inside the color outline, in squares from its edge. */
        val INSETS = floatArrayOf(0f, -0.2f, 0.25f, 0.5f, 0.75f)

        /** How far from where a grid line should be it is looked for, on each pass, in squares. */
        val REACHES = floatArrayOf(0.3f, 0.12f, 0.05f)
        const val TRACE_STEP = 0.01f

        /** Where along a square's side a grid line is measured: clear of the crossing lines at either end. */
        val PIECE_POINTS = floatArrayOf(0.12f, 0.25f, 0.38f, 0.5f, 0.62f, 0.75f, 0.88f)
        const val MIN_PEAK = 0.8f
        const val MAX_PEAKS = 6
        const val CREST = 0.8f
        const val SUPPRESS = 3
        const val MAX_SLOPE = 0.06f
        const val AGREE = 0.025f
        /** Blurs to look for grid lines through, as shares of a square: light, then heavy. */
        val BLUR_SHARES = floatArrayOf(0.02f, 0.04f)
        const val MAX_BLUR = 5
        const val STRONG_GRID = 3f
        const val MAX_BOARD_SHARE = 1.05f
        const val MIN_SEGMENTS = 3
        const val MIN_CROSSINGS = 9
        const val MAX_SHIFT = 1f
        const val MIN_GRID_RATIO = 1.25f
        const val MIN_LINE_CONTRAST = 1f
        const val MIN_BETWEEN = 0.5f
        const val MAX_GRID_BONUS = 8f
        const val LINE_SHOWS = 2f
        const val OUTSIDE = 0.02f

        /**
         * How close to their median color the square corners must be in the final count, the
         * same for every outline and strict enough that a dark board's near-black surroundings differ.
         */
        const val FINAL_TOLERANCE = 12f

        /** A board seen from about 63 degrees off square on, from beside a player at a table, looks this much longer one way. */
        const val MAX_ASPECT = 2.2f
        const val MAX_REFINED = 7

        /** Corners this near the photo's edge, as a share of its size, sit on it. */
        const val ON_EDGE = 0.01f

        /** How much less likely an outline with two or more corners on the photo's edge is a board: more often it is the table. */
        const val EDGE_PENALTY = 0.4f
        const val CLEAR_LINES = 13
        const val CLEAR_AGREEMENT = 0.85f

        /** Outlines whose corners are all within this share of their side are one patch. */
        const val SAME_OUTLINE = 0.08f

        /** Outlines whose corners are all within this share of a square are the same board. */
        const val SAME_BOARD = 0.5f
    }
}

/** The least-squares line y = a + b x through the first [count] points, as a and b. */
private fun straightLine(xs: FloatArray, ys: FloatArray, count: Int): FloatArray? {
    var sx = 0.0
    var sy = 0.0
    var sxx = 0.0
    var sxy = 0.0
    for (i in 0 until count) {
        sx += xs[i]; sy += ys[i]; sxx += xs[i].toDouble() * xs[i]; sxy += xs[i].toDouble() * ys[i]
    }
    val den = count * sxx - sx * sx
    if (den < 1e-9) return null
    val b = (count * sxy - sx * sy) / den
    val a = (sy - b * sx) / count
    return floatArrayOf(a.toFloat(), b.toFloat())
}

/** A perspective map between two planes, both in board coordinates. */
internal class PlaneMap(private val m: DoubleArray) {
    fun map(x: Float, y: Float, out: FloatArray) {
        val cx = x - CENTRE
        val cy = y - CENTRE
        val w = m[6] * cx + m[7] * cy + 1.0
        out[0] = ((m[0] * cx + m[1] * cy + m[2]) / w + CENTRE).toFloat()
        out[1] = ((m[3] * cx + m[4] * cy + m[5]) / w + CENTRE).toFloat()
    }

    companion object {
        /** Coordinates are taken from the middle of the board, which keeps the fit well conditioned. */
        const val CENTRE = 4.0
    }
}

/** The least-squares perspective map taking each point of [from] to the matching point of [to], as x and y pairs. */
internal fun fitHomography(from: FloatArray, to: FloatArray): PlaneMap? {
    val normal = Array(8) { DoubleArray(9) }
    val row = DoubleArray(9)
    for (i in 0 until from.size / 2) {
        val x = from[2 * i] - PlaneMap.CENTRE
        val y = from[2 * i + 1] - PlaneMap.CENTRE
        val tx = to[2 * i] - PlaneMap.CENTRE
        val ty = to[2 * i + 1] - PlaneMap.CENTRE
        for (axis in 0..1) {
            row.fill(0.0)
            val target = if (axis == 0) tx else ty
            row[3 * axis] = x
            row[3 * axis + 1] = y
            row[3 * axis + 2] = 1.0
            row[6] = -x * target
            row[7] = -y * target
            row[8] = target
            for (r in 0 until 8) for (c in 0 until 9) normal[r][c] += row[r] * row[c]
        }
    }
    // Gaussian elimination with partial pivoting on the 8 normal equations.
    for (col in 0 until 8) {
        val pivot = (col until 8).maxBy { abs(normal[it][col]) }
        if (abs(normal[pivot][col]) < 1e-12) return null
        val swap = normal[col]
        normal[col] = normal[pivot]
        normal[pivot] = swap
        for (r in 0 until 8) {
            if (r == col) continue
            val factor = normal[r][col] / normal[col][col]
            if (factor == 0.0) continue
            for (c in col until 9) normal[r][c] -= factor * normal[col][c]
        }
    }
    return PlaneMap(DoubleArray(8) { normal[it][8] / normal[it][it] })
}

private fun side(corners: FloatArray, index: Int): Float {
    val next = (index + 1) % 4
    return hypot(corners[2 * next] - corners[2 * index], corners[2 * next + 1] - corners[2 * index + 1])
}

private fun quadArea(corners: FloatArray): Float {
    var sum = 0f
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        sum += corners[2 * i] * corners[2 * j + 1] - corners[2 * j] * corners[2 * i + 1]
    }
    return abs(sum) / 2f
}

/** The convex hull of x and y pairs, anticlockwise on screen, by the monotone chain. */
internal fun hull(points: FloatArray): FloatArray {
    val n = points.size / 2
    if (n < 3) return points
    val order = (0 until n).sortedWith(compareBy<Int>({ points[2 * it] }, { points[2 * it + 1] }))
    val chain = IntArray(2 * n)
    var k = 0
    fun cross(o: Int, a: Int, b: Int): Float =
        (points[2 * a] - points[2 * o]) * (points[2 * b + 1] - points[2 * o + 1]) -
            (points[2 * a + 1] - points[2 * o + 1]) * (points[2 * b] - points[2 * o])
    for (i in order) {
        while (k >= 2 && cross(chain[k - 2], chain[k - 1], i) <= 0f) k--
        chain[k++] = i
    }
    val lower = k + 1
    for (index in order.indices.reversed().drop(1)) {
        val i = order[index]
        while (k >= lower && cross(chain[k - 2], chain[k - 1], i) <= 0f) k--
        chain[k++] = i
    }
    val size = k - 1
    return FloatArray(2 * size) { points[2 * chain[it / 2] + it % 2] }
}

/** The largest four-sided shape with its corners on [hull], or null when the hull is too small. */
internal fun largestQuad(hull: FloatArray): FloatArray? {
    val n = hull.size / 2
    if (n < 4) return null
    fun x(i: Int) = hull[2 * (i % n)]
    fun y(i: Int) = hull[2 * (i % n) + 1]
    fun triangle(a: Int, b: Int, c: Int): Float = abs((x(b) - x(a)) * (y(c) - y(a)) - (y(b) - y(a)) * (x(c) - x(a))) / 2f
    var best = -1f
    var choice = IntArray(4)
    for (i in 0 until n) {
        var k = i + 1
        var l = i + 3
        for (j in i + 2 until i + n - 1) {
            if (k >= j) k = j - 1
            while (k + 1 < j && triangle(i, k + 1, j) >= triangle(i, k, j)) k++
            if (l <= j) l = j + 1
            while (l + 1 < i + n && triangle(j, l + 1, i) >= triangle(j, l, i)) l++
            val area = triangle(i, k, j) + triangle(j, l, i)
            if (area > best) {
                best = area
                choice = intArrayOf(i, k, j, l)
            }
        }
    }
    if (best <= 0f) return null
    return FloatArray(8) { if (it % 2 == 0) x(choice[it / 2]) else y(choice[it / 2]) }
}

/**
 * Fits a straight line to the patch's edge along each side of [quad], away from the corners,
 * and meets the lines at new corners, so a rounded or cut-off corner does not pull it in.
 */
internal fun fitSides(quad: FloatArray, edge: FloatArray): FloatArray {
    val lines = Array(4) { side ->
        val ax = quad[2 * side]
        val ay = quad[2 * side + 1]
        val bx = quad[2 * ((side + 1) % 4)]
        val by = quad[2 * ((side + 1) % 4) + 1]
        var line = floatArrayOf(ax, ay, bx - ax, by - ay)
        val length = hypot(bx - ax, by - ay)
        var tolerance = max(1.5f, 0.04f * length)
        repeat(2) {
            line = fitLine(edge, line, length, tolerance) ?: line
            tolerance = max(1f, 0.015f * length)
        }
        line
    }
    val result = quad.copyOf()
    for (corner in 0 until 4) {
        val before = lines[(corner + 3) % 4]
        val after = lines[corner]
        val point = intersect(before, after) ?: continue
        val limit = 0.15f * min(hypot(before[2], before[3]), hypot(after[2], after[3]))
        if (hypot(point[0] - quad[2 * corner], point[1] - quad[2 * corner + 1]) <= limit) {
            result[2 * corner] = point[0]
            result[2 * corner + 1] = point[1]
        }
    }
    return result
}

/** A least-squares line through the edge points near [line], as a point and a direction. */
private fun fitLine(edge: FloatArray, line: FloatArray, length: Float, tolerance: Float): FloatArray? {
    val norm = hypot(line[2], line[3])
    val dx = line[2] / norm
    val dy = line[3] / norm
    var count = 0
    var sx = 0.0
    var sy = 0.0
    var sxx = 0.0
    var syy = 0.0
    var sxy = 0.0
    for (i in 0 until edge.size / 2) {
        val px = edge[2 * i] - line[0]
        val py = edge[2 * i + 1] - line[1]
        val along = px * dx + py * dy
        val across = -px * dy + py * dx
        if (along < 0.1f * length || along > 0.9f * length || abs(across) > tolerance) continue
        val x = edge[2 * i].toDouble()
        val y = edge[2 * i + 1].toDouble()
        count++
        sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y
    }
    if (count < 6) return null
    val mx = sx / count
    val my = sy / count
    val cxx = sxx / count - mx * mx
    val cyy = syy / count - my * my
    val cxy = sxy / count - mx * my
    // The direction of most spread, from the 2 by 2 covariance.
    val angle = 0.5 * kotlin.math.atan2(2 * cxy, cxx - cyy)
    var ux = kotlin.math.cos(angle).toFloat()
    var uy = kotlin.math.sin(angle).toFloat()
    if (ux * dx + uy * dy < 0) { ux = -ux; uy = -uy }
    // Keep the original start, moved onto the fitted line, so the side's length still applies.
    val ox = line[0] - mx.toFloat()
    val oy = line[1] - my.toFloat()
    val t = ox * ux + oy * uy
    return floatArrayOf(mx.toFloat() + t * ux, my.toFloat() + t * uy, ux * length, uy * length)
}

private fun intersect(a: FloatArray, b: FloatArray): FloatArray? {
    val den = a[2] * b[3] - a[3] * b[2]
    if (abs(den) < 1e-6f * hypot(a[2], a[3]) * hypot(b[2], b[3])) return null
    val t = ((b[0] - a[0]) * b[3] - (b[1] - a[1]) * b[2]) / den
    return floatArrayOf(a[0] + t * a[2], a[1] + t * a[3])
}

/** Puts the corners in reading order: top left first, then clockwise on screen. */
internal fun clockwise(corners: FloatArray): FloatArray {
    var sum = 0f
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        sum += corners[2 * i] * corners[2 * j + 1] - corners[2 * j] * corners[2 * i + 1]
    }
    val order = if (sum > 0) intArrayOf(0, 1, 2, 3) else intArrayOf(0, 3, 2, 1)
    val first = order.indices.minBy { corners[2 * order[it]] + corners[2 * order[it] + 1] }
    return FloatArray(8) {
        val corner = order[(first + it / 2) % 4]
        corners[2 * corner + it % 2]
    }
}
