package io.github.intelati26.simplemodelview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import simplemodelview.Core
import simplemodelview.GlobeCamera
import simplemodelview.GlobeDomain
import simplemodelview.Grid
import simplemodelview.limitedTo
import simplemodelview.zoomedAt

/** How long without a movement counts as the fingers resting, in milliseconds. */
private const val REST_MS = 180L

/** How many times its smallest size the globe can be pinched to: far enough in that the screen is about half a degree across, as deep as the regional maps go. */
internal const val GLOBE_DEEPEST = 400

/** The zoom (times the smallest size) from which the radar globe draws the files' own cells: here one 1 km cell is about one pixel. */
internal const val GLOBE_DETAIL_ZOOM = 18

/** The zoom from which the radar globe draws rainfall amounts smoothly between the cells (not while it is dragged). */
internal const val GLOBE_SMOOTH_ZOOM = 35

/**
 * What every page with a globe does the same way: it knows the globe's size on screen, draws one picture at a time (requests that arrive meanwhile collapse
 * into one follow-up with the newest camera), and answers a drag or pinch with a coarse picture at once and the full one when the fingers rest.
 * [render] draws one picture at the given stride (4: coarse, 1: full); [turnCamera] changes the page's camera.
 */
class GlobeDriver(
    private val scope: CoroutineScope,
    private val render: suspend (stride: Int) -> Unit,
    private val turnCamera: ((GlobeCamera) -> GlobeCamera) -> Unit,
    /** The footprint of the grid shown when the page's model covers only a region: the globe is kept on its data (null: the globe turns freely, as for the global GFS). */
    private val domain: () -> GlobeDomain? = { null },
    /** True while the GPU draws everything that turns with the globe: a drag then needs no coarse picture, only the full one when the fingers rest. */
    private val gpuDrawsTurn: () -> Boolean = { false },
    /** The fingers have rested after a drag or pinch: called just before the full picture is asked for, for what can be read meanwhile. */
    private val onRest: () -> Unit = {},
) {
    var w = 0; private set
    var h = 0; private set
    private var insetTop = 0
    private var insetBottom = 0
    private var settleJob: Job? = null
    private var lastGesture = 0L
    private var busy = false
    private var dirty = false
    private var coarse = false

    /**
     * The globe's screen size is known (again). The first time, [onFirst] sets the camera to fit it; [after] runs every time; then the picture is drawn
     * when [ready] says there is something to draw.
     */
    fun setSize(width: Int, height: Int, onFirst: (Int, Int) -> Unit, after: () -> Unit, ready: () -> Boolean) {
        if (width <= 0 || height <= 0 || (width == w && height == h)) return
        val first = w == 0
        w = width; h = height
        if (first) onFirst(width, height)
        after()
        if (ready()) request(coarse = false)
    }

    /** Drag ([dx], [dy] pixels) and pinch ([zoom] factor, about the fingers at [px], [py]) on the globe. */
    fun gesture(dx: Float, dy: Float, zoom: Float, px: Float, py: Float) {
        lastGesture = android.os.SystemClock.uptimeMillis()
        val dom = domain()
        val minR = maxOf(0.3 * minOf(w, h), dom?.minRadius(w) ?: 0.0)
        turnCamera { old ->
            val moved = old.zoomedAt(zoom.toDouble(), minR, maxOf(minR, 0.3 * minOf(w, h)) * GLOBE_DEEPEST, w, h, px.toDouble(), py.toDouble()).dragged(dx.toDouble(), dy.toDouble())
            if (dom != null) moved.limitedTo(dom, w, h, insetTop, h - insetBottom) else moved
        }
        settle()
    }

    /** The heights of the controls floating over the top and bottom of the globe: the data is centered in what is left. */
    fun setInsets(top: Int, bottom: Int) {
        if (top == insetTop && bottom == insetBottom) return
        insetTop = top; insetBottom = bottom
        if (domain() != null && w > 0) { turnCamera { fitted(it) }; settle() }
    }

    /** [cam] kept on the data too (a camera set from outside, as when the globe opens). */
    fun fitted(cam: GlobeCamera): GlobeCamera = domain()?.takeIf { w > 0 && h > 0 }?.let { cam.limitedTo(it, w, h, insetTop, h - insetBottom) } ?: cam

    /** A coarse picture now, the full one when no further change comes for a moment (also for a page's own gesture, such as GFS's polar map). */
    fun settle() {
        if (!gpuDrawsTurn()) request(coarse = true)
        settleJob?.cancel()
        settleJob = scope.launch { delay(REST_MS); onRest(); request(coarse = false) }
    }

    /** Returns once the globe has not been dragged or pinched for a moment. */
    suspend fun rested() {
        while (true) {
            val left = lastGesture + REST_MS - android.os.SystemClock.uptimeMillis()
            if (left <= 0) return
            delay(left)
        }
    }

    /** One render at a time; while one runs, further requests collapse into a single follow-up with the newest camera. */
    fun request(coarse: Boolean) {
        dirty = true
        this.coarse = coarse
        if (busy) return
        busy = true
        scope.launch {
            try {
                while (dirty) {
                    dirty = false
                    render(if (this@GlobeDriver.coarse) 4 else 1)
                }
            } finally { busy = false }
        }
    }
}

/** The footprints of the regional grids, found once each from the grid's edge. */
internal object GlobeDomains {
    private val cache = HashMap<Grid, GlobeDomain?>()

    /** The grid's footprint, or null for a grid that reaches around much of the world (the globe then turns freely). */
    fun of(core: Core, grid: Grid?): GlobeDomain? {
        if (grid == null) return null
        synchronized(cache) { if (cache.containsKey(grid)) return cache[grid] }
        val built = build(core, grid)
        synchronized(cache) { cache[grid] = built }
        return built
    }

    private fun build(core: Core, grid: Grid): GlobeDomain? {
        val cols = grid.columns - 1.0; val rows = grid.rows - 1.0
        if (cols < 1 || rows < 1) return null
        val lon0 = core.gridToLatLon(grid, cols / 2, rows / 2)[1]
        val n = 60
        val edge = ArrayList<Double>(8 * (n + 1))
        var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE
        for (i in 0..n) {
            val t = i.toDouble() / n
            for ((c, r) in listOf(t * cols to 0.0, t * cols to rows, 0.0 to t * rows, cols to t * rows)) {
                val ll = core.gridToLatLon(grid, c, r)
                if (!ll[0].isFinite() || !ll[1].isFinite()) return null
                edge += ll[0]; edge += ll[1]
                val x = Math.cos(Math.toRadians(ll[0])) * Math.sin(Math.toRadians(ll[1] - lon0))
                if (x < x0) x0 = x; if (x > x1) x1 = x
            }
        }
        val unitWidth = x1 - x0
        if (unitWidth !in 0.1..1.8) return null            // a world grid (or nothing): no lock
        return GlobeDomain(unitWidth, edge.toDoubleArray())
    }
}
