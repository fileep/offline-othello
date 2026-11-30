package app.offlineothello.vision

import boofcv.alg.filter.binary.BinaryImageOps
import boofcv.factory.filter.binary.FactoryThresholdBinary
import boofcv.factory.shape.ConfigEllipseDetector
import boofcv.factory.shape.FactoryShapeDetector
import boofcv.struct.ConfigLength
import boofcv.struct.image.GrayU8
import georegression.struct.curve.EllipseRotated_F64
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds a board from its discs, the way programs that read Go boards from photos find the stones:
 * round shapes, found with BoofCV's ellipse detector, that sit on a regular grid. A crowded board
 * hides its grid lines and breaks up its color, but then its discs alone mark out the grid, and
 * the light ones and dark ones do so alike whatever their colors.
 */
internal object DiscLattice {

    /** A disc found: its middle and its radius, in photo pixels. */
    private class Disc(val x: Double, val y: Double, val radius: Double)

    /**
     * For each grid of discs found in [brightness], a photo [width] by [height], the outlines in
     * photo pixels of the boards it could be: one for each way an eight by eight board can lie
     * around discs that leave some of its edge rows or columns empty.
     */
    fun find(brightness: FloatArray, width: Int, height: Int): List<List<FloatArray>> {
        val left = detect(brightness, width, height).toMutableList()
        val found = ArrayList<List<FloatArray>>()
        // Light gaps between touching discs can make a grid of their own, so a few grids are tried.
        repeat(MAX_LATTICES) {
            if (left.size < MIN_DISCS) return found
            val lattice = latticeOf(left) ?: return found
            left.removeAll(lattice.used.toSet())
            if (lattice.discs.isNotEmpty()) found += outlines(lattice)
        }
        return found
    }

    /** The round shapes in the photo, dark ones on lighter ground and light ones on darker. */
    private fun detect(brightness: FloatArray, width: Int, height: Int): List<Disc> {
        val scale = max(1, ceil(max(width, height) / WORK_SIDE.toDouble()).toInt())
        val w = width / scale
        val h = height / scale
        val gray = GrayU8(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            for (yy in y * scale until (y + 1) * scale) for (xx in x * scale until (x + 1) * scale) sum += brightness[yy * width + xx]
            gray.data[gray.startIndex + y * gray.stride + x] = (sum / (scale * scale)).toInt().coerceIn(0, 255).toByte()
        }
        val config = ConfigEllipseDetector().apply {
            minimumContour = ConfigLength.fixed(MIN_CONTOUR)
            maxMajorToMinorRatio = MAX_ELONGATION
            minimumEdgeIntensity = MIN_EDGE
            processInternal = false
        }
        val detector = FactoryShapeDetector.ellipse(config, GrayU8::class.java)
        val binary = GrayU8(w, h)
        val eroded = GrayU8(w, h)
        val discs = ArrayList<Disc>()
        for (dark in booleanArrayOf(true, false)) {
            FactoryThresholdBinary.localMean(ConfigLength.fixed(max(4.0, max(w, h) * THRESHOLD_REACH)), THRESHOLD_SCALE, dark, GrayU8::class.java)
                .process(gray, binary)
            // Discs that touch make one shape; thinning the shapes a little parts them.
            for (erosion in 0..ERODE) {
                detector.process(gray, if (erosion == 0) binary else BinaryImageOps.erode8(binary, erosion, eroded))
                for (e: EllipseRotated_F64 in detector.getFoundEllipses(ArrayList())) {
                    val disc = Disc((e.center.x + 0.5) * scale - 0.5, (e.center.y + 0.5) * scale - 0.5, sqrt(e.a * e.b) * scale)
                    if (discs.none { hypot(it.x - disc.x, it.y - disc.y) < SAME_DISC * min(it.radius, disc.radius) }) discs += disc
                }
            }
        }
        return discs
    }

    /**
     * Discs placed on a grid: each one's column and row, from a disc in the middle of the grid, or
     * none when they do not make a board; and all the discs the grid took in, to look past next.
     */
    private class Lattice(val columns: IntArray, val rows: IntArray, val discs: List<Disc>, val used: Collection<Disc>)

    /**
     * The largest set of like-sized discs that a square grid steps between, found by starting at
     * a disc with like-sized neighbours a square away along both of the grid's directions and
     * stepping out from it.
     */
    private fun latticeOf(discs: List<Disc>): Lattice? {
        fun alike(a: Disc, b: Disc) = b.radius in a.radius * (1 - SIZE_SPREAD)..a.radius * (1 + SIZE_SPREAD)
        fun neighbours(a: Disc) = discs.filter { b ->
            b !== a && alike(a, b) && hypot(b.x - a.x, b.y - a.y) in a.radius * MIN_STEP..a.radius * MAX_STEP
        }
        val around = discs.associateWith { neighbours(it) }
        // The grid's directions are the commonest ways from a disc to its nearest like neighbour.
        // A disc's nearest neighbour can be a diagonal one where discs are missing, and a grid
        // stepped out along diagonals would hold only every other square and lie turned.
        val ways = around.mapNotNull { (a, near) -> near.minByOrNull { hypot(it.x - a.x, it.y - a.y) }?.let { angleOf(it.x - a.x, it.y - a.y) } }
        if (ways.size < 2) return null
        val one = commonest(ways, 0.0, Math.PI) ?: return null
        val two = commonest(ways, one + Math.PI / 2 - ACROSS_REACH, one + Math.PI / 2 + ACROSS_REACH) ?: return null
        fun along(a: Disc, way: Double) = around.getValue(a)
            .filter { turn(angleOf(it.x - a.x, it.y - a.y), way) < WAY_REACH }
            .minByOrNull { hypot(it.x - a.x, it.y - a.y) }
        // The seed is a disc of the usual size, a square from its neighbours both ways: an odd
        // disc, such as a marked one, can sit off the grid, and a larger one reaches further.
        val typical = around.filterValues { it.size >= 2 }.keys.map { it.radius }.sorted().let { if (it.isEmpty()) return null else it[it.size / 2] }
        val seed = discs.filter { d ->
            if (d.radius !in typical * (1 - SEED_SPREAD)..typical * (1 + SEED_SPREAD)) return@filter false
            val a = along(d, one) ?: return@filter false
            val b = along(d, two) ?: return@filter false
            val ratio = hypot(a.x - d.x, a.y - d.y) / hypot(b.x - d.x, b.y - d.y)
            ratio in 1 / SAME_STEP..SAME_STEP
        }.maxByOrNull { around.getValue(it).size } ?: return null
        val first = along(seed, one)!!
        val across = along(seed, two)!!
        val ux = first.x - seed.x
        val uy = first.y - seed.y
        val vx = across.x - seed.x
        val vy = across.y - seed.y

        // Each disc's place on the grid, grown out from the seed: discs near it are placed by its
        // two steps, a perspective map is fitted to the discs placed, and every disc that map puts
        // close to a grid place is placed in turn, so the map follows the board's perspective as
        // it grows. Placing discs one step at a time instead goes wrong after a gap.
        val step = (hypot(ux, uy) + hypot(vx, vy)) / 2
        val det = ux * vy - uy * vx
        if (abs(det) < 1e-6) return null
        val candidates = discs.filter { alike(seed, it) }
        var column = HashMap<Disc, Int>()
        var row = HashMap<Disc, Int>()
        for (d in candidates) {
            val dx = d.x - seed.x
            val dy = d.y - seed.y
            if (hypot(dx, dy) > FIRST_REACH * step) continue
            val c = (dx * vy - dy * vx) / det
            val r = (ux * dy - uy * dx) / det
            if (abs(c - Math.round(c)) < PLACE_SLACK && abs(r - Math.round(r)) < PLACE_SLACK) {
                column[d] = Math.round(c).toInt()
                row[d] = Math.round(r).toInt()
            }
        }
        val point = FloatArray(2)
        repeat(GROW_ROUNDS) {
            if (column.size < MIN_FIT) return Lattice(IntArray(0), IntArray(0), emptyList(), listOf(seed))
            val placed = column.keys.toList()
            // From photo pixels, in steps from the seed, to grid places.
            val from = FloatArray(2 * placed.size) { i ->
                val d = placed[i / 2]
                (if (i % 2 == 0) (d.x - seed.x) / step else (d.y - seed.y) / step).toFloat() + PlaneMap.CENTRE.toFloat()
            }
            val to = FloatArray(2 * placed.size) { i ->
                (if (i % 2 == 0) column.getValue(placed[i / 2]) else row.getValue(placed[i / 2])).toFloat() + PlaneMap.CENTRE.toFloat()
            }
            val map = fitHomography(from, to) ?: return Lattice(IntArray(0), IntArray(0), emptyList(), listOf(seed))
            // The disc nearest its grid place keeps it, one disc to a place.
            val best = HashMap<Pair<Int, Int>, Pair<Disc, Double>>()
            for (d in candidates) {
                map.map(((d.x - seed.x) / step).toFloat() + PlaneMap.CENTRE.toFloat(), ((d.y - seed.y) / step).toFloat() + PlaneMap.CENTRE.toFloat(), point)
                val c = point[0] - PlaneMap.CENTRE
                val r = point[1] - PlaneMap.CENTRE
                val off = hypot(c - Math.round(c), r - Math.round(r))
                if (off >= PLACE_SLACK || abs(c) > GRID_REACH || abs(r) > GRID_REACH) continue
                val place = Math.round(c).toInt() to Math.round(r).toInt()
                if (best[place]?.let { it.second <= off } == true) continue
                best[place] = d to off
            }
            val nextColumn = HashMap<Disc, Int>()
            val nextRow = HashMap<Disc, Int>()
            for ((place, found) in best) {
                nextColumn[found.first] = place.first
                nextRow[found.first] = place.second
            }
            val settled = nextColumn == column && nextRow == row
            column = nextColumn
            row = nextRow
            if (settled) return@repeat
        }
        if (column.size < MIN_DISCS) return Lattice(IntArray(0), IntArray(0), emptyList(), column.keys)
        val used = column.keys.toList()
        // Stepping from like disc to like disc can drift onto smaller round marks, such as the
        // letters of the coordinates beside a board, so the grid keeps only discs near its usual size.
        val usual = used.map { it.radius }.sorted()[used.size / 2]
        val sized = used.filter { it.radius in usual * (1 - SIZE_SPREAD)..usual * (1 + SIZE_SPREAD) }
        if (sized.size < MIN_DISCS) return Lattice(IntArray(0), IntArray(0), emptyList(), used)
        // A board is eight squares across. A grid that reaches further has stepped onto another
        // board beside it, so the eight columns and eight rows holding the most discs are the board.
        val left = window(sized.map { column.getValue(it) })
        val top = window(sized.map { row.getValue(it) })
        val placed = sized.filter { column.getValue(it) in left until left + 8 && row.getValue(it) in top until top + 8 }
        if (placed.size < MIN_DISCS) return Lattice(IntArray(0), IntArray(0), emptyList(), used)
        val columns = IntArray(placed.size) { column.getValue(placed[it]) }
        val rows = IntArray(placed.size) { row.getValue(placed[it]) }
        val narrow = columns.max() - columns.min() < MIN_SPAN || rows.max() - rows.min() < MIN_SPAN
        if (narrow) return Lattice(IntArray(0), IntArray(0), emptyList(), used)
        return Lattice(columns, rows, placed, used)
    }

    /** The direction of a step, as an angle from 0 up to a half turn, since a step back is the same way. */
    private fun angleOf(x: Double, y: Double): Double {
        val angle = atan2(y, x)
        return if (angle < 0) angle + Math.PI else if (angle >= Math.PI) angle - Math.PI else angle
    }

    /** How far apart two directions are, from 0 up to a quarter turn. */
    private fun turn(a: Double, b: Double): Double {
        val d = abs(a - b) % Math.PI
        return min(d, Math.PI - d)
    }

    /**
     * The direction between [from] and [to] (taken round the half turn) that most of [ways] lie
     * within [WAY_REACH] of, as the mean of those, or null when none lie there.
     */
    private fun commonest(ways: List<Double>, from: Double, to: Double): Double? {
        var best: Double? = null
        var bestCount = 0
        var probe = from
        while (probe < to) {
            val near = ways.filter { turn(it, probe) < WAY_REACH }
            if (near.size > bestCount) {
                bestCount = near.size
                // The mean of directions near the probe, measured from it so the half turn does not split them.
                val offset = near.sumOf { w -> var d = (w - probe) % Math.PI; if (d > Math.PI / 2) d -= Math.PI; if (d < -Math.PI / 2) d += Math.PI; d } / near.size
                best = angleOf(cos(probe + offset), sin(probe + offset))
            }
            probe += WAY_PROBE
        }
        return best
    }

    /** The first of the eight places in a row that hold the most of [places]. */
    private fun window(places: List<Int>): Int {
        val first = places.min()
        return (first..maxOf(first, places.max() - 7)).maxBy { start -> places.count { it in start until start + 8 } }
    }

    /**
     * The board's corners for each way an eight by eight board can lie around the grid of discs,
     * through the perspective map from grid places to photo pixels that fits the discs best.
     */
    private fun outlines(lattice: Lattice): List<FloatArray> {
        var keep = lattice.discs.indices.toList()
        // Fitted around the middle of the discs, scaled to about a square, which keeps the fit well conditioned.
        val cx = lattice.discs.sumOf { it.x } / lattice.discs.size
        val cy = lattice.discs.sumOf { it.y } / lattice.discs.size
        val unit = lattice.discs.sumOf { it.radius } / lattice.discs.size * UNIT_RADII
        val point = FloatArray(2)
        fun fit(chosen: List<Int>): PlaneMap? {
            val from = FloatArray(2 * chosen.size) { if (it % 2 == 0) lattice.columns[chosen[it / 2]].toFloat() else lattice.rows[chosen[it / 2]].toFloat() }
            val to = FloatArray(2 * chosen.size) { i ->
                val d = lattice.discs[chosen[i / 2]]
                (if (i % 2 == 0) (d.x - cx) / unit else (d.y - cy) / unit).toFloat() + PlaneMap.CENTRE.toFloat()
            }
            return fitHomography(from, to)
        }
        // A disc far from where the grid fitted to all of them puts it was stepped to by a wrong
        // path, as through a gap; the grid is fitted again without such discs.
        var map = fit(keep) ?: return emptyList()
        repeat(PRUNE_ROUNDS) {
            val near = keep.filter { i ->
                map.map(lattice.columns[i].toFloat(), lattice.rows[i].toFloat(), point)
                val d = lattice.discs[i]
                hypot(point[0] - PlaneMap.CENTRE - (d.x - cx) / unit, point[1] - PlaneMap.CENTRE - (d.y - cy) / unit) < MISPLACED
            }
            if (near.size == keep.size) return@repeat
            if (near.size < MIN_DISCS) return emptyList()
            keep = near
            map = fit(keep) ?: return emptyList()
        }
        val c0 = keep.minOf { lattice.columns[it] }
        val r0 = keep.minOf { lattice.rows[it] }
        val spanColumns = keep.maxOf { lattice.columns[it] } - c0
        val spanRows = keep.maxOf { lattice.rows[it] } - r0
        if (spanColumns < MIN_SPAN || spanRows < MIN_SPAN) return emptyList()
        val outlines = ArrayList<FloatArray>()
        for (left in 0..7 - spanColumns) for (top in 0..7 - spanRows) {
            // The grid place of the board's top left corner, half a square before its first disc.
            val u0 = c0 - left - 0.5f
            val v0 = r0 - top - 0.5f
            val corners = FloatArray(8)
            for (corner in 0 until 4) {
                map.map(u0 + if (corner == 1 || corner == 2) 8f else 0f, v0 + if (corner >= 2) 8f else 0f, point)
                corners[2 * corner] = ((point[0] - PlaneMap.CENTRE) * unit + cx).toFloat()
                corners[2 * corner + 1] = ((point[1] - PlaneMap.CENTRE) * unit + cy).toFloat()
            }
            outlines += clockwise(corners)
        }
        return outlines
    }

    /** The long side of the copy discs are looked for in: enough for discs a hundredth of the photo across. */
    private const val WORK_SIDE = 500
    private const val MIN_CONTOUR = 12.0
    private const val MAX_ELONGATION = 3.0
    private const val MIN_EDGE = 8.0

    /** The local threshold's reach, as a share of the copy's long side, and how far below or above the local mean counts. */
    private const val THRESHOLD_REACH = 0.04
    private const val THRESHOLD_SCALE = 0.95

    /** The fewest discs on a grid that count as a board, and the fewest columns and rows they span beyond the first. */
    private const val MIN_DISCS = 10
    private const val MIN_SPAN = 4

    /** Discs alike in size are within this share of each other's radius. */
    private const val SIZE_SPREAD = 0.35

    /** A neighbour a square away is this many radii away: a disc fills about 0.8 of its square. */
    private const val MIN_STEP = 1.8
    private const val MAX_STEP = 4.5

    /**
     * A step lies along a grid direction within this angle, which leaves room for perspective;
     * the second direction is within [ACROSS_REACH] of square to the first; directions are
     * tried this far apart.
     */
    private const val WAY_REACH = 0.3
    private const val ACROSS_REACH = 0.5
    private const val WAY_PROBE = 0.05

    /**
     * The first discs placed lie within this many steps of the seed; a disc is placed when the
     * grid puts it within this share of a step of a grid place; the grid reaches this many steps
     * from the seed at most, takes this many rounds of growing, and needs this many discs placed
     * to fit its perspective.
     */
    private const val FIRST_REACH = 2.6

    /** A seed is within this share of the usual disc size, and its two steps within this ratio of each other. */
    private const val SEED_SPREAD = 0.2
    private const val SAME_STEP = 1.3
    private const val PLACE_SLACK = 0.3
    private const val GRID_REACH = 10.0
    private const val GROW_ROUNDS = 8
    private const val MIN_FIT = 6

    /** About a square, in disc radii, for scaling the fit. */
    private const val UNIT_RADII = 2.4

    /** A disc this many squares from where the fitted grid puts it is dropped, in up to this many rounds of fitting. */
    private const val MISPLACED = 0.35
    private const val PRUNE_ROUNDS = 2

    /** How many times shapes are thinned by a pixel to part touching discs, and how many grids are tried. */
    private const val ERODE = 2
    private const val MAX_LATTICES = 3

    /** Discs found twice are this share of a radius apart at most. */
    private const val SAME_DISC = 0.5

}
