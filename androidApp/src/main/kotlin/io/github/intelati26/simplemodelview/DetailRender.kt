package io.github.intelati26.simplemodelview

import simplemodelview.View
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.launch

/** A finer drawing of the grid cells on screen: the [view] to draw, and where it sits in the base picture (fractions of its width and height, y down). */
internal class DetailWindow(val view: View, val left: Float, val top: Float, val right: Float, val bottom: Float, val widen: Float = 1f)

/** How much more than the screen a redraw covers on each side (a fraction of the screen's size), so a drag stays on the sharp picture a good way before it must be drawn again. */
internal const val DETAIL_MARGIN = 0.25f

/** The visible fractions [vp] (left, top, right, bottom) grown by [margin] of their size on each side (kept inside the picture), and by how much wider that is than [vp] (what symbol sizes are divided by). */
internal fun widenedViewport(vp: FloatArray, margin: Float = DETAIL_MARGIN): Pair<FloatArray, Float> {
    val (vl, vt, vr, vb) = vp.toList()
    val mx = (vr - vl) * margin; val my = (vb - vt) * margin
    val wide = floatArrayOf((vl - mx).coerceAtLeast(0f), (vt - my).coerceAtLeast(0f), (vr + mx).coerceAtMost(1f), (vb + my).coerceAtMost(1f))
    return wide to ((wide[2] - wide[0]) / (vr - vl).coerceAtLeast(0.0001f)).coerceIn(1f, 1f + 2 * margin)
}

/**
 * The part of the base picture [base] that the visible fractions ([l], [t], [r], [b]) show, as a view of its own drawn at more pixels per cell, so a zoomed-in picture
 * can be drawn again, finer, after the zoom has settled (and only the part on screen, which is what keeps it quick). Null when little is zoomed or the base already has
 * the detail.
 */
internal fun detailWindow(base: View, vl: Float, vt: Float, vr: Float, vb: Float, maxPixels: Int = 2400, maxScale: Int = 8, margin: Float = DETAIL_MARGIN): DetailWindow? {
    if ((vr - vl) * (vb - vt) > 0.6f) return null
    val (wide, widen) = widenedViewport(floatArrayOf(vl, vt, vr, vb), margin)
    val l = wide[0]; val t = wide[1]; val r = wide[2]; val b = wide[3]
    val cMin = base.col0 + floor(l * base.cols).toInt().coerceIn(0, base.cols - 1)
    val cMax = base.col0 + (ceil(r * base.cols).toInt() - 1).coerceIn(0, base.cols - 1)
    val rMax = base.row0 + base.rows - 1 - floor(t * base.rows).toInt().coerceIn(0, base.rows - 1)
    val rMin = base.row0 + base.rows - 1 - (ceil(b * base.rows).toInt() - 1).coerceIn(0, base.rows - 1)
    if (cMax <= cMin || rMax <= rMin) return null
    val cols = cMax - cMin + 1
    val rows = rMax - rMin + 1
    val scale = (maxPixels / cols).coerceIn(1, maxScale)
    if (scale <= base.scale.toFloat() / base.step * 1.2f) return null
    val view = View("Detail", cMin, rMin, cols, rows, scale, 1, base.grid)
    return DetailWindow(
        view,
        (cMin - base.col0).toFloat() / base.cols, 1f - (rMax + 1 - base.row0).toFloat() / base.rows,
        (cMax + 1 - base.col0).toFloat() / base.cols, 1f - (rMin - base.row0).toFloat() / base.rows, widen,
    )
}

/**
 * A zoomed-in redraw as it grows: the product first (see-through where it has no data, so the stretched overview's lines stay to read by), then the borders, text
 * and marks over it, then any further layer under those. Each is drawn once; the map's color goes behind them with the first set of lines.
 */
internal fun detailParts(window: DetailWindow, km: Double, dark: Boolean, field: android.graphics.Bitmap, above: List<android.graphics.Bitmap> = emptyList(), backed: Boolean = true) =
    DetailLayer(field, window.left, window.top, window.right, window.bottom, km, above, if (above.isEmpty() || !backed) null else if (dark) 0xFF202428.toInt() else 0xFFEDEFF2.toInt())

/**
 * The half-built stages of one redraw. They are shown only where there is no finer picture to lose: over the overview, or over this redraw's own earlier stage.
 * Over a finished picture of an earlier redraw they would bring the stretched overview's thick lines back for a moment.
 */
internal class DetailStages(private val current: () -> DetailLayer?, private val show: (DetailLayer) -> Unit) {
    private var mine: DetailLayer? = null

    fun stage(layer: DetailLayer) {
        val on = current()
        if (on != null && on !== mine) return
        mine = layer
        show(layer)
    }
}

/** The one waiting redraw of a page: a new request cancels the one before, waits [waitMs] for the zoom or drag to rest, then runs; failures other than cancellation leave the overview as it is. */
internal class DetailScheduler(private val scope: kotlinx.coroutines.CoroutineScope) {
    private var job: kotlinx.coroutines.Job? = null

    fun cancel() { job?.cancel() }

    fun schedule(waitMs: Long, run: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            kotlinx.coroutines.delay(waitMs)
            try { run() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }
}
