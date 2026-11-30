package io.github.intelati26.simplemodelview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import simplemodelview.NbmTextElements
import simplemodelview.PointTable
import simplemodelview.pointDays
import simplemodelview.pointHourLabel
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The graphs of the extended view. Each draws one point per column of the table, the columns of equal width (the spacing of the times changes where the
 * sources change: 3-hourly, then 12-hourly) so the graphs and the table underneath line up. Tapping a graph picks the column under the finger.
 */
private class Chart(val table: PointTable, val colPx: Float, val selected: Int?, val ink: Color, val faint: Color, val highlight: Color)

private fun DrawScope.frame(c: Chart) {
    c.selected?.let { drawRect(c.highlight, Offset(it * c.colPx, 0f), Size(c.colPx, size.height)) }
    for ((i, _) in pointDays(c.table)) drawLine(c.faint, Offset(i * c.colPx, 0f), Offset(i * c.colPx, size.height), strokeWidth = 1f)
}

private fun x(c: Chart, i: Int) = (i + 0.5f) * c.colPx

/** One piece of a smooth curve: from [a] to [b] with the two control points of a cubic. */
private class Piece(val a: Offset, val c1: Offset, val c2: Offset, val b: Offset)

/**
 * A smooth curve through [pts] (left to right): a monotone cubic (Fritsch and Carlson), so it passes through every point and never swings above or below its neighbors: a run of
 * 12-hourly points reads as a curve, not a zigzag, and a peak stays at the point's own value.
 */
private fun smoothPieces(pts: List<Offset>): List<Piece> {
    val n = pts.size
    if (n < 2) return emptyList()
    val d = FloatArray(n - 1) { (pts[it + 1].y - pts[it].y) / (pts[it + 1].x - pts[it].x) }
    val m = FloatArray(n)
    m[0] = d[0]; m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
    for (i in 0 until n - 1) {
        if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
        val a = m[i] / d[i]; val b = m[i + 1] / d[i]
        val h = a * a + b * b
        if (h > 9f) { val k = 3f / kotlin.math.sqrt(h); m[i] = k * a * d[i]; m[i + 1] = k * b * d[i] }
    }
    return (0 until n - 1).map { i ->
        val w = pts[i + 1].x - pts[i].x
        Piece(pts[i], Offset(pts[i].x + w / 3f, pts[i].y + m[i] * w / 3f), Offset(pts[i + 1].x - w / 3f, pts[i + 1].y - m[i + 1] * w / 3f), pts[i + 1])
    }
}

/** The runs of consecutive columns that have a value, as points: a missing column breaks the line. */
private fun runsOf(c: Chart, values: List<Float?>, y: (Float) -> Float): List<List<Offset>> {
    val runs = ArrayList<List<Offset>>(); var cur = ArrayList<Offset>()
    values.forEachIndexed { i, v -> if (v == null) { if (cur.isNotEmpty()) { runs += cur; cur = ArrayList() } } else cur += Offset(x(c, i), y(v)) }
    if (cur.isNotEmpty()) runs += cur
    return runs
}

private fun DrawScope.smoothLine(runs: List<List<Offset>>, color: Color, dashed: Boolean) {
    val p = Path()
    for (run in runs) {
        if (run.size == 1) { p.moveTo(run[0].x, run[0].y); p.lineTo(run[0].x + 0.1f, run[0].y); continue }
        p.moveTo(run[0].x, run[0].y)
        for (piece in smoothPieces(run)) p.cubicTo(piece.c1.x, piece.c1.y, piece.c2.x, piece.c2.y, piece.b.x, piece.b.y)
    }
    drawPath(p, color, style = Stroke(width = 3f, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f)) else null))
}

@Composable
private fun ChartBox(table: PointTable, colW: Dp, height: Dp, selected: Int?, onPick: (Int) -> Unit, draw: DrawScope.(Chart) -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = ink.copy(alpha = 0.18f)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    Canvas(
        Modifier.width(colW * table.columns.size).height(height).pointerInput(table, colW) {
            detectTapGestures { p -> onPick(min(table.columns.size - 1, max(0, (p.x / colW.toPx()).toInt()))) }
        },
    ) {
        val c = Chart(table, colW.toPx(), selected, ink, faint, highlight)
        frame(c)
        draw(c)
    }
}

/** Temperature (the line), dewpoint (the dashed line) and the temperature's spread (a band of one standard deviation each side: it widens with the lead time). */
@Composable
internal fun TemperatureChart(table: PointTable, colW: Dp, height: Dp, selected: Int?, zone: java.time.ZoneId, onPick: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val hot = Color(0xFFD84315)
    val cool = Color(0xFF2E7D32)
    ChartBox(table, colW, height, selected, onPick) { c ->
        val temps = table.columns.map { it.value(NbmTextElements.TEMP) }
        val dews = table.columns.map { it.value(NbmTextElements.DEW) }
        val spread = table.columns.map { it.value(NbmTextElements.TEMP_SPREAD) ?: 0 }
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        temps.forEachIndexed { i, t -> if (t != null) { lo = min(lo, t - spread[i].toFloat()); hi = max(hi, t + spread[i].toFloat()) } }
        dews.forEachIndexed { i, d -> if (d != null) { lo = min(lo, d.toFloat()); hi = max(hi, d.toFloat()) } }
        // the bulletin's own highs (the 00Z column: the 18-hour maximum) and lows (the 12Z column: the minimum): the chart's columns are the evening and the early morning, so these are what they miss
        // The bulletin gives the value, not the hour: a maximum is the highest of its 18 hours (06Z to 00Z), a minimum the lowest (18Z to 12Z). The hour is taken as a typical one, 3 pm and half
        // past 6 in the morning at the place, kept inside the period; the curve goes through the point there.
        class Extreme(val x: Float, val value: Int, val high: Boolean)
        fun xAtTime(t: Long): Float {
            val cols = table.columns
            val idx = cols.indexOfLast { it.valid <= t }
            if (idx < 0) return x(c, 0)
            if (idx >= cols.size - 1) return x(c, cols.size - 1)
            return x(c, idx) + (t - cols[idx].valid).toFloat() / (cols[idx + 1].valid - cols[idx].valid) * c.colPx
        }
        fun typicalTime(end: Long, high: Boolean): Long {
            val target = if (high) 15 * 60 else 6 * 60 + 30                       // minutes into the local day
            var best = end; var bestGap = Int.MAX_VALUE
            var t = end - 18 * 3600L
            while (t <= end) {
                val local = java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(t), zone)
                val gap = kotlin.math.abs(local.hour * 60 + local.minute - target)
                if (gap < bestGap) { bestGap = gap; best = t }
                t += 900L
            }
            return best
        }
        val extremes = table.columns.mapNotNull { col ->
            val v = col.value(NbmTextElements.MAX_MIN) ?: return@mapNotNull null
            val label = pointHourLabel(col)
            if (label != "00Z" && label != "12Z") return@mapNotNull null
            val high = label == "00Z"
            Extreme(xAtTime(typicalTime(col.valid, high)), v, high)
        }
        extremes.forEach { e -> lo = min(lo, e.value.toFloat()); hi = max(hi, e.value.toFloat()) }
        if (lo > hi) return@ChartBox
        lo = floor(lo / 10f) * 10f - 0f
        hi = ceil(hi / 10f) * 10f
        if (hi - lo < 20f) hi = lo + 20f
        val top = 8f
        val bottom = size.height - 8f
        fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)
        var level = lo
        while (level <= hi) {
            drawLine(c.faint, Offset(0f, y(level)), Offset(size.width, y(level)), strokeWidth = 1f)
            drawText(measurer, level.toInt().toString(), Offset(3f, y(level) - 14f), TextStyle(fontSize = 9.sp, color = c.ink.copy(alpha = 0.6f)))
            level += 10f
        }
        if (32f in lo..hi) drawLine(Color(0xFF1E88E5), Offset(0f, y(32f)), Offset(size.width, y(32f)), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        // the spread: a band where the columns have one (the gridded forecast's do not), in runs
        var run = ArrayList<Int>()
        fun band() {
            if (run.size >= 2) {
                // the two edges of the band as smooth curves (the upper one forward, the lower one back)
                val upper = smoothPieces(run.map { i -> Offset(x(c, i), y(temps[i]!! + spread[i].toFloat())) })
                val lower = smoothPieces(run.map { i -> Offset(x(c, i), y(temps[i]!! - spread[i].toFloat())) })
                val p = Path()
                p.moveTo(upper.first().a.x, upper.first().a.y)
                for (piece in upper) p.cubicTo(piece.c1.x, piece.c1.y, piece.c2.x, piece.c2.y, piece.b.x, piece.b.y)
                p.lineTo(lower.last().b.x, lower.last().b.y)
                for (piece in lower.asReversed()) p.cubicTo(piece.c2.x, piece.c2.y, piece.c1.x, piece.c1.y, piece.a.x, piece.a.y)
                p.close()
                drawPath(p, hot.copy(alpha = 0.18f))
            }
            run = ArrayList()
        }
        table.columns.forEachIndexed { i, col -> if (temps[i] != null && col.value(NbmTextElements.TEMP_SPREAD) != null) run.add(i) else band() }
        band()
        fun line(values: List<Int?>, color: Color, dashed: Boolean) = smoothLine(runsOf(c, values.map { it?.toFloat() }, ::y), color, dashed)
        line(dews, cool, true)
        // the temperature curve goes through the column values and through each high and low at its typical hour
        val tempRuns = runsOf(c, temps.map { it?.toFloat() }, ::y).map { run ->
            val x0 = run.first().x; val x1 = run.last().x
            val inside = extremes.filter { it.x in x0..x1 }.map { Offset(it.x, y(it.value.toFloat())) }
            // (a column value very near an extreme is left out: the extreme is the better number there)
            val kept = run.filter { p -> inside.none { kotlin.math.abs(it.x - p.x) < c.colPx * 0.12f } }
            (kept + inside).sortedBy { it.x }
        }
        smoothLine(tempRuns, hot, false)
        // a triangle at each high (up, warm) and low (down, cool), where the curve passes through it
        val tri = 7f * density
        for (e in extremes) {
            val cx = e.x; val cy = y(e.value.toFloat()); val isHigh = e.high; val v = e.value
            val path = Path().apply {
                if (isHigh) { moveTo(cx, cy - tri); lineTo(cx - tri * 0.8f, cy + tri * 0.5f); lineTo(cx + tri * 0.8f, cy + tri * 0.5f) }
                else { moveTo(cx, cy + tri); lineTo(cx - tri * 0.8f, cy - tri * 0.5f); lineTo(cx + tri * 0.8f, cy - tri * 0.5f) }
                close()
            }
            drawPath(path, if (isHigh) Color(0xFFB3261E) else Color(0xFF1565C0))
            drawPath(path, Color.White.copy(alpha = 0.8f), style = Stroke(width = 1.5f))
            drawText(measurer, v.toString(), Offset(cx + tri, cy - (if (isHigh) tri * 1.1f else -tri * 0.1f) - 6f), TextStyle(fontSize = 9.sp, color = c.ink.copy(alpha = 0.85f)))
        }
    }
}

/** Wind speed (the line), gust (the dashed line) and, along the bottom, an arrow for each column pointing the way the wind blows. */
@Composable
internal fun WindChart(table: PointTable, colW: Dp, height: Dp, selected: Int?, onPick: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val speedColor = Color(0xFF1565C0)
    val gustColor = Color(0xFF6A1B9A)
    ChartBox(table, colW, height, selected, onPick) { c ->
        val speeds = table.columns.map { it.value(NbmTextElements.WIND) }
        val gusts = table.columns.map { it.value(NbmTextElements.GUST) }
        val hi = max(10f, ceil((gusts + speeds).filterNotNull().maxOrNull()?.toFloat()?.div(10f) ?: 1f) * 10f)
        val arrows = 22f
        val top = 6f
        val bottom = size.height - arrows - 4f
        fun y(v: Float) = bottom - v / hi * (bottom - top)
        var level = 0f
        while (level <= hi) {
            drawLine(c.faint, Offset(0f, y(level)), Offset(size.width, y(level)), strokeWidth = 1f)
            drawText(measurer, level.toInt().toString(), Offset(3f, y(level) - 14f), TextStyle(fontSize = 9.sp, color = c.ink.copy(alpha = 0.6f)))
            level += 10f
        }
        fun line(values: List<Int?>, color: Color, dashed: Boolean) = smoothLine(runsOf(c, values.map { it?.toFloat() }, ::y), color, dashed)
        line(gusts, gustColor, true)
        line(speeds, speedColor, false)
        // the direction is the one the wind comes FROM (tens of degrees, 36 = north): the arrow points the other way
        table.columns.forEachIndexed { i, col ->
            val d = col.value(NbmTextElements.WIND_DIR) ?: return@forEachIndexed
            if ((col.value(NbmTextElements.WIND) ?: 0) == 0) return@forEachIndexed
            val to = ((d * 10 + 180) % 360) * PI / 180.0
            val cx = x(c, i)
            val cy = size.height - arrows / 2f - 2f
            val dx = (sin(to) * arrows * 0.42).toFloat()
            val dy = (-cos(to) * arrows * 0.42).toFloat()
            val tail = Offset(cx - dx, cy - dy)
            val head = Offset(cx + dx, cy + dy)
            drawLine(c.ink, tail, head, strokeWidth = 2.5f)
            val left = to + 2.6
            val right = to - 2.6
            drawLine(c.ink, head, Offset(head.x + (sin(left) * 8).toFloat(), head.y - (cos(left) * 8).toFloat()), strokeWidth = 2.5f)
            drawLine(c.ink, head, Offset(head.x + (sin(right) * 8).toFloat(), head.y - (cos(right) * 8).toFloat()), strokeWidth = 2.5f)
        }
    }
}

/** The chance of precipitation as a bar for each column (12-hour chances darker, the short-range bulletin's 6-hour ones lighter), with rain, snow and ice as the table below says. */
@Composable
internal fun PrecipChart(table: PointTable, colW: Dp, height: Dp, selected: Int?, onPick: (Int) -> Unit) {
    val rain = Color(0xFF2E7D32)
    val snow = Color(0xFF1E88E5)
    val measurer = rememberTextMeasurer()
    ChartBox(table, colW, height, selected, onPick) { c ->
        val top = 6f
        val bottom = size.height - 4f
        for (level in listOf(0, 50, 100)) {
            val y = bottom - level / 100f * (bottom - top)
            drawLine(c.faint, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            drawText(measurer, "$level", Offset(3f, y - 14f), TextStyle(fontSize = 9.sp, color = c.ink.copy(alpha = 0.6f)))
        }
        table.columns.forEachIndexed { i, col ->
            val p12 = col.value(NbmTextElements.POP12)
            val p06 = col.value("P06")
            val p = p12 ?: p06 ?: return@forEachIndexed
            // snow where the precipitation is mostly snow, rain otherwise
            val color = if ((col.value(NbmTextElements.SNOW) ?: 0) > 50) snow else rain
            val h = p / 100f * (bottom - top)
            drawRect(color.copy(alpha = if (p12 != null) 0.85f else 0.45f), Offset(x(c, i) - c.colPx * 0.32f, bottom - h), Size(c.colPx * 0.64f, h))
        }
    }
}
