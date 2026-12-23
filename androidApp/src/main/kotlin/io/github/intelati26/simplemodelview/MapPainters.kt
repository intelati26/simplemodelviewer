package io.github.intelati26.simplemodelview

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import simplemodelview.ContourLine
import simplemodelview.Core
import simplemodelview.GlobeCamera
import simplemodelview.Grid
import simplemodelview.View
import simplemodelview.WindBarbs
import simplemodelview.WindProducts
import simplemodelview.globeForward

/** The stack draws three barbs from each point, so it puts fewer points across a picture than a single level does. */
internal const val STACK_DENSITY = 0.7f

/**
 * What the flat map and the globe share when they draw lines and barbs over the data: the same painting code, over a [MapProjector] that says where a place is
 * on the picture. A new view (another projection) only needs a projector.
 */
internal interface MapProjector {
    val width: Int
    val height: Int
    /** Pixels per degree of latitude near the middle of the picture. */
    val pixelsPerDegree: Double
    val latRange: ClosedFloatingPointRange<Double>
    /** The longitudes (may pass 180) to look at on the latitude [lat]. */
    fun lonRange(lat: Double): ClosedFloatingPointRange<Double>
    /** The pixel (x, y) of a place; null when it is not on the picture (the far side of a globe). */
    fun project(lat: Double, lon: Double): DoubleArray?
}

/** A flat grid window as [view] draws it, in the pixels of a picture [width] x [height]. */
internal class FlatProjector(private val core: Core, private val view: View, override val width: Int, override val height: Int) : MapProjector {
    private val scale = view.scale.toDouble() / view.step
    private val bounds: DoubleArray
    override val pixelsPerDegree: Double

    init {
        var south = 90.0; var north = -90.0; var west = 180.0; var east = -180.0
        for (i in 0..4) for (j in 0..4) {
            val ll = core.gridToLatLon(view.grid, view.col0 + view.cols * i / 4.0, view.row0 + view.rows * j / 4.0)
            south = minOf(south, ll[0]); north = maxOf(north, ll[0]); west = minOf(west, ll[1]); east = maxOf(east, ll[1])
        }
        bounds = doubleArrayOf(south, north, west, east)
        val mid = core.gridToLatLon(view.grid, view.col0 + view.cols / 2.0, view.row0 + view.rows / 2.0)
        val a = project(mid[0], mid[1])
        val b = project(mid[0] + 1.0, mid[1])
        pixelsPerDegree = if (a == null || b == null) 20.0 else maxOf(1.0, Math.hypot(b[0] - a[0], b[1] - a[1]))
    }

    override val latRange get() = bounds[0]..bounds[1]
    override fun lonRange(lat: Double) = bounds[2]..bounds[3]
    override fun project(lat: Double, lon: Double): DoubleArray? {
        val g = core.latLonToGrid(view.grid, lat, lon)
        return doubleArrayOf((g[0] + 0.5 - view.col0) * scale, (view.row0 + view.rows - 0.5 - g[1]) * scale)
    }
}

/** The globe as [cam] has it, in a picture [width] x [height]. */
internal class GlobeProjector(private val cam: GlobeCamera, override val width: Int, override val height: Int) : MapProjector {
    override val pixelsPerDegree get() = cam.radius * Math.PI / 180.0
    // how far from the camera's point the picture reaches, in degrees
    private val reach = Math.toDegrees(Math.asin(minOf(1.0, Math.hypot(width.toDouble(), height.toDouble()) / 2 / cam.radius)))
    override val latRange get() = maxOf(-90.0, cam.lat - reach)..minOf(90.0, cam.lat + reach)
    override fun lonRange(lat: Double): ClosedFloatingPointRange<Double> {
        val c = Math.cos(Math.toRadians(lat))
        val r = if (c < 0.2) 180.0 else minOf(180.0, reach / c)
        return (cam.lon - r)..(cam.lon + r)
    }
    override fun project(lat: Double, lon: Double): DoubleArray? = globeForward(cam, width, height, lat, lon)
}

/** A polar stereographic map as [cam] has it, in a picture [width] x [height]. */
internal class PolarProjector(private val cam: simplemodelview.PolarCamera, override val width: Int, override val height: Int) : MapProjector {
    override val pixelsPerDegree get() = simplemodelview.Polar.pixelsPerDegree(cam.radius, cam.edgeLat)
    override val latRange get() = if (cam.north) cam.edgeLat..90.0 else -90.0..-cam.edgeLat
    override fun lonRange(lat: Double): ClosedFloatingPointRange<Double> = -180.0..180.0
    override fun project(lat: Double, lon: Double): DoubleArray? = cam.project(width, height, lat, lon)
}

/** Contour lines over the data and the map lines: a halo under each line so it reads on any color, heavier for the bold levels, one label per level. */
internal fun drawContourLines(canvas: Canvas, contours: List<ContourLine>, color: Int, dark: Boolean, pictureWidth: Int, dashed: Boolean = false, labeled: Boolean = true, widthScale: Float = 1f, strokes: Boolean = true) {
    val width = maxOf(1.5f, pictureWidth / 900f) * widthScale
    val ink = contourInk(color, dark)
    val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = maxOf(11f, pictureWidth / 90f); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    if (dashed) line.pathEffect = android.graphics.DashPathEffect(floatArrayOf(width * 5f, width * 3.5f), 0f)
    val labels = ArrayList<ContourLine>()
    for (c in contours) {
        if (c.points.size < 4) continue
        val path = Path()
        path.moveTo(c.points[0], c.points[1])
        var i = 2
        while (i + 1 < c.points.size) { path.lineTo(c.points[i], c.points[i + 1]); i += 2 }
        val w = if (c.bold) width * 2.3f else width * 1.3f       // the ordinary levels are the quieter ones, but thick enough to read over the colors
        if (strokes) {      // (not where the GPU draws the lines: only their labels are left to the picture)
            line.strokeWidth = w + 2f; line.color = if (c.bold) halo else (halo and 0x00FFFFFF) or 0x90000000.toInt(); canvas.drawPath(path, line)
            line.strokeWidth = w; line.color = if (c.bold) ink else (ink and 0x00FFFFFF) or 0xE0000000.toInt(); canvas.drawPath(path, line)
            if (c.rail) simplemodelview.RailTies.of(c.points, c.closed, width * 6f, width * 2.5f).let { ties -> line.pathEffect.let { dash -> line.pathEffect = null; canvas.drawLines(ties, line); line.pathEffect = dash } }
        }
        if (labeled && c.labelAt >= 0) labels.add(c)
    }
    for (c in labels) {
        val x = c.points[c.labelAt]; val y = c.points[c.labelAt + 1]
        if (x < 0 || y < 0 || x > pictureWidth) continue
        text.style = Paint.Style.STROKE; text.strokeWidth = 4f; text.color = halo; canvas.drawText(c.label, x, y + text.textSize / 3, text)
        text.style = Paint.Style.FILL; text.color = ink; canvas.drawText(c.label, x, y + text.textSize / 3, text)
    }
}

/**
 * Wind barbs, the same on the flat map and the globe: a lattice of latitudes and longitudes (multiples of a step, wider in longitude toward the poles), so a
 * barb stays on its place whatever the view does, and a barb's size is the same on screen at any zoom ([spacing] pixels between barbs, [lineWidth] thick). The
 * step of the lattice is the one that comes closest to that spacing from above, in whole stages. The wind of the cell under each point is turned to true east /
 * north (from the grid's axes unless [trueFrame]) and then onto the picture at that spot. The stack (three levels) draws its barbs in three colors from the same
 * points, the 500 mb one on top, with a key in the corner.
 */
/** How the wind of a product is drawn: barbs (the default) or streamlines. Set from the display settings when they are read or saved. */
internal object WindDraw { @Volatile var streamlines = false; @Volatile var vorticity = false; @Volatile var particles = false }

/**
 * Streamlines of the wind in the picture's own pixels (a flat map of [view]): lines that follow the wind, started from a regular spread of points and grown both ways
 * in small steps until they run into a line already there, leave the picture or reach a calm. [uv] are the indexes of the u and v planes of [values] (on the grid's own
 * axes: u along the columns, v along the rows, in knots). An arrowhead sits near the middle of each line; the line is drawn over a halo so it reads on any color.
 */
internal fun drawStreamlines(canvas: Canvas, grid: Grid, values: FloatArray, uv: Pair<Int, Int>, view: View, dark: Boolean, spacing: Float, lineWidth: Float, zoom: Float = 1f) {
    val cells = grid.cells
    val pixels = view.scale.toFloat() / view.step
    val w = view.pixelWidth.toFloat(); val h = view.pixelHeight.toFloat()
    fun sample(plane: Int, x: Float, y: Float): Float {
        val c = x / pixels - 0.5f + view.col0; val r = view.row0 + view.rows - 0.5f - y / pixels
        val c0 = Math.floor(c.toDouble()).toInt(); val r0 = Math.floor(r.toDouble()).toInt()
        if (c0 < 0 || r0 < 0 || c0 + 1 >= grid.columns || r0 + 1 >= grid.rows) return Float.NaN
        val fx = c - c0; val fy = r - r0
        val a = values[cells * plane + r0 * grid.columns + c0]; val b = values[cells * plane + r0 * grid.columns + c0 + 1]
        val cc = values[cells * plane + (r0 + 1) * grid.columns + c0]; val d = values[cells * plane + (r0 + 1) * grid.columns + c0 + 1]
        return (a * (1 - fx) + b * fx) * (1 - fy) + (cc * (1 - fx) + d * fx) * fy
    }
    // the wind on screen: east on the screen is the u plane, up on the screen the v plane (rows grow northward, the screen's y grows down)
    fun wind(x: Float, y: Float): FloatArray? {
        val u = sample(uv.first, x, y); val v = sample(uv.second, x, y)
        if (u.isNaN() || v.isNaN()) return null
        val s = Math.hypot(u.toDouble(), v.toDouble()).toFloat()
        return floatArrayOf(u, -v, s)
    }
    val gap = (spacing * 0.5f).coerceAtLeast(6f)              // the nearest two lines come to each other
    val step = (gap * 0.45f).coerceAtLeast(2.5f)              // one step of a line
    val cols = Math.ceil((w / gap).toDouble()).toInt() + 1; val rows = Math.ceil((h / gap).toDouble()).toInt() + 1
    val taken = IntArray(cols * rows)                         // which line holds each small square (0: none)
    fun cellOf(x: Float, y: Float) = (y / gap).toInt().coerceIn(0, rows - 1) * cols + (x / gap).toInt().coerceIn(0, cols - 1)
    val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = lineWidth * 2.6f; color = if (dark) 0x99000000.toInt() else 0xB3FFFFFF.toInt() }
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = lineWidth; color = if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt() }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = ink.color }
    fun grow(sx: Float, sy: Float, dir: Float, id: Int, out: ArrayList<Float>) {
        var x = sx; var y = sy
        for (i in 0 until 400) {
            val a = wind(x, y) ?: return
            if (a[2] < 5f) return
            // a midpoint step: steadier than a straight one on a curving flow
            val mx = x + dir * step * 0.5f * a[0] / a[2]; val my = y + dir * step * 0.5f * a[1] / a[2]
            val b = wind(mx, my) ?: return
            if (b[2] < 5f) return
            val nx = x + dir * step * b[0] / b[2]; val ny = y + dir * step * b[1] / b[2]
            if (nx < 0 || ny < 0 || nx > w || ny > h) return
            val c = cellOf(nx, ny)
            if (taken[c] != 0 && taken[c] != id) return
            taken[c] = id
            out += nx; out += ny
            x = nx; y = ny
        }
    }
    var id = 0
    var sy = gap / 2f
    while (sy < h) {
        var sx = gap / 2f
        while (sx < w) {
            val c = cellOf(sx, sy)
            if (taken[c] == 0) {
                id += 1; taken[c] = id
                val back = ArrayList<Float>(); val ahead = ArrayList<Float>()
                grow(sx, sy, -1f, id, back); grow(sx, sy, 1f, id, ahead)
                val n = back.size / 2 + ahead.size / 2 + 1
                if (n >= 6) {
                    val path = Path()
                    var i = back.size - 2
                    var started = false
                    while (i >= 0) { if (!started) { path.moveTo(back[i], back[i + 1]); started = true } else path.lineTo(back[i], back[i + 1]); i -= 2 }
                    if (!started) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                    i = 0
                    while (i + 1 < ahead.size) { path.lineTo(ahead[i], ahead[i + 1]); i += 2 }
                    canvas.drawPath(path, halo); canvas.drawPath(path, ink)
                    // an arrowhead at the seed, pointing the way the wind blows
                    val a = wind(sx, sy)
                    if (a != null && a[2] > 0f) {
                        val ux = a[0] / a[2]; val uy = a[1] / a[2]; val len = lineWidth * 4.2f
                        val tip = Path().apply {
                            moveTo(sx + ux * len, sy + uy * len)
                            lineTo(sx - ux * len * 0.6f - uy * len * 0.55f, sy - uy * len * 0.6f + ux * len * 0.55f)
                            lineTo(sx - ux * len * 0.6f + uy * len * 0.55f, sy - uy * len * 0.6f - ux * len * 0.55f)
                            close()
                        }
                        canvas.drawPath(tip, fill)
                    }
                }
            }
            sx += gap
        }
        sy += gap
    }
}

internal fun drawWindBarbs(
    canvas: Canvas, core: Core, proj: MapProjector, grid: Grid, values: FloatArray, level: Int, dark: Boolean,
    spacing: Float, lineWidth: Float, haloExtra: Float, trueFrame: Boolean, keyScale: Float = 1f, glyphs: Boolean = true, gusts: FloatArray? = null,
    /** A stack's set (0 = 850 mb …) not to draw: the widget draws the 500 mb one as streamlines. */
    skipSet: Int = -1,
) {
    val cells = grid.cells
    val stack = level == WindProducts.STACK && WindProducts.isStackFrame(values, cells)
    val length = spacing * 0.7f
    val sets = if (stack) WindProducts.stackLevels.indices.map { k -> WindProducts.stackU(k) to WindProducts.stackV(k) } else listOf(WindProducts.U to WindProducts.V)
    val inks = if (stack) {
        if (dark) listOf(0xFF5EDC8A.toInt(), 0xFF6CB4FF.toInt(), 0xFFFF7A7A.toInt()) else listOf(0xFF157A3A.toInt(), 0xFF1F5FBF.toInt(), 0xFFC62828.toInt())
    } else listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt())
    val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val paths = sets.map { Path() to Path() }
    val gustPath = Path(); val gustFlags = Path()      // the gust's excess over the wind: a red barb under the wind's own
    val stages = doubleArrayOf(0.25, 0.3, 0.4, 0.5, 0.6, 0.8, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 12.0, 16.0, 20.0)
    val wanted = spacing / proj.pixelsPerDegree
    val delta = stages.firstOrNull { it >= wanted } ?: stages.last()
    var lat = Math.ceil(proj.latRange.start / delta) * delta
    while (glyphs && lat <= proj.latRange.endInclusive) {
        val c = Math.cos(Math.toRadians(lat))
        val lonStep = delta * maxOf(1.0, Math.round(1.0 / maxOf(c, 0.05)).toDouble())
        val range = proj.lonRange(lat)
        var lon = Math.ceil(range.start / lonStep) * lonStep
        while (lon <= range.endInclusive) {
            val lonNow = ((lon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
            val here = proj.project(lat, lonNow)
            if (here != null && here[0] > -length && here[0] < proj.width + length && here[1] > -length && here[1] < proj.height + length) {
                val rc = core.latLonToGrid(grid, lat, lonNow)
                val col = Math.round(rc[0]).toInt()
                val row = Math.round(rc[1]).toInt()
                val flip = lat + 0.7 > 90.0       // at the pole itself, look south and turn the answer round
                val up = proj.project(if (flip) lat - 0.7 else lat + 0.7, lonNow)
                if (col in 0 until grid.columns && row in 0 until grid.rows && up != null) {
                    var nx = (up[0] - here[0]).toFloat(); var ny = (up[1] - here[1]).toFloat()       // which way north points on the picture here
                    if (flip) { nx = -nx; ny = -ny }
                    val len = Math.hypot(nx.toDouble(), ny.toDouble()).toFloat()
                    if (len > 1e-6f) {
                        nx /= len; ny /= len
                        val ex = -ny; val ey = nx           // east: north turned a quarter clockwise
                        for ((k, uv) in sets.withIndex()) {
                            if (k == skipSet) continue
                            val gu = values[cells * uv.first + row * grid.columns + col]
                            val gv = values[cells * uv.second + row * grid.columns + col]
                            val speed = WindProducts.speed(gu, gv)
                            if (speed.isNaN() || speed < 2.5f) continue
                            var eu = gu; var nv = gv
                            if (!trueFrame) {
                                val bearing = Math.toRadians(WindProducts.compassDegrees(WindProducts.fromDegrees(gu, gv), lonNow))
                                eu = (-speed * Math.sin(bearing)).toFloat(); nv = (-speed * Math.cos(bearing)).toFloat()
                            }
                            val glyph = WindBarbs.glyph(here[0].toFloat(), here[1].toFloat(), eu * ex + nv * nx, -(eu * ey + nv * ny), speed, length)
                            if (gusts != null && !stack) {
                                val g = WindProducts.speed(gusts[cells * WindProducts.U + row * grid.columns + col], gusts[cells * WindProducts.V + row * grid.columns + col])
                                val extra = g - speed
                                if (!g.isNaN() && extra >= 5f) {
                                    val sx = eu * ex + nv * nx; val sy = -(eu * ey + nv * ny)
                                    val gg = WindBarbs.gustExtra(here[0].toFloat(), here[1].toFloat(), sx, sy, speed, extra, length)
                                    var n = 0
                                    while (n + 3 < gg.lines.size) { gustPath.moveTo(gg.lines[n], gg.lines[n + 1]); gustPath.lineTo(gg.lines[n + 2], gg.lines[n + 3]); n += 4 }
                                    n = 0
                                    while (n + 5 < gg.pennants.size) {
                                        gustFlags.moveTo(gg.pennants[n], gg.pennants[n + 1]); gustFlags.lineTo(gg.pennants[n + 2], gg.pennants[n + 3]); gustFlags.lineTo(gg.pennants[n + 4], gg.pennants[n + 5]); gustFlags.close()
                                        n += 6
                                    }
                                }
                            }
                            val (path, flags) = paths[k]
                            var i = 0
                            while (i + 3 < glyph.lines.size) { path.moveTo(glyph.lines[i], glyph.lines[i + 1]); path.lineTo(glyph.lines[i + 2], glyph.lines[i + 3]); i += 4 }
                            i = 0
                            while (i + 5 < glyph.pennants.size) {
                                flags.moveTo(glyph.pennants[i], glyph.pennants[i + 1]); flags.lineTo(glyph.pennants[i + 2], glyph.pennants[i + 3]); flags.lineTo(glyph.pennants[i + 4], glyph.pennants[i + 5]); flags.close()
                                i += 6
                            }
                        }
                    }
                }
            }
            lon += lonStep
        }
        lat += delta
    }
    for ((k, pair) in paths.withIndex()) {
        val (path, flags) = pair
        line.strokeWidth = lineWidth + haloExtra; line.color = halo; canvas.drawPath(path, line); canvas.drawPath(flags, line)
        line.strokeWidth = lineWidth; line.color = inks[k]; canvas.drawPath(path, line)
        fill.color = inks[k]; canvas.drawPath(flags, fill)
    }
    if (!gustPath.isEmpty || !gustFlags.isEmpty) {
        val red = if (dark) 0xFFFF7A6E.toInt() else 0xFFC62828.toInt()
        line.strokeWidth = lineWidth + haloExtra; line.color = halo; canvas.drawPath(gustPath, line); canvas.drawPath(gustFlags, line)
        line.strokeWidth = lineWidth; line.color = red; canvas.drawPath(gustPath, line)
        fill.color = red; canvas.drawPath(gustFlags, fill)
    }
    if (stack) {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (maxOf(14f, proj.width / 70f) * keyScale).coerceAtLeast(8f); isFakeBoldText = true }
        var x = proj.width / 60f * keyScale
        val y = proj.height - proj.width / 60f * keyScale
        for (k in WindProducts.stackLevels.indices) {
            val label = "${WindProducts.stackLevels[k]} mb"
            text.style = Paint.Style.STROKE; text.strokeWidth = 4f; text.color = halo; canvas.drawText(label, x, y, text)
            text.style = Paint.Style.FILL; text.color = inks[k]; canvas.drawText(label, x, y, text)
            x += text.measureText("$label   ")
        }
    }
}


/** The member probability contours of a paintball-lines product: a dark-edged line in each level's color, the 50 % line heavier, one label per level. Flat map and globe. */
internal fun drawPaintballContourLines(canvas: Canvas, lines: List<ContourLine>, dark: Boolean, pictureWidth: Int, linesToo: Boolean = true) {
    val width = maxOf(2.2f, pictureWidth / 600f)
    val halo = if (dark) 0xDD000000.toInt() else 0xEEFFFFFF.toInt()
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = maxOf(11f, pictureWidth / 90f); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    if (linesToo) for (c in lines.sortedBy { if (it.level < 0) 1000.0 else it.level }) {
        if (c.points.size < 4) continue
        val path = Path()
        path.moveTo(c.points[0], c.points[1])
        var i = 2
        while (i + 1 < c.points.size) { path.lineTo(c.points[i], c.points[i + 1]); i += 2 }
        val w = if (c.bold) width * 1.8f else if (c.level < 0) width * 0.7f else width
        line.strokeWidth = w + 4f; line.color = halo; canvas.drawPath(path, line)
        line.strokeWidth = w; line.color = 0xFF000000.toInt() or simplemodelview.PaintballLines.levelColor(c.level); canvas.drawPath(path, line)
    }
    for (c in lines) if (c.labelAt >= 0) {
        val x = c.points[c.labelAt]; val y = c.points[c.labelAt + 1]
        if (x < 0 || y < 0 || x > pictureWidth) continue
        text.style = Paint.Style.STROKE; text.strokeWidth = 4f; text.color = halo; canvas.drawText(c.label, x, y + text.textSize / 3, text)
        text.style = Paint.Style.FILL; text.color = 0xFF000000.toInt() or simplemodelview.PaintballLines.levelColor(c.level); canvas.drawText(c.label, x, y + text.textSize / 3, text)
    }
}
