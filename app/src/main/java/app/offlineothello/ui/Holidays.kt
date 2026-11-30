package app.offlineothello.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.isSpecified
import app.offlineothello.game.Disc
import java.time.LocalDate
import java.time.Month
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Days that decorate the flat discs, in calendar order. [holidayOn] settles the days two share. */
enum class Holiday(val label: String, val greeting: String) {
    NEW_YEAR("New Year", "Happy New Year!"),
    LUNAR_NEW_YEAR("Lunar New Year", "Happy Lunar New Year!"),
    VALENTINES("Valentine's Day", "Happy Valentine's Day!"),
    PI_DAY("Pi Day", "Happy Pi Day!"),
    ST_PATRICKS("St Patrick's Day", "Happy St Patrick's Day!"),
    EID_AL_FITR("Eid al-Fitr", "Eid Mubarak!"),
    EASTER("Easter", "Happy Easter!"),
    EARTH_DAY("Earth Day", "Happy Earth Day!"),
    HALLOWEEN("Halloween", "Happy Halloween!"),
    DAY_OF_THE_DEAD("Day of the Dead", "Feliz Día de Muertos!"),
    DIWALI("Diwali", "Happy Diwali!"),
    HANUKKAH("Hanukkah", "Happy Hanukkah!"),
    CHRISTMAS("Christmas", "Merry Christmas!"),

    /** The rest of December, with plain snowflakes. */
    WINTER("Winter", "Let it snow!"),
}

/** Today's holiday, or null when there is none or holiday discs are switched off. */
val LocalHoliday = compositionLocalOf<Holiday?> { null }

/** The holiday [date] falls in, or null. Where two overlap, the more specific one wins. */
fun holidayOn(date: LocalDate): Holiday? = BY_PRIORITY.firstOrNull { it.covers(date) }

/**
 * Most specific first: the short fixed-date days beat the longer festivals, Easter beats Earth Day,
 * Diwali's main day beats the Day of the Dead, and anything beats plain December snow.
 */
private val BY_PRIORITY = listOf(
    Holiday.NEW_YEAR,
    Holiday.CHRISTMAS,
    Holiday.VALENTINES,
    Holiday.PI_DAY,
    Holiday.ST_PATRICKS,
    Holiday.HALLOWEEN,
    Holiday.EASTER,
    Holiday.EARTH_DAY,
    Holiday.DIWALI,
    Holiday.EID_AL_FITR,
    Holiday.LUNAR_NEW_YEAR,
    Holiday.DAY_OF_THE_DEAD,
    Holiday.HANUKKAH,
    Holiday.WINTER,
)

private fun Holiday.covers(date: LocalDate): Boolean = when (this) {
    Holiday.NEW_YEAR -> date.isDay(Month.DECEMBER, 31) || date.isDay(Month.JANUARY, 1)
    // The first three days, the usual public holiday.
    Holiday.LUNAR_NEW_YEAR -> LUNAR_NEW_YEARS.anyAround(date, before = 0, after = 2)
    Holiday.VALENTINES -> date.isDay(Month.FEBRUARY, 14)
    Holiday.PI_DAY -> date.isDay(Month.MARCH, 14)
    Holiday.ST_PATRICKS -> date.isDay(Month.MARCH, 17)
    Holiday.EID_AL_FITR -> EID_AL_FITR_DAYS.anyAround(date, before = 0, after = 2)
    // Good Friday to Easter Monday.
    Holiday.EASTER -> listOf(easterSunday(date.year)).anyAround(date, before = 2, after = 1)
    Holiday.EARTH_DAY -> date.isDay(Month.APRIL, 22)
    Holiday.HALLOWEEN -> date.isDay(Month.OCTOBER, 31)
    Holiday.DAY_OF_THE_DEAD -> date.month == Month.NOVEMBER && date.dayOfMonth <= 2
    Holiday.DIWALI -> DIWALI_DAYS.anyAround(date, before = 1, after = 1)
    // From the evening of the first candle to the eighth day.
    Holiday.HANUKKAH -> HANUKKAH_FIRST_CANDLES.anyAround(date, before = 0, after = 8)
    Holiday.CHRISTMAS -> date.month == Month.DECEMBER && date.dayOfMonth in 24..26
    Holiday.WINTER -> date.month == Month.DECEMBER
}

private fun LocalDate.isDay(month: Month, day: Int) = this.month == month && dayOfMonth == day

private fun List<LocalDate>.anyAround(date: LocalDate, before: Long, after: Long) =
    any { !date.isBefore(it.minusDays(before)) && !date.isAfter(it.plusDays(after)) }

/** Western Easter Sunday, by the anonymous Gregorian computus. */
fun easterSunday(year: Int): LocalDate {
    val golden = year % 19
    val century = year / 100
    val yearOfCentury = year % 100
    val leapCenturies = century / 4
    val centuryRest = century % 4
    val moonCorrection = (century + 8) / 25
    val sunCorrection = (century - moonCorrection + 1) / 3
    val epact = (19 * golden + century - leapCenturies - sunCorrection + 15) % 30
    val leapYears = yearOfCentury / 4
    val yearRest = yearOfCentury % 4
    val weekday = (32 + 2 * centuryRest + 2 * leapYears - epact - yearRest) % 7
    val shift = (golden + 11 * epact + 22 * weekday) / 451
    val days = epact + weekday - 7 * shift + 114
    return LocalDate.of(year, days / 31, days % 31 + 1)
}

// The lunar holidays follow calendars without a short rule, so they come from tables for 2026-2040.
// After 2040 those holidays stop showing until the tables grow.

/**
 * The first day of the Lunar New Year, by China's calendar as published. ICU's Chinese calendar
 * agrees except in 2027 and 2030, when the new moon falls within minutes of midnight in Beijing.
 */
internal val LUNAR_NEW_YEARS = dates(
    "2026-02-17", "2027-02-06", "2028-01-26", "2029-02-13", "2030-02-03",
    "2031-01-23", "2032-02-11", "2033-01-31", "2034-02-19", "2035-02-08",
    "2036-01-28", "2037-02-15", "2038-02-04", "2039-01-24", "2040-02-12",
)

/**
 * Diwali's main day, Lakshmi Puja, as panchangs for New Delhi give it. Some regions keep it a day
 * earlier or later, which the day either side covers.
 */
internal val DIWALI_DAYS = dates(
    "2026-11-08", "2027-10-29", "2028-10-17", "2029-11-05", "2030-10-26",
    "2031-11-14", "2032-11-02", "2033-10-22", "2034-11-10", "2035-10-30",
    "2036-10-18", "2037-11-07", "2038-10-27", "2039-11-15", "2040-11-03",
)

/** The evening of Hanukkah's first candle, 24 Kislev. Checked against ICU's Hebrew calendar. */
internal val HANUKKAH_FIRST_CANDLES = dates(
    "2026-12-04", "2027-12-24", "2028-12-12", "2029-12-01", "2030-12-20",
    "2031-12-09", "2032-11-27", "2033-12-16", "2034-12-06", "2035-12-25",
    "2036-12-13", "2037-12-02", "2038-12-21", "2039-12-11", "2040-11-29",
)

/**
 * The first day of Eid al-Fitr, 1 Shawwal in the Umm al-Qura calendar. Where Eid waits for the
 * new moon to be seen it can begin a day later, still inside the three days. 2033 has two.
 */
internal val EID_AL_FITR_DAYS = dates(
    "2026-03-20", "2027-03-09", "2028-02-26", "2029-02-14", "2030-02-04",
    "2031-01-24", "2032-01-14", "2033-01-03", "2033-12-23", "2034-12-12",
    "2035-12-01", "2036-11-19", "2037-11-09", "2038-10-29", "2039-10-19",
    "2040-10-07",
)

private fun dates(vararg days: String) = days.map(LocalDate::parse)

// Emblems are drawn on a disc of radius 1 around the origin, then scaled into place like the fruit
// slices. They stay inside EMBLEM_REACH, so a ring of the disc's own color shows around every one
// and the hint and played rings, which sit near the edge, are drawn on that color.

/** How far from the centre an emblem may reach, as a share of the disc's radius. */
internal const val EMBLEM_REACH = 0.78f

/** The last-move dot is 0.17 of a disc's radius. This clears a ring of the disc's color around it. */
private const val DOT_CLEARANCE = 0.27f

/** Under the last-move dot the emblem fades, so the dot never reads as part of a face or pattern. */
private const val MARKED_EMBLEM_ALPHA = 0.35f

private val FULL_TURN = 2f * PI.toFloat()
private const val ELLIPSE_HANDLE = 0.5523f

/** Stands for the disc's own color, for veins and dots cut into an emblem. */
private val BASE = Color.Unspecified

/** One layer of an emblem: [path] filled, or stroked with round ends, in [color]. */
private class Ink(val path: Path, val color: Color, val style: DrawStyle = Fill)

private fun line(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/**
 * Draws [holiday]'s emblem for [side] on a flat disc of color [base] filling the oval around
 * [center]. [clearCentre] keeps the last-move dot readable on top of it.
 */
internal fun DrawScope.drawHolidayEmblem(
    holiday: Holiday,
    side: Disc,
    base: Color,
    center: Offset,
    radiusX: Float,
    radiusY: Float,
    clearCentre: Boolean = false,
) {
    if (radiusX <= 0f || radiusY <= 0f) return
    val inks = (if (side == Disc.BLACK) BlackEmblems else WhiteEmblems).getValue(holiday)
    withTransform({
        translate(center.x, center.y)
        scale(radiusX, radiusY, pivot = Offset.Zero)
    }) {
        val alpha = if (clearCentre) MARKED_EMBLEM_ALPHA else 1f
        for (ink in inks) {
            drawPath(ink.path, if (ink.color.isSpecified) ink.color else base, alpha = alpha, style = ink.style)
        }
        if (clearCentre) drawCircle(base, radius = DOT_CLEARANCE, center = Offset.Zero)
    }
}

private val GOLD = Color(0xFFFFCF4D)
private val DEEP_GOLD = Color(0xFFA87408)

// Bright inks on black discs, deep ones on white, so each emblem shows without changing the disc's color.
private val BlackEmblems: Map<Holiday, List<Ink>> by lazy {
    Holiday.entries.associateWith { holiday ->
        when (holiday) {
            Holiday.NEW_YEAR -> fireworks(rays = GOLD, sparks = Color(0xFFFF6FB0))
            Holiday.LUNAR_NEW_YEAR -> lantern(body = Color(0xFFF0453A), ribs = Color(0xFFA81E16), trim = GOLD)
            Holiday.VALENTINES -> listOf(Ink(Heart, Color(0xFFFF4D74)))
            Holiday.PI_DAY -> listOf(Ink(PiSign, Color(0xFF6FD6FF), line(PI_STROKE)))
            Holiday.ST_PATRICKS -> shamrock(Color(0xFF4ED36A))
            Holiday.EID_AL_FITR -> listOf(Ink(CrescentAndStar, GOLD))
            Holiday.EASTER -> egg(shell = Color(0xFFFFD54F), zigzag = Color(0xFFFF80AB), dots = Color(0xFF6FE3F0))
            Holiday.EARTH_DAY -> listOf(Ink(Globe, Color(0xFF2F86E0)), Ink(Land, Color(0xFF5BC86A)))
            Holiday.HALLOWEEN -> listOf(Ink(PumpkinFace, Color(0xFFFF9A1F)))
            Holiday.DAY_OF_THE_DEAD -> listOf(
                Ink(MarigoldOuter, Color(0xFFFF8F1A)),
                Ink(MarigoldInner, Color(0xFFFFC233)),
                Ink(MarigoldHeart, Color(0xFFC2410C)),
            )
            Holiday.DIWALI -> listOf(
                Ink(DiyaBowl, Color(0xFFFFB627)),
                Ink(DiyaDots, BASE),
                Ink(Flame, Color(0xFFFF7A1A)),
                Ink(FlameCore, Color(0xFFFFE27A)),
            )
            Holiday.HANUKKAH -> listOf(Ink(StarOfDavid, Color(0xFF8CC8FF), line(STAR_STROKE)))
            Holiday.CHRISTMAS -> listOf(
                Ink(TreeTiers, Color(0xFF3FBF5C)),
                Ink(TreeTrunk, Color(0xFFA66A3C)),
                Ink(TreeBaubles, Color(0xFFFF5A5A)),
                Ink(TreeStar, GOLD),
            )
            Holiday.WINTER -> listOf(Ink(Snowflake, Color(0xFFBFE4FF), line(SNOW_STROKE)))
        }
    }
}

private val WhiteEmblems: Map<Holiday, List<Ink>> by lazy {
    Holiday.entries.associateWith { holiday ->
        when (holiday) {
            Holiday.NEW_YEAR -> fireworks(rays = Color(0xFF2340A8), sparks = Color(0xFFD81B60))
            Holiday.LUNAR_NEW_YEAR -> lantern(body = Color(0xFFD7261E), ribs = Color(0xFF8E1610), trim = DEEP_GOLD)
            Holiday.VALENTINES -> listOf(Ink(Heart, Color(0xFFD81B43)))
            Holiday.PI_DAY -> listOf(Ink(PiSign, Color(0xFF1D3F94), line(PI_STROKE)))
            Holiday.ST_PATRICKS -> shamrock(Color(0xFF17853B))
            Holiday.EID_AL_FITR -> listOf(Ink(CrescentAndStar, Color(0xFF0B7A5E)))
            Holiday.EASTER -> egg(shell = Color(0xFF7B2FBF), zigzag = Color(0xFFD81B60), dots = Color(0xFF00897B))
            Holiday.EARTH_DAY -> listOf(
                Ink(Leaf, Color(0xFF2E8B3A)),
                Ink(LeafStem, Color(0xFF2E8B3A), line(0.07f)),
                Ink(LeafVein, BASE, line(0.045f)),
            )
            Holiday.HALLOWEEN -> listOf(Ink(GhostFace, Color(0xFF1F2430)))
            Holiday.DAY_OF_THE_DEAD -> listOf(
                Ink(SkullEyeRings, Color(0xFFF57C00), line(0.06f)),
                Ink(SkullFace, Color(0xFF2B2140)),
                Ink(SkullStitches, Color(0xFF2B2140), line(0.045f)),
                Ink(SkullBrow, Color(0xFFD81B60)),
            )
            Holiday.DIWALI -> listOf(
                Ink(RangoliOuter, Color(0xFFC2185B)),
                Ink(RangoliInner, Color(0xFFEF6C00)),
                Ink(RangoliDots, Color(0xFF00897B)),
            )
            Holiday.HANUKKAH -> listOf(Ink(StarOfDavid, Color(0xFF1F5FC4), line(STAR_STROKE)))
            Holiday.CHRISTMAS -> listOf(
                Ink(HollyLeaves, Color(0xFF1E7A3C)),
                Ink(HollyVeins, BASE, line(0.035f)),
                Ink(HollyBerries, Color(0xFFD62B2B)),
            )
            Holiday.WINTER -> listOf(Ink(Snowflake, Color(0xFF2E6DB4), line(SNOW_STROKE)))
        }
    }
}

private const val PI_STROKE = 0.13f
private const val STAR_STROKE = 0.1f
private const val SNOW_STROKE = 0.09f
private const val FIREWORK_RAYS = 8

private fun fireworks(rays: Color, sparks: Color) = listOf(
    Ink(FireworkRays, rays, line(0.1f)),
    Ink(FireworkTips, rays),
    Ink(FireworkSparks, sparks, line(0.08f)),
)

private fun lantern(body: Color, ribs: Color, trim: Color) = listOf(
    Ink(LanternBody, body),
    Ink(LanternRibs, ribs, line(0.045f)),
    Ink(LanternTrim, trim),
)

private fun shamrock(green: Color) = listOf(Ink(ShamrockLeaves, green), Ink(ShamrockStem, green, line(0.1f)))

private fun egg(shell: Color, zigzag: Color, dots: Color) = listOf(
    Ink(EggShell, shell, line(0.08f)),
    Ink(EggZigzag, zigzag, line(0.08f)),
    Ink(EggDots, dots),
)

// Shapes, built once on first use.

private val FireworkRays: Path by lazy {
    Path().apply {
        repeat(FIREWORK_RAYS) { ray ->
            val angle = FULL_TURN * ray / FIREWORK_RAYS
            addLine(pointAt(0.2f, angle), pointAt(0.5f, angle))
        }
    }
}

private val FireworkTips: Path by lazy {
    Path().apply { repeat(FIREWORK_RAYS) { ray -> addCircle(pointAt(0.64f, FULL_TURN * ray / FIREWORK_RAYS), 0.07f) } }
}

private val FireworkSparks: Path by lazy {
    Path().apply {
        repeat(FIREWORK_RAYS) { ray ->
            val angle = FULL_TURN * (ray + 0.5f) / FIREWORK_RAYS
            addLine(pointAt(0.3f, angle), pointAt(0.46f, angle))
        }
    }
}

private val LanternBody: Path by lazy { Path().apply { addOval(Rect(-0.5f, -0.36f, 0.5f, 0.42f)) } }

private val LanternRibs: Path by lazy {
    Path().apply {
        addOval(Rect(-0.24f, -0.36f, 0.24f, 0.42f))
        addLine(Offset(0f, -0.36f), Offset(0f, 0.42f))
    }
}

/** The caps, the cord it hangs from and the tassel. */
private val LanternTrim: Path by lazy {
    Path().apply {
        addRect(Rect(-0.24f, -0.46f, 0.24f, -0.32f))
        addRect(Rect(-0.24f, 0.38f, 0.24f, 0.52f))
        addRect(Rect(-0.03f, -0.62f, 0.03f, -0.46f))
        addPolygon(listOf(Offset(-0.05f, 0.52f), Offset(0.05f, 0.52f), Offset(0.1f, 0.73f), Offset(-0.1f, 0.73f)))
    }
}

private val Heart: Path by lazy { Path().apply { addHeart(Offset(0f, -0.03f), 1.1f) } }

private val PiSign: Path by lazy {
    Path().apply {
        moveTo(-0.52f, -0.14f)
        quadraticTo(-0.48f, -0.34f, -0.26f, -0.34f)
        lineTo(0.54f, -0.34f)
        moveTo(-0.16f, -0.34f)
        quadraticTo(-0.16f, 0.18f, -0.36f, 0.46f)
        moveTo(0.2f, -0.34f)
        lineTo(0.2f, 0.3f)
        quadraticTo(0.2f, 0.46f, 0.4f, 0.44f)
    }
}

private const val SHAMROCK_LEAF = 0.62f
private val ShamrockMiddle = Offset(0f, -0.06f)

/** Three hearts with their points at the middle. */
private val ShamrockLeaves: Path by lazy {
    Path().apply {
        for (angle in listOf(0f, -FULL_TURN / 4, FULL_TURN / 4)) {
            val outward = pointAt(1f, angle - FULL_TURN / 4)
            addHeart(ShamrockMiddle + outward * (0.5f * SHAMROCK_LEAF + 0.04f), SHAMROCK_LEAF, angle)
        }
    }
}

private val ShamrockStem: Path by lazy {
    Path().apply {
        moveTo(ShamrockMiddle)
        quadraticTo(Offset(0.04f, 0.34f), Offset(0.2f, 0.62f))
    }
}

private val CrescentAndStar: Path by lazy {
    Path.combine(
        PathOperation.Difference,
        Path().apply { addCircle(Offset(-0.06f, 0f), 0.56f) },
        Path().apply { addCircle(Offset(0.16f, -0.1f), 0.46f) },
    ).apply { addStar(Offset(0.26f, -0.06f), points = 5, outer = 0.17f, inner = 0.07f) }
}

private val EggShell: Path by lazy {
    Path().apply {
        moveTo(0f, -0.6f)
        cubicTo(0.26f, -0.6f, 0.44f, -0.22f, 0.44f, 0.1f)
        cubicTo(0.44f, 0.36f, 0.25f, 0.52f, 0f, 0.52f)
        cubicTo(-0.25f, 0.52f, -0.44f, 0.36f, -0.44f, 0.1f)
        cubicTo(-0.44f, -0.22f, -0.26f, -0.6f, 0f, -0.6f)
        close()
    }
}

private val EggZigzag: Path by lazy {
    Path().apply {
        val points = 7
        repeat(points) { point ->
            val at = Offset(-0.38f + 0.76f * point / (points - 1), if (point % 2 == 0) 0.02f else 0.16f)
            if (point == 0) moveTo(at) else lineTo(at)
        }
    }
}

private val EggDots: Path by lazy {
    Path().apply {
        for (dot in listOf(Offset(0f, -0.38f), Offset(-0.16f, -0.2f), Offset(0.16f, -0.2f))) addCircle(dot, 0.065f)
        for (dot in listOf(Offset(-0.2f, 0.33f), Offset(0f, 0.38f), Offset(0.2f, 0.33f))) addCircle(dot, 0.065f)
    }
}

private val Globe: Path by lazy { Path().apply { addCircle(Offset.Zero, 0.54f) } }

private val Land: Path by lazy {
    val continents = Path().apply {
        addBlob(
            listOf(
                Offset(-0.44f, -0.22f), Offset(-0.22f, -0.4f), Offset(-0.04f, -0.3f), Offset(-0.12f, -0.08f),
                Offset(-0.02f, 0.12f), Offset(-0.08f, 0.4f), Offset(-0.22f, 0.3f), Offset(-0.3f, 0.06f),
                Offset(-0.46f, 0.02f),
            ),
        )
        addBlob(
            listOf(
                Offset(0.1f, -0.44f), Offset(0.34f, -0.38f), Offset(0.3f, -0.18f), Offset(0.48f, -0.06f),
                Offset(0.36f, 0.26f), Offset(0.2f, 0.42f), Offset(0.14f, 0.14f), Offset(0.04f, -0.06f),
                Offset(0.14f, -0.22f),
            ),
        )
    }
    Path.combine(PathOperation.Intersect, continents, Globe)
}

private val LeafBase = Offset(-0.36f, 0.36f)
private val LeafTip = Offset(0.46f, -0.46f)

private val Leaf: Path by lazy {
    Path().apply {
        val along = LeafTip - LeafBase
        val across = Offset(-along.y, along.x)
        fun at(x: Float, y: Float) = LeafBase + along * x + across * y
        moveTo(at(0f, 0f))
        cubicTo(at(0.25f, -0.3f), at(0.7f, -0.3f), at(1f, 0f))
        cubicTo(at(0.7f, 0.3f), at(0.25f, 0.3f), at(0f, 0f))
        close()
    }
}

private val LeafVein: Path by lazy {
    Path().apply { addLine(LeafBase + (LeafTip - LeafBase) * 0.12f, LeafBase + (LeafTip - LeafBase) * 0.82f) }
}

private val LeafStem: Path by lazy { Path().apply { addLine(LeafBase, Offset(-0.5f, 0.5f)) } }

/** Glowing triangle eyes and nose and a toothy grin, cut into a black pumpkin. */
private val PumpkinFace: Path by lazy {
    Path().apply {
        addPolygon(listOf(Offset(-0.56f, -0.06f), Offset(-0.16f, -0.06f), Offset(-0.36f, -0.42f)))
        addPolygon(listOf(Offset(0.56f, -0.06f), Offset(0.16f, -0.06f), Offset(0.36f, -0.42f)))
        addPolygon(listOf(Offset(-0.09f, 0.13f), Offset(0.09f, 0.13f), Offset(0f, -0.01f)))
        moveTo(-0.62f, 0.12f)
        quadraticTo(-0.4f, 0.28f, -0.12f, 0.3f)
        lineTo(-0.12f, 0.44f)
        lineTo(0.12f, 0.44f)
        lineTo(0.12f, 0.3f)
        quadraticTo(0.4f, 0.28f, 0.62f, 0.12f)
        quadraticTo(0.55f, 0.42f, 0.36f, 0.52f)
        lineTo(0.36f, 0.4f)
        lineTo(0.2f, 0.4f)
        lineTo(0.2f, 0.58f)
        quadraticTo(0f, 0.66f, -0.2f, 0.58f)
        lineTo(-0.2f, 0.4f)
        lineTo(-0.36f, 0.4f)
        lineTo(-0.36f, 0.52f)
        quadraticTo(-0.55f, 0.42f, -0.62f, 0.12f)
        close()
    }
}

private val GhostFace: Path by lazy {
    Path().apply {
        addOval(Rect(-0.4f, -0.38f, -0.16f, 0.02f))
        addOval(Rect(0.16f, -0.38f, 0.4f, 0.02f))
        addOval(Rect(-0.14f, 0.16f, 0.14f, 0.52f))
    }
}

private const val MARIGOLD_PETALS = 12

private val MarigoldOuter: Path by lazy {
    Path().apply {
        repeat(MARIGOLD_PETALS) { petal -> addPetal(FULL_TURN * petal / MARIGOLD_PETALS, 0.42f, 0.18f, 0.11f) }
    }
}

private val MarigoldInner: Path by lazy {
    Path().apply {
        repeat(MARIGOLD_PETALS) { petal -> addPetal(FULL_TURN * (petal + 0.5f) / MARIGOLD_PETALS, 0.26f, 0.13f, 0.09f) }
    }
}

private val MarigoldHeart: Path by lazy { Path().apply { addCircle(Offset.Zero, 0.13f) } }

private val SkullEyes = listOf(Offset(-0.27f, -0.14f), Offset(0.27f, -0.14f))

/** A sugar skull: marigold rings round the eyes, a heart for a nose and a stitched smile. */
private val SkullEyeRings: Path by lazy { Path().apply { for (eye in SkullEyes) addCircle(eye, 0.23f) } }

private val SkullFace: Path by lazy {
    Path().apply {
        for (eye in SkullEyes) addCircle(eye, 0.16f)
        addHeart(Offset(0f, 0.12f), 0.22f, FULL_TURN / 2)
    }
}

private val SkullStitches: Path by lazy {
    Path().apply {
        addLine(Offset(-0.3f, 0.38f), Offset(0.3f, 0.38f))
        for (stitch in -2..2) addLine(Offset(0.1f * stitch, 0.31f), Offset(0.1f * stitch, 0.45f))
    }
}

private val SkullBrow: Path by lazy {
    Path().apply { for (dot in listOf(Offset(-0.12f, -0.46f), Offset(0f, -0.5f), Offset(0.12f, -0.46f))) addCircle(dot, 0.05f) }
}

/** An oil lamp with a flame, for black discs. */
private val DiyaBowl: Path by lazy {
    Path().apply {
        moveTo(-0.54f, 0.1f)
        cubicTo(-0.46f, 0.5f, 0.46f, 0.5f, 0.54f, 0.1f)
        quadraticTo(0f, 0.2f, -0.54f, 0.1f)
        close()
        addRect(Rect(-0.14f, 0.36f, 0.14f, 0.5f))
    }
}

private val DiyaDots: Path by lazy {
    Path().apply { for (dot in listOf(Offset(-0.24f, 0.24f), Offset(0f, 0.29f), Offset(0.24f, 0.24f))) addCircle(dot, 0.045f) }
}

private val Flame: Path by lazy { Path().apply { addFlame(top = -0.58f, bottom = 0.06f, halfWidth = 0.2f) } }

private val FlameCore: Path by lazy { Path().apply { addFlame(top = -0.34f, bottom = 0.02f, halfWidth = 0.09f) } }

private const val RANGOLI_PETALS = 8

/** A rangoli flower, for white discs. */
private val RangoliOuter: Path by lazy {
    Path().apply { repeat(RANGOLI_PETALS) { petal -> addPetal(FULL_TURN * petal / RANGOLI_PETALS, 0.4f, 0.19f, 0.11f) } }
}

private val RangoliInner: Path by lazy {
    Path().apply {
        repeat(RANGOLI_PETALS) { petal -> addPetal(FULL_TURN * (petal + 0.5f) / RANGOLI_PETALS, 0.2f, 0.11f, 0.07f) }
    }
}

private val RangoliDots: Path by lazy {
    Path().apply {
        addCircle(Offset.Zero, 0.08f)
        repeat(RANGOLI_PETALS) { dot -> addCircle(pointAt(0.66f, FULL_TURN * (dot + 0.5f) / RANGOLI_PETALS), 0.05f) }
    }
}

private val StarOfDavid: Path by lazy {
    Path().apply {
        for (start in listOf(-FULL_TURN / 4, FULL_TURN / 4)) {
            addPolygon(List(3) { corner -> pointAt(0.56f, start + FULL_TURN * corner / 3) })
        }
    }
}

private val TreeTiers: Path by lazy {
    Path().apply {
        addPolygon(listOf(Offset(0f, -0.56f), Offset(0.28f, -0.2f), Offset(-0.28f, -0.2f)))
        addPolygon(listOf(Offset(0f, -0.38f), Offset(0.42f, 0.08f), Offset(-0.42f, 0.08f)))
        addPolygon(listOf(Offset(0f, -0.14f), Offset(0.56f, 0.4f), Offset(-0.56f, 0.4f)))
    }
}

private val TreeTrunk: Path by lazy { Path().apply { addRect(Rect(-0.09f, 0.4f, 0.09f, 0.6f)) } }

private val TreeBaubles: Path by lazy {
    Path().apply {
        for (bauble in listOf(Offset(0.07f, -0.3f), Offset(-0.17f, -0.04f), Offset(0.2f, 0.02f), Offset(-0.3f, 0.3f), Offset(0.3f, 0.3f))) {
            addCircle(bauble, 0.065f)
        }
    }
}

private val TreeStar: Path by lazy { Path().apply { addStar(Offset(0f, -0.58f), points = 5, outer = 0.17f, inner = 0.07f) } }

private val HollyLeafEnds = listOf(
    Offset(-0.04f, 0.16f) to Offset(-0.57f, -0.24f),
    Offset(0.04f, 0.16f) to Offset(0.57f, -0.24f),
)

private val HollyLeaves: Path by lazy { Path().apply { for ((base, tip) in HollyLeafEnds) addHollyLeaf(base, tip) } }

private val HollyVeins: Path by lazy {
    Path().apply { for ((base, tip) in HollyLeafEnds) addLine(base + (tip - base) * 0.15f, base + (tip - base) * 0.8f) }
}

private val HollyBerries: Path by lazy {
    Path().apply { for (berry in listOf(Offset(-0.12f, 0.3f), Offset(0.12f, 0.3f), Offset(0f, 0.12f))) addCircle(berry, 0.12f) }
}

private val Snowflake: Path by lazy {
    Path().apply {
        repeat(6) { arm ->
            val angle = FULL_TURN * arm / 6 - FULL_TURN / 4
            addLine(Offset.Zero, pointAt(0.7f, angle))
            val fork = pointAt(0.42f, angle)
            for (side in listOf(-1f, 1f)) addLine(fork, fork + pointAt(0.2f, angle + side * FULL_TURN / 8))
        }
    }
}

// Path helpers in the emblems' radius-1 space.

private fun pointAt(distance: Float, angle: Float) = Offset(cos(angle) * distance, sin(angle) * distance)

private fun midpoint(a: Offset, b: Offset) = (a + b) / 2f

private fun Path.moveTo(point: Offset) = moveTo(point.x, point.y)

private fun Path.lineTo(point: Offset) = lineTo(point.x, point.y)

private fun Path.quadraticTo(control: Offset, end: Offset) = quadraticTo(control.x, control.y, end.x, end.y)

private fun Path.cubicTo(first: Offset, second: Offset, end: Offset) =
    cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)

private fun Path.addLine(from: Offset, to: Offset) {
    moveTo(from)
    lineTo(to)
}

private fun Path.addCircle(center: Offset, radius: Float) = addOval(Rect(center, radius))

private fun Path.addPolygon(corners: List<Offset>) {
    moveTo(corners.first())
    for (corner in corners.drop(1)) lineTo(corner)
    close()
}

/** A star of [points] points around [at], the first pointing straight up. */
private fun Path.addStar(at: Offset, points: Int, outer: Float, inner: Float) {
    addPolygon(List(points * 2) { corner ->
        at + pointAt(if (corner % 2 == 0) outer else inner, -FULL_TURN / 4 + FULL_TURN * corner / (points * 2))
    })
}

/** A heart about [size] tall around [at], its point turned [angle] from straight down. */
private fun Path.addHeart(at: Offset, size: Float, angle: Float = 0f) {
    val turn = pointAt(1f, angle)
    fun p(x: Float, y: Float) = at + Offset(x * turn.x - y * turn.y, x * turn.y + y * turn.x) * size
    moveTo(p(0f, 0.5f))
    cubicTo(p(-0.15f, 0.32f), p(-0.55f, 0.12f), p(-0.55f, -0.12f))
    cubicTo(p(-0.55f, -0.38f), p(-0.25f, -0.5f), p(0f, -0.28f))
    cubicTo(p(0.25f, -0.5f), p(0.55f, -0.38f), p(0.55f, -0.12f))
    cubicTo(p(0.55f, 0.12f), p(0.15f, 0.32f), p(0f, 0.5f))
    close()
}

/** A smooth closed outline that rounds off the corners of the polygon through [corners]. */
private fun Path.addBlob(corners: List<Offset>) {
    moveTo(midpoint(corners.last(), corners.first()))
    for ((index, corner) in corners.withIndex()) {
        quadraticTo(corner, midpoint(corner, corners[(index + 1) % corners.size]))
    }
    close()
}

/** One edge of a holly leaf one unit long, as curves from the stalk to the tip, each dipping in between spikes. */
private val HOLLY_EDGE = listOf(
    Offset(0.02f, 0.22f) to Offset(0.2f, 0.28f),
    Offset(0.36f, 0.1f) to Offset(0.52f, 0.3f),
    Offset(0.66f, 0.1f) to Offset(0.8f, 0.22f),
    Offset(0.9f, 0.06f) to Offset(1f, 0f),
)

/** A spiky holly leaf from [base] to [tip]. */
private fun Path.addHollyLeaf(base: Offset, tip: Offset) {
    val along = tip - base
    val across = Offset(-along.y, along.x)
    fun at(point: Offset, side: Float) = base + along * point.x + across * (point.y * side)
    moveTo(base)
    for ((control, end) in HOLLY_EDGE) quadraticTo(at(control, -1f), at(end, -1f))
    for (index in HOLLY_EDGE.indices.reversed()) {
        val end = if (index == 0) Offset.Zero else HOLLY_EDGE[index - 1].second
        quadraticTo(at(HOLLY_EDGE[index].first, 1f), at(end, 1f))
    }
    close()
}

private fun Path.addFlame(top: Float, bottom: Float, halfWidth: Float) {
    val height = bottom - top
    moveTo(0f, top)
    cubicTo(halfWidth * 0.5f, top + height * 0.28f, halfWidth * 1.2f, top + height * 0.6f, halfWidth * 0.75f, bottom - height * 0.1f)
    quadraticTo(0f, bottom + height * 0.1f, -halfWidth * 0.75f, bottom - height * 0.1f)
    cubicTo(-halfWidth * 1.2f, top + height * 0.6f, -halfWidth * 0.5f, top + height * 0.28f, 0f, top)
    close()
}

/** Adds an oval [distance] from the origin whose long axis points at the origin, like a petal. */
private fun Path.addPetal(angle: Float, distance: Float, halfLength: Float, halfWidth: Float) {
    val along = pointAt(1f, angle)
    val across = Offset(-along.y, along.x)
    val middle = along * distance
    fun at(a: Float, b: Float) = middle + along * (halfLength * a) + across * (halfWidth * b)
    val k = ELLIPSE_HANDLE
    moveTo(at(1f, 0f))
    cubicTo(at(1f, k), at(k, 1f), at(0f, 1f))
    cubicTo(at(-k, 1f), at(-1f, k), at(-1f, 0f))
    cubicTo(at(-1f, -k), at(-k, -1f), at(0f, -1f))
    cubicTo(at(k, -1f), at(1f, -k), at(1f, 0f))
    close()
}
