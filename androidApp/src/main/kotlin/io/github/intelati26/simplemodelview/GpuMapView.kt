package io.github.intelati26.simplemodelview

import androidx.core.graphics.createBitmap
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One layer of line segments for the GPU, as (x1, y1, x2, y2) in fractions of the picture (x right, y down), drawn [widthPx] pixels wide in [argb], once the zoom reaches
 * [showFromScale]. [anchored] segments are eight numbers each: the anchor twice (x, y, x, y, fractions) and the two ends as screen-pixel offsets from it (dx1, dy1, dx2, dy2),
 * so a wind barb keeps its size at every zoom.
 */
class GpuLayer(
    val segments: FloatArray, val argb: Int, val widthPx: Float, val showFromScale: Float = 0f, val anchored: Boolean = false,
    /** A filled area instead of lines: its rings (picture fractions, x y pairs) filled together by the even-odd rule, in [argb] (alpha 0: no color, only the stencil for what follows). */
    val fillRings: List<FloatArray>? = null,
    /** Fill: 1 keeps the filled area as a clip for the next layers; line layer: 2 is clipped to that area, 3 is clipped and ends it. 0: none. */
    val clip: Int = 0,
    /** Segments on the globe: six numbers each, the unit vectors (x, y, z) of both ends; drawn by the globe's camera ([GpuGlobe]) instead of the picture's transform. */
    val sphere: Boolean = false,
    /**
     * With [sphere]: wind barbs. 1: line segments, 2: filled flags (pennants). Eleven numbers an instance: the unit vector of the barb's place (3), the glyph's points as
     * pixels from that place in a frame where the staff points along +x (a segment: two points, then 0 0; a flag: three points) and the wind (east, north). The shader turns
     * the glyph the way the wind lies on the screen at that place, so a turn of the globe moves and turns every barb.
     */
    val barb: Int = 0,
    /** With [sphere]: drawn before the fields, so the data covers it (the graticule). */
    val beneath: Boolean = false,
    /** With [barb]: the glyph keeps its upright place on the screen (a strike's cross) instead of turning with a wind. */
    val upright: Boolean = false,
    /** With [sphere]: a filled area (even-odd) of rings of unit vectors, [ringSizes] points each, drawn in [argb] (alpha 0: only the stencil for a [hatch] that follows, [clip] 1). */
    val ringSizes: IntArray? = null,
    /** With [sphere]: diagonal lines every [hatchGap] pixels over the area the layer before it marked ([clip] 3): 1 "/", 2 "\\", 3 both; [argb] is their color and [widthPx] their width. */
    val hatch: Int = 0, val hatchGap: Float = 0f,
    /** With [sphere]: drawn after the names, so no station text covers it (a storm report's mark). */
    val top: Boolean = false,
    /** Added to [widthPx] in a close view: on the globe when [simplemodelview.WarningLook.WIDE_KM] or less is across the screen, on a flat picture from the zoom [nearFrom]. */
    val nearPx: Float = 0f, val nearFrom: Float = 0f,
) {
    fun widthAt(scale: Float) = if (nearPx > 0f && scale >= nearFrom) widthPx + nearPx else widthPx
    fun widthOn(g: GpuGlobe, across: Int) = if (nearPx > 0f && across / g.radius * 6371.0 <= simplemodelview.WarningLook.WIDE_KM) widthPx + nearPx else widthPx
}

/**
 * A picture drawn for an earlier camera ([from]) that the GPU lays on the sphere again every frame: each pixel of the new view finds its place on the sphere and from it
 * its pixel in the picture, so everything on it (labels, marks, station plots) turns with the globe exactly, to the next picture. The picture is as large as the view.
 */
class GpuOverlay(val bitmap: Bitmap, val from: GpuGlobe)

/** The globe's camera for the GPU: the screen's east, north and toward-the-viewer axes as unit vectors in the sphere's frame, and the radius in pixels. */
class GpuGlobe(
    val east: FloatArray, val north: FloatArray, val toward: FloatArray, val radius: Float, val backdrop: Int = 0,
    /** A polar stereographic map instead of the sphere seen from far: sign (+1 north pole, -1 south), cos and sin of the center longitude, tan of half the colatitude at the edge, sin of the edge latitude times the sign; null for the sphere. */
    val polar: FloatArray? = null,
) {
    companion object {
        /** The polar map ([simplemodelview.Polar]) of [cam]: the same layers of unit vectors, put on the screen by the stereographic projection. */
        fun ofPolar(cam: simplemodelview.PolarCamera, backdrop: Int = 0): GpuGlobe {
            val sign = if (cam.north) 1f else -1f
            val lon = Math.toRadians(cam.lon)
            val edgeColat = Math.toRadians(90.0 - cam.edgeLat)
            return GpuGlobe(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f), cam.radius.toFloat(), backdrop,
                floatArrayOf(sign, Math.cos(lon).toFloat(), Math.sin(lon).toFloat(), Math.tan(edgeColat / 2).toFloat(), (Math.sin(Math.toRadians(cam.edgeLat)) * sign).toFloat()))
        }

        /** [backdrop] 1 (light) or 2 (dark): the GPU draws the lit ocean sphere, the space around it and the rim as well, as the picture's sphere does; 0: the view is clear there. */
        fun of(cam: simplemodelview.GlobeCamera, backdrop: Int = 0): GpuGlobe {
            val p = Math.toRadians(cam.lat); val l = Math.toRadians(cam.lon)
            val sp = Math.sin(p).toFloat(); val cp = Math.cos(p).toFloat(); val sl = Math.sin(l).toFloat(); val cl = Math.cos(l).toFloat()
            return GpuGlobe(floatArrayOf(-sl, cl, 0f), floatArrayOf(-sp * cl, -sp * sl, cp), floatArrayOf(cp * cl, cp * sl, sp), cam.radius.toFloat(), backdrop)
        }
    }
}

/**
 * A field for the GPU: the grid's values as they are (32-bit floats, nothing rounded), the part of the grid the picture shows ([col0], [row0], [cols] x [rows] cells),
 * and the style's stops (value, red, green, blue each: [stops], 0..1) colored by the core's rule, banded or blended, shown = value * [factor] + [offset].
 */
class GpuField(
    val values: FloatArray, val gridCols: Int, val gridRows: Int, val col0: Int, val row0: Int, val cols: Int, val rows: Int,
    val stops: FloatArray, val banded: Boolean, val hideBelow: Float, val alpha: Float, val factor: Float, val offset: Float, val smooth: Boolean,
    /** Where the grid lies on the picture (left, top, right, bottom as fractions of it) when it is a coarser grid of its own over a part of the picture (the surface analysis under the radar); null: the picture's own grid and view. */
    val dst: FloatArray? = null,
    /** 0 plain; 1 the shapes edged in black with a white halo around them (hail swaths, rotation tracks); 2 thickened by a pixel (single cells, thin tracks). */
    val effect: Int = 0,
    /** Shown values above this are not drawn (the color bar's range). */
    val hideAbove: Float = 3.0e38f,
    /** A latitude / longitude grid drawn on the globe by the GPU (see [GpuGlobe]): latitude and longitude of cell (0, 0), then the degrees a row and a column step; the grid's picture rectangle is then not used. */
    val sphere: FloatArray? = null,
    /** With [sphere]: a grid that is not a plain latitude / longitude one (a Lambert grid) finds its cells through this table. */
    val lut: GlobeLut? = null,
    /** A member paintball (each cell a bit mask of the members over the threshold): [stops] holds the ten member colors (an index, red, green, blue each); the cells paint over white in member order, 55 % each, as the core does. */
    val paintball: Boolean = false,
    /** A categorical style (codes, not amounts): the cell's shown value must be within half a unit of a stop's value to get its color, else nothing; never smoothed. */
    val categorical: Boolean = false,
) {
    /** The same field laid on the globe. */
    fun onSphere(geo: FloatArray, lut: GlobeLut? = null) = GpuField(values, gridCols, gridRows, col0, row0, cols, rows, stops, banded, hideBelow, alpha, factor, offset, smooth, dst, effect, hideAbove, geo, lut, paintball, categorical)
}

/**
 * Where each latitude / longitude of a box falls on a grid, as the column and the row (cell centers at whole numbers), a point of the table every [step] degrees from ([lat0], [lon0]):
 * [cells] holds the column, then the row, of each, a row of the table at a time from the south. The shader blends the four points around a place, so any projection the core can
 * answer for (Lambert, polar) lays its field on the globe without the shader knowing its formulas.
 */
class GlobeLut(val cells: FloatArray, val lonCount: Int, val latCount: Int, val lat0: Float, val lon0: Float, val step: Float)

/** The stops of a banded or blended style for the GPU (value, r, g, b a stop); null for a style the GPU does not draw (paintball has its own member table). */
internal fun gpuStops(style: simplemodelview.Style): FloatArray? {
    if (style.kind != simplemodelview.Kind.Banded && style.kind != simplemodelview.Kind.Blended && style.kind != simplemodelview.Kind.Categorical) return null
    if (style.stops.isEmpty()) return null
    val out = FloatArray(style.stops.size * 4)
    for ((i, st) in style.stops.withIndex()) { out[4 * i] = st.value.toFloat(); out[4 * i + 1] = ((st.rgb shr 16) and 255) / 255f; out[4 * i + 2] = ((st.rgb shr 8) and 255) / 255f; out[4 * i + 3] = (st.rgb and 255) / 255f }
    return out
}

/**
 * Wind particles for the GPU map: the wind to carry them ([wind], u and v along the grid), their trails' color, and how many screen pixels a second one unit of wind
 * (a knot) carries them. While a scene has one, the map draws about 30 frames a second; nothing runs when it has none or the surface is gone.
 */
class GpuParticles(
    val wind: simplemodelview.ParticleWind, val argb: Int, val pxPerUnit: Float = 2.2f, val maxSpeed: Float = 100f,
    /** The owner's density and trail-length levels (1 to 5; Settings > Map). */
    val density: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL, val trail: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL,
    val size: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL,
    /** The trails take a color from the wind's speed (the ramp in the shader) instead of [argb]'s. */
    val bySpeed: Boolean = false,
) {
    companion object {
        /** The trails' color: white on the dark map, dark on the light. */
        fun ink(dark: Boolean) = if (dark) 0xB3FFFFFF.toInt() else 0x8C202020.toInt()

        /** Particles of [wind] with the owner's settings. */
        fun of(wind: simplemodelview.ParticleWind, dark: Boolean, s: Settings) = GpuParticles(wind, ink(dark), density = s.particleDensity, trail = s.particleTrail, size = s.particleSize, bySpeed = s.particleColor)

        /**
         * The particles for a model wind product's frame (REFS, GFS: u and v along the grid, the stack's 500 mb pair), or null when Settings > Map > Wind drawn as
         * is not Moving, the picture is colored by something other than the wind speed (a dewpoint picture keeps its barbs), or the frame has no wind.
         */
        fun forGridWind(product: simplemodelview.Product, values: FloatArray, v: simplemodelview.View, dark: Boolean, s: Settings): GpuParticles? {
            if (!WindDraw.particles || (simplemodelview.WindProducts.hasColorField(product.id) && !s.particleColor)) return null
            val level = simplemodelview.WindProducts.planeLevel(product.id) ?: return null
            val g = product.grid; val cells = g.cells
            val stack = level == simplemodelview.WindProducts.STACK && simplemodelview.WindProducts.isStackFrame(values, cells)
            val k = simplemodelview.WindProducts.stackLevels.indexOf(500)
            val (up, vp) = if (stack) simplemodelview.WindProducts.stackU(k) to simplemodelview.WindProducts.stackV(k) else simplemodelview.WindProducts.U to simplemodelview.WindProducts.V
            if (values.size < cells * (maxOf(up, vp) + 1)) return null
            return of(simplemodelview.ParticleWind(values, values, g.columns, g.rows, v.col0, v.row0, v.cols, v.rows, uAt = cells * up, vAt = cells * vp), dark, s)
        }
    }
}

/** Where the picture sits on the screen: the zoom, the pan, and the size the picture has at zoom 1 (as [ZoomableMap] lays it out). */
class GpuTransform(val viewW: Float, val viewH: Float, val fitW: Float, val fitH: Float, val scale: Float, val offX: Float, val offY: Float)

/**
 * The GPU map surface (first slice): line layers uploaded once, drawn as instanced quads; a zoom or a pan changes only the transform handed to the shader, nothing is
 * projected or drawn again on the CPU. Drawing runs on its own thread; [failed] tells the page the GPU path could not start (it keeps the bitmap lines then).
 */
class GpuMapView(context: Context, private val onFailed: () -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    private val thread = HandlerThread("gpu-map").apply { start() }
    private val handler = Handler(thread.looper)
    /** What a frame draws, published as one piece: the GL thread reads it once, so a frame never mixes the layers of one picture with the field or the transform of another (the bands that flickered on a change of region). */
    private class Scene(val layers: List<GpuLayer>, val fields: List<GpuField>, val text: List<GpuTextLayer>, val transform: GpuTransform, val particles: GpuParticles?, val globe: GpuGlobe? = null, val overlay: GpuOverlay? = null)
    @Volatile private var scene: Scene? = null
    @Volatile private var uploaded: List<GpuLayer>? = null
    /** A field's textures, found again by the field itself (weakly: they do not keep a frame's grid in memory). */
    private class FieldTex(val ids: IntArray, var field: java.lang.ref.WeakReference<GpuField>, var cells: Int, var used: Long)
    private val fieldTex = ArrayList<FieldTex>()
    private var frameNo = 0L
    private var fieldProgram = 0
    private var quadVao = 0
    private var fillProgram = 0
    private var sphereFillProgram = 0
    private var discProgram = 0
    private var overlayProgram = 0
    private var overlayTex = 0
    private var overlayFor: Bitmap? = null
    private var hatchProgram = 0
    private var fillQuadVao = 0
    /** A layer's buffers on the GPU, kept while a layer with the same arrays is shown. */
    private class Held(val vao: Int, val vbo: Int, val ebo: Int, var count: Int = 0, /** Of the globe's lines: what of them is in view. */ var chunks: simplemodelview.SphereChunks? = null)
    /** The arrays themselves, not what is in them: a data class would hash all of a layer's numbers at every look-up, which is slower than sending them again. */
    private class HeldKey(val segments: FloatArray, val rings: List<FloatArray>?, val ringSizes: IntArray?, val kind: Int) {
        override fun hashCode() = (System.identityHashCode(segments) * 31 + System.identityHashCode(rings)) * 31 + kind
        override fun equals(other: Any?) = other is HeldKey && other.segments === segments && other.rings === rings && other.ringSizes === ringSizes && other.kind == kind
    }
    private val held = HashMap<HeldKey, Held>()
    private class TextSlot(val vao: Int, val vbo: Int) { var layer: GpuTextLayer? = null; var count = 0 }
    private val textSlots = ArrayList<TextSlot>()
    private var atlas: GlyphAtlas? = null
    private var atlasTex = 0
    private var textProgram = 0
    private var queued = false
    @Volatile private var lastDrawNs = 0L
    // the wind particles (after webgl-wind): two textures of places (one read, one written each frame), two pictures of the trails (the same), the wind, the frame loop
    private val pState = IntArray(2); private val pStateFbo = IntArray(2)
    private val pScreen = IntArray(2); private val pScreenFbo = IntArray(2)
    private var pScreenW = 0; private var pScreenH = 0
    private var pWindTex = 0; private var pWindFor: simplemodelview.ParticleWind? = null; private var pWindW = 0; private var pWindH = 0
    private var pFrom = 0; private var pCur = 0
    private var pUpdate = 0; private var pDraw = 0; private var pScreenProg = 0
    private var pViewKey: String? = null
    private var lastStep = 0L
    private var ticking = false
    /** The window is on screen: the particle loop runs only then (a TextureView keeps its surface while the app is in the background). */
    @Volatile private var shown = true
    private val pRandom = java.util.Random()
    private val tick = Runnable { ticking = false; draw() }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var globeProgram = 0
    private var barbProgram = 0
    private var barbFlagProgram = 0
    private var globeFieldProgram = 0
    private var curGlobe: GpuGlobe? = null
    private var vao = IntArray(0)
    private var counts = IntArray(0)
    private var heldAt = arrayOfNulls<Held>(0)
    private var ready = false
    @Volatile var failed = false; private set
    /** The size of what is drawn: the view's own, or a snapshot's. */
    private var surfW = 0
    private var surfH = 0
    @Volatile private var offscreen = false
    private var eglConfig: EGLConfig? = null
    private var pbufW = 0
    private var pbufH = 0
    private var capture: ((Bitmap) -> Unit)? = null

    /** The transform of the frame last handed to the screen, and who hears of it once the view shows a new frame: the page moves its bitmap layers by the same numbers, so the two never drift apart while the GPU frame is still on its way. */
    @Volatile private var swapped: GpuTransform? = null
    var onPresented: ((GpuTransform) -> Unit)? = null

    init { surfaceTextureListener = this; isOpaque = false }

    fun set(newLayers: List<GpuLayer>, newFields: List<GpuField>, newText: List<GpuTextLayer>, t: GpuTransform, particles: GpuParticles? = null, globe: GpuGlobe? = null, overlay: GpuOverlay? = null) {
        scene = Scene(newLayers, newFields, newText, t, particles, globe, overlay)
        render()
    }

    private fun render() {
        synchronized(this) { if (queued) return; queued = true }
        // one frame per screen refresh, drawn from the newest scene: touch events arrive at their own rate, and drawing for each of them gave frames of uneven spacing
        // (a frame drawn long enough ago leaves the GPU idle: a turn is drawn at once, so it shows one refresh sooner; right after a frame the next refresh paces it, so frames stay evenly spaced)
        if (System.nanoTime() - lastDrawNs >= IDLE_NS) handler.post { synchronized(this) { queued = false }; draw() }
        else handler.post { android.view.Choreographer.getInstance().postFrameCallback { synchronized(this) { queued = false }; draw() } }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { surface = st; if (!offscreen) AppContainer.gpuRedraw = { handler.post { draw() } }; handler.post { try { start(st) } catch (e: Throwable) { fail("start failed: $e") }; draw() } }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { render() }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { surface = null; if (!offscreen) AppContainer.gpuRedraw = null; handler.post { stop() }; return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) { swapped?.let { onPresented?.invoke(it) } }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        shown = visibility == VISIBLE
        if (shown) render()      // (picks the particle loop up again)
    }

    /** The view's own surface (null off screen or once it is gone): what a lost context starts again on. */
    @Volatile private var surface: SurfaceTexture? = null
    private val recoveries = ArrayDeque<Long>()

    /**
     * The phone took the GL context away (the app was in the background, the GPU reset): everything on the GPU is gone, but the fields, layers and text the page holds are still in
     * memory, so a new context is made on the same surface and the scene drawn again from them. Nothing is downloaded or decoded again. After three losses within half a minute
     * (a GPU that keeps resetting) it gives up and the page falls back to the bitmap, as it did before.
     */
    private fun recover(why: String) {
        val st = surface
        val now = System.nanoTime()
        while (recoveries.isNotEmpty() && now - recoveries.first() > 30_000_000_000L) recoveries.removeFirst()
        if (offscreen || st == null || recoveries.size >= 3) return fail(why)
        recoveries.addLast(now)
        android.util.Log.w("GpuMap", "$why: making the GL context again")
        EventLog.add("GPU map restarted: $why")
        stop()
        try { start(st) } catch (e: Throwable) { return fail("restart failed: $e") }
        if (ready) { AppContainer.glRecoveries++; handler.post { draw() } }
    }

    private fun fail(why: String) {
        android.util.Log.w("GpuMap", why)
        EventLog.add("GPU map gave up, drawing the old way: $why")
        AppContainer.gpuFallbackReason = why
        failed = true
        stop()
        post { onFailed() }
    }

    private fun start(st: SurfaceTexture) = startGl { cfg -> EGL14.eglCreateWindowSurface(display, cfg, st, intArrayOf(EGL14.EGL_NONE), 0) }

    /** The EGL display, context and shaders; [makeSurface] gives the surface to draw to (the view's window, or a pixel buffer for a snapshot). */
    private fun startGl(makeSurface: (EGLConfig) -> EGLSurface) {
        if (AppContainer.prefs.getInt("gpu_lines_test", 4) == 3) return fail("forced by the test preference (3)")   // (to see the fallback)
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, ver, 0, ver, 1)) return fail("no EGL display")
        val attrs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_STENCIL_SIZE, 8, EGL14.EGL_SAMPLES, 0, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) return fail("no ES3 config")
        eglContext = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return fail("no ES3 context")
        eglConfig = configs[0]
        eglSurface = makeSurface(configs[0]!!)
        if (eglSurface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) return fail("cannot use the surface")
        program = link(VERTEX, FRAGMENT)
        if (program == 0) return fail("shader did not build")
        globeProgram = link(GLOBE_VERTEX, GLOBE_FRAGMENT)
        if (globeProgram == 0) return fail("globe shader did not build")
        globeFieldProgram = link(FIELD_VERTEX, GLOBE_FIELD_FRAGMENT)
        if (globeFieldProgram == 0) return fail("globe field shader did not build")
        fieldProgram = link(FIELD_VERTEX, FIELD_FRAGMENT)
        if (fieldProgram == 0) return fail("field shader did not build")
        val v = IntArray(1); GLES30.glGenVertexArrays(1, v, 0); quadVao = v[0]
        fillProgram = link(FILL_VERTEX, FRAGMENT)
        if (fillProgram == 0) return fail("fill shader did not build")
        run {
            val b = IntArray(1); GLES30.glGenBuffers(1, b, 0); GLES30.glGenVertexArrays(1, v, 0); fillQuadVao = v[0]
            val q = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
            val buf = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(q) }
            GLES30.glBindVertexArray(fillQuadVao); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b[0]); GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0); GLES30.glVertexAttribDivisor(0, 0)
            GLES30.glBindVertexArray(0)
        }
        textProgram = link(TEXT_VERTEX, TEXT_FRAGMENT)
        if (textProgram == 0) return fail("text shader did not build")
        val at = IntArray(1); GLES30.glGenTextures(1, at, 0); atlasTex = at[0]
        ready = true
    }

    private fun stop() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
            EGL14.eglTerminate(display)
        }
        display = EGL14.EGL_NO_DISPLAY; eglContext = EGL14.EGL_NO_CONTEXT; eglSurface = EGL14.EGL_NO_SURFACE
        barbProgram = 0; barbFlagProgram = 0; sphereFillProgram = 0; hatchProgram = 0; discProgram = 0; overlayProgram = 0; overlayTex = 0; overlayFor = null       // (made when first needed: a new context makes them again)
        ready = false; uploaded = null; held.clear(); fieldTex.clear(); textSlots.clear(); atlas = null
        pUpdate = 0; pDraw = 0; pScreenProg = 0; pWindTex = 0; pWindFor = null; pScreenW = 0; pScreenH = 0; pViewKey = null; pState[0] = 0; pScreen[0] = 0
        handler.removeCallbacks(tick); ticking = false
    }


    /**
     * One picture of [layers], [fields] and [globe] at [w] x [h], drawn off screen (a pixel buffer; the view need not be on screen: make one with [offscreen] and never attach it). Premultiplied
     * ARGB on transparent, the sphere and the picture over it are the caller's. [done] gets null when the phone cannot draw it.
     */
    /** The largest side of an off-screen surface this GPU gives (0 until [probe] or the first [snapshot] has run): the smaller of its texture, renderbuffer and pbuffer limits. */
    @Volatile var maxSide = 0
        private set

    /** Starts the GL context on a small surface and reads the GPU's size limits into [maxSide], so a first big picture cannot take the whole context down. */
    fun probe(done: (Int) -> Unit) {
        offscreen = true
        handler.post {
            try { startSmall() } catch (e: Throwable) { android.util.Log.w("GpuMap", "probe failed: $e") }
            done(maxSide)
        }
    }

    private fun startSmall() {
        if (!ready && !failed) startGl { cfg -> pbufW = 16; pbufH = 16; EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0) }
        if (ready && maxSide == 0) {
            val t = IntArray(1); val r = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, t, 0); GLES30.glGetIntegerv(GLES30.GL_MAX_RENDERBUFFER_SIZE, r, 0)
            val pw = IntArray(1); val ph = IntArray(1)
            val okW = EGL14.eglGetConfigAttrib(display, eglConfig, EGL14.EGL_MAX_PBUFFER_WIDTH, pw, 0); val okH = EGL14.eglGetConfigAttrib(display, eglConfig, EGL14.EGL_MAX_PBUFFER_HEIGHT, ph, 0)
            maxSide = minOf(t[0].takeIf { it > 0 } ?: 2048, r[0].takeIf { it > 0 } ?: 2048, if (okW && pw[0] > 0) pw[0] else Int.MAX_VALUE, if (okH && ph[0] > 0) ph[0] else Int.MAX_VALUE)
            android.util.Log.d("GpuMap", "off-screen limit: $maxSide px a side (texture ${t[0]}, renderbuffer ${r[0]})")
        }
    }

    /** A part of a bigger picture: the picture is [fullW] x [fullH], this snapshot is the [w] x [h] piece from ([tx], [ty]). */
    fun snapshot(w: Int, h: Int, layers: List<GpuLayer>, fields: List<GpuField>, globe: GpuGlobe?, text: List<GpuTextLayer> = emptyList(), crop: IntArray? = null, done: (Bitmap?) -> Unit) {
        offscreen = true
        handler.post {
            var out: Bitmap? = null
            try {
                startSmall()
                if (ready && (pbufW != w || pbufH != h)) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, eglContext)
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
                    eglSurface = EGL14.eglCreatePbufferSurface(display, eglConfig, intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
                    if (eglSurface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) {
                        // (too big for this GPU: keep a small surface so the context stays usable, and say nothing was drawn)
                        eglSurface = EGL14.eglCreatePbufferSurface(display, eglConfig, intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0)
                        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)
                        pbufW = 16; pbufH = 16
                        android.util.Log.w("GpuMap", "no off-screen surface of $w x $h")
                        done(null); return@post
                    }
                    pbufW = w; pbufH = h
                }
                if (ready) {
                    val t = if (crop == null) GpuTransform(w.toFloat(), h.toFloat(), w.toFloat(), h.toFloat(), 1f, 0f, 0f)
                        else GpuTransform(w.toFloat(), h.toFloat(), crop[0].toFloat(), crop[1].toFloat(), 1f, crop[0] / 2f - crop[2] - w / 2f, crop[1] / 2f - crop[3] - h / 2f)
                    scene = Scene(layers, fields, text, t, null, globe)
                    surfW = w; surfH = h
                    capture = { out = it }
                    drawNow()
                }
            } catch (e: Throwable) {
                android.util.Log.w("GpuMap", "snapshot failed: $e")
            } finally { capture = null }
            done(out)
        }
    }


    /**
     * New segment arrays go into GPU buffers (once); arrays already there are not sent again, whatever else in the list changed. A redraw changes the station and name
     * layers every time, and sending the county, state and highway lines again with them held the screen still for a moment.
     */
    private fun upload(now: List<GpuLayer>) {
        val old = uploaded
        if (old != null && old.size == now.size && old.indices.all { old[it].segments === now[it].segments }) { uploaded = now; return }
        vao = IntArray(now.size); counts = IntArray(now.size); heldAt = arrayOfNulls(now.size)
        val used = HashSet<HeldKey>()
        for ((i, l) in now.withIndex()) {
            val key = HeldKey(l.segments, l.fillRings, l.ringSizes, (if (l.sphere) 1 else 0) + (if (l.anchored) 2 else 0) + l.barb * 4)
            used += key
            held[key]?.let { vao[i] = it.vao; counts[i] = it.count; heldAt[i] = it; continue }
            val made = IntArray(3)
            GLES30.glGenVertexArrays(1, made, 0); GLES30.glGenBuffers(2, made, 1)
            val new = Held(made[0], made[1], made[2])
            held[key] = new
            vao[i] = new.vao; heldAt[i] = new
            val sizes = l.ringSizes
            if (l.sphere && sizes != null) {
                val idx = IntArray(l.segments.size / 3 + sizes.size)
                var ii = 0; var first = 0
                for (n in sizes) { for (k in 0 until n) idx[ii++] = first + k; idx[ii++] = -1; first += n }   // (-1: restart the fan)
                val vb = ByteBuffer.allocateDirect(l.segments.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(l.segments) }
                val ib = ByteBuffer.allocateDirect(idx.size * 4).order(ByteOrder.nativeOrder()).also { it.asIntBuffer().put(idx) }
                GLES30.glBindVertexArray(vao[i])
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, new.vbo); GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, l.segments.size * 4, vb, GLES30.GL_STATIC_DRAW)
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, new.ebo); GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, idx.size * 4, ib, GLES30.GL_STATIC_DRAW)
                GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0); GLES30.glVertexAttribDivisor(0, 0)
                counts[i] = idx.size; new.count = counts[i]
                continue
            }
            val rings = l.fillRings
            if (rings != null) {
                var n = 0; for (r in rings) n += r.size / 2
                val verts = FloatArray(n * 2); val idx = IntArray(n + rings.size)
                var vi = 0; var ii = 0
                for (r in rings) { val first = vi / 2; for (k in 0 until r.size / 2) { verts[vi++] = r[2 * k]; verts[vi++] = r[2 * k + 1]; idx[ii++] = first + k }; idx[ii++] = -1 }   // (-1: restart the fan)
                val vb = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(verts) }
                val ib = ByteBuffer.allocateDirect(idx.size * 4).order(ByteOrder.nativeOrder()).also { it.asIntBuffer().put(idx) }
                GLES30.glBindVertexArray(vao[i])
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, new.vbo); GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, vb, GLES30.GL_STATIC_DRAW)
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, new.ebo); GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, idx.size * 4, ib, GLES30.GL_STATIC_DRAW)
                GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0); GLES30.glVertexAttribDivisor(0, 0)
                counts[i] = idx.size; new.count = counts[i]
                continue
            }
            val buf = ByteBuffer.allocateDirect(l.segments.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(l.segments) }
            GLES30.glBindVertexArray(vao[i]); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, new.vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, l.segments.size * 4, buf, GLES30.GL_STATIC_DRAW)
            if (l.sphere && l.barb != 0) {
                GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 44, 0); GLES30.glVertexAttribDivisor(0, 1)
                GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 44, 12); GLES30.glVertexAttribDivisor(1, 1)
                GLES30.glEnableVertexAttribArray(2); GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, 44, 28); GLES30.glVertexAttribDivisor(2, 1)
                counts[i] = l.segments.size / 11; new.count = counts[i]
                continue
            }
            if (l.sphere) {
                GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0); GLES30.glVertexAttribDivisor(0, 1)
                GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12); GLES30.glVertexAttribDivisor(1, 1)
                counts[i] = l.segments.size / 6; new.count = counts[i]; new.chunks = simplemodelview.SphereChunks(l.segments)
                continue
            }
            val stride = if (l.anchored) 32 else 16
            GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, stride, 0); GLES30.glVertexAttribDivisor(0, 1)
            if (l.anchored) { GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, stride, 16); GLES30.glVertexAttribDivisor(1, 1) }
            counts[i] = l.segments.size / (stride / 4); new.count = counts[i]
        }
        for (key in held.keys.filter { it !in used }) {
            val old1 = held.remove(key) ?: continue
            GLES30.glDeleteVertexArrays(1, intArrayOf(old1.vao), 0); GLES30.glDeleteBuffers(2, intArrayOf(old1.vbo, old1.ebo), 0)
        }
        GLES30.glBindVertexArray(0)
        uploaded = now
    }

    private fun draw() {
        val moving = scene?.particles != null
        if (!moving) Timings.frameStarted()
        try { drawNow() } catch (e: Throwable) { fail("drawing failed: $e") }   // (an out-of-memory upload or a lost context must not take the app down: the page falls back to the bitmap lines)
        finally { if (!moving) Timings.frameEnded() }
    }

    private fun drawNow() {
        if (!ready) return
        if (!offscreen && surface == null) return           // (the surface went away while a frame was waiting: a slow frame drawn to it holds up the one that replaces it)
        if (!offscreen) { surfW = width; surfH = height }
        val sc = scene ?: return
        val t = sc.transform
        val now = sc.layers
        val frameStart = System.nanoTime()
        lastDrawNs = frameStart
        if (!offscreen && AppContainer.forceContextLoss) { AppContainer.forceContextLoss = false; return recover("context loss forced (Settings → Developer)") }
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) return recover("context lost")
        upload(now)
        GLES30.glViewport(0, 0, surfW, surfH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)      // (still on from the last frame: the clear would then reach only that frame's picture, and what a region of another shape had drawn outside it stayed, flickering between the two buffers)
        GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glStencilMask(0xFF); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)
        // lines stay inside the picture (a segment that crosses its edge would otherwise be drawn out over the margin)
        val left = (t.viewW / 2f + t.offX - t.fitW * t.scale / 2f).coerceIn(0f, surfW.toFloat()); val right = (t.viewW / 2f + t.offX + t.fitW * t.scale / 2f).coerceIn(0f, surfW.toFloat())
        val top = (t.viewH / 2f + t.offY - t.fitH * t.scale / 2f).coerceIn(0f, surfH.toFloat()); val bottom = (t.viewH / 2f + t.offY + t.fitH * t.scale / 2f).coerceIn(0f, surfH.toFloat())
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glScissor(Math.round(left), Math.round(surfH - bottom), Math.max(0, Math.round(right - left)), Math.max(0, Math.round(bottom - top)))
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        curGlobe = sc.globe
        sc.globe?.takeIf { it.backdrop != 0 }?.let { drawDisc(it, rim = false) }       // (space and the lit ocean, as the sphere picture was)
        sc.globe?.let { drawSphere(now, it, beneath = true) }       // (the graticule: under the data)
        frameNo++
        for (e in fieldTex) { val held1 = e.field.get(); if (held1 != null && sc.fields.any { it === held1 }) e.used = frameNo }
        for (f in sc.fields) drawField(f, t)
        sc.particles?.let { drawParticles(it, t) }        // (over the field, under the lines)
        GLES30.glUseProgram(program)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "pictSize"), t.fitW * t.scale, t.fitH * t.scale)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "center"), t.viewW / 2f + t.offX, t.viewH / 2f + t.offY)
        val colorAt = GLES30.glGetUniformLocation(program, "color"); val widthAt = GLES30.glGetUniformLocation(program, "halfWidth")
        for ((i, l) in now.withIndex()) {
            if (l.sphere) continue                    // (the globe's own pass, below)
            if (t.scale < l.showFromScale) continue   // (a layer that belongs to a closer view only: counties, highways)
            if (l.fillRings != null) { drawFill(i, l, t); GLES30.glUseProgram(program); continue }
            if (l.clip >= 2) { GLES30.glEnable(GLES30.GL_STENCIL_TEST); GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0, 0xFF); GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP) }
            val a = (l.argb ushr 24) / 255f
            GLES30.glUniform4f(colorAt, ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)   // (premultiplied)
            GLES30.glUniform1f(widthAt, l.widthAt(t.scale) / 2f)
            GLES30.glVertexAttrib4f(1, 0f, 0f, 0f, 0f)       // (a plain layer has no pixel offsets)
            GLES30.glBindVertexArray(vao[i])
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, counts[i])
            if (l.clip == 3) endClip()
        }
        GLES30.glBindVertexArray(0)
        sc.globe?.let { drawSphere(now, it, beneath = false) }
        if (sc.globe != null && sc.overlay != null) drawOverlay(sc.overlay, sc.globe)
        sc.globe?.takeIf { it.backdrop != 0 }?.let { drawDisc(it, rim = true) }
        val names = sc.text
        val atlasSize = names.maxOfOrNull { it.sizePx } ?: 0f
        for ((i, l) in names.withIndex()) drawText(i, l, atlasSize, t)
        sc.globe?.let { drawSphere(now, it, beneath = false, top = true) }
        capture?.let { cb ->
            val buf = ByteBuffer.allocateDirect(surfW * surfH * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, surfW, surfH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            val raw = createBitmap(surfW, surfH)
            raw.copyPixelsFromBuffer(buf)
            val flip = android.graphics.Matrix().apply { postScale(1f, -1f, surfW / 2f, surfH / 2f) }
            cb(Bitmap.createBitmap(raw, 0, 0, surfW, surfH, flip, false).also { raw.recycle() })
        }
        if (!EGL14.eglSwapBuffers(display, eglSurface) && !offscreen && EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) return recover("context lost at the swap")
        if (!offscreen) swapped = t
        if (sc.particles == null) Timings.record("gpu frame (submit)", (System.nanoTime() - frameStart) / 1_000_000)
        else if (!ticking && shown) { ticking = true; handler.postDelayed(tick, FRAME_MS) }      // (the next particle frame; the loop ends with the particles or the surface)
    }

    /** The globe's line layers: every vertex is a unit vector, put on the screen by the camera's three axes (orthographic: x east, y north, the near side has z above 0); a segment with an end on the far side is left out, as on the CPU globe. */
    private fun globeUniforms(prog: Int, g: GpuGlobe) {
        GLES30.glUseProgram(prog)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(prog, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(prog, "center"), surfW / 2f, surfH / 2f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "radius"), g.radius)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(prog, "ex"), g.east[0], g.east[1], g.east[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(prog, "ny"), g.north[0], g.north[1], g.north[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(prog, "fz"), g.toward[0], g.toward[1], g.toward[2])
        polarUniforms(prog, g)
    }

    /** The polar map's numbers for a shader with the projection code ([PROJECT_GLSL]); the sphere is mode 0. */
    private fun polarUniforms(prog: Int, g: GpuGlobe) {
        val pl = g.polar
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "polarMode"), if (pl != null) 1 else 0)
        if (pl != null) {
            GLES30.glUniform4f(GLES30.glGetUniformLocation(prog, "pol"), pl[0], pl[1], pl[2], pl[3])
            GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "polEdgeSz"), pl[4])
        }
    }

    private fun drawSphere(now: List<GpuLayer>, g: GpuGlobe, beneath: Boolean, top: Boolean = false) {
        if (barbProgram == 0 && now.any { it.sphere && it.barb != 0 }) {
            barbProgram = link(BARB_VERTEX, GLOBE_FRAGMENT); barbFlagProgram = link(BARB_FLAG_VERTEX, GLOBE_FRAGMENT)
            if (barbProgram == 0 || barbFlagProgram == 0) return fail("barb shaders did not build")
        }
        var current = -1
        for ((i, l) in now.withIndex()) {
            if (!l.sphere || l.beneath != beneath || l.top != top) continue
            if (l.ringSizes != null) { drawSphereFill(i, l, g); current = -1; continue }
            if (l.hatch != 0) { drawHatch(l); current = -1; continue }
            val prog = when (l.barb) { 1 -> barbProgram; 2 -> barbFlagProgram; else -> globeProgram }
            if (prog != current) { globeUniforms(prog, g); current = prog }
            val a = (l.argb ushr 24) / 255f
            GLES30.glUniform4f(GLES30.glGetUniformLocation(prog, "color"), ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "halfWidth"), if (l.barb == 2) 1f else l.widthOn(g, surfW) / 2f)
            if (l.barb != 0) GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "upright"), if (l.upright) 1f else 0f)
            GLES30.glBindVertexArray(vao[i])
            val h = heldAt[i]; val chunks = h?.chunks
            if (chunks != null && g.polar == null) {
                // only the stretches in view (GLES 3.0 has no first instance, so the attributes are pointed at each)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, h.vbo)
                chunks.visible(g.east, g.north, g.toward, g.radius, surfW, surfH, l.widthOn(g, surfW) + 2f) { first, n -> pointAt(first); GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, n) }
                pointAt(0)
            }
            else if (l.barb == 2) GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, 3, counts[i]) else GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, counts[i])
        }
        GLES30.glBindVertexArray(0)
    }

    /** The line attributes of the bound layer begin at piece [first]. */
    private fun pointAt(first: Int) {
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, first * 24)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, first * 24 + 12)
    }

    /** The earlier picture laid on the sphere under the camera now (see [GpuOverlay]); not drawn when it is not as large as the view. */
    private fun drawOverlay(o: GpuOverlay, g: GpuGlobe) {
        val bmp = o.bitmap
        if (bmp.isRecycled || bmp.width != surfW || bmp.height != surfH) return
        if (overlayProgram == 0) { overlayProgram = link(FILL_VERTEX, OVERLAY_FRAGMENT); if (overlayProgram == 0) return fail("picture shader did not build") }
        if (overlayTex == 0) { val t = IntArray(1); GLES30.glGenTextures(1, t, 0); overlayTex = t[0] }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, overlayTex)
        if (overlayFor !== bmp) {
            android.opengl.GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            overlayFor = bmp
        }
        val p = overlayProgram
        GLES30.glUseProgram(p)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "pictSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "center"), surfW / 2f, surfH / 2f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "viewHeight"), surfH.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "r"), g.radius)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ex"), g.east[0], g.east[1], g.east[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ny"), g.north[0], g.north[1], g.north[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "fz"), g.toward[0], g.toward[1], g.toward[2])
        val f = o.from
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "oldR"), f.radius)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "oex"), f.east[0], f.east[1], f.east[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ony"), f.north[0], f.north[1], f.north[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ofz"), f.toward[0], f.toward[1], f.toward[2])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "tex"), 3)
        val np = g.polar
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "nMode"), if (np != null) 1 else 0)
        if (np != null) GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "nPol"), np[0], np[1], np[2], np[3])
        val op = f.polar
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "oMode"), if (op != null) 1 else 0)
        if (op != null) { GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "oPol"), op[0], op[1], op[2], op[3]); GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "oEdge"), op[4]) }
        GLES30.glBindVertexArray(fillQuadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    /** The sphere's own look: space around it, the ocean lit from the upper left (the picture's radial gradient) inside it, or with [rim] its edge as a thin line. */
    private fun drawDisc(g: GpuGlobe, rim: Boolean) {
        if (discProgram == 0) { discProgram = link(FILL_VERTEX, DISC_FRAGMENT); if (discProgram == 0) return fail("sphere shader did not build") }
        val p = discProgram
        GLES30.glUseProgram(p)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "pictSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "center"), surfW / 2f, surfH / 2f)
        val dark = g.backdrop == 2
        fun rgb(c: Int, name: String, a: Float = 1f) = GLES30.glUniform4f(GLES30.glGetUniformLocation(p, name), ((c shr 16) and 255) / 255f * a, ((c shr 8) and 255) / 255f * a, (c and 255) / 255f * a, a)
        rgb(if (dark) 0xFF2B5278.toInt() else 0xFFD6E8F7.toInt(), "ocean0"); rgb(if (dark) 0xFF10263D.toInt() else 0xFFA9C8E4.toInt(), "ocean1"); rgb(if (dark) 0xFF08121F.toInt() else 0xFF7FA6CB.toInt(), "ocean2")
        rgb(if (dark) 0xFF070B14.toInt() else 0xFFE8EDF3.toInt(), "space")
        rgb(if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), "rimColor", 0.4f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "r"), g.radius)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "viewHeight"), surfH.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "rimWidth"), maxOf(1.5f, minOf(surfW, surfH) / 800f))
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "rim"), if (rim) 1 else 0)
        GLES30.glBindVertexArray(fillQuadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    /** A filled area on the globe (even-odd): the rings' fans mark the stencil (a place on the far side sits on the limb), then a quad over the view is colored where the mark is set. */
    private fun drawSphereFill(i: Int, l: GpuLayer, g: GpuGlobe) {
        if (sphereFillProgram == 0) { sphereFillProgram = link(SPHERE_FILL_VERTEX, FRAGMENT); if (sphereFillProgram == 0) return fail("sphere fill shader did not build") }
        globeUniforms(sphereFillProgram, g)
        GLES30.glEnable(GLES30.GL_STENCIL_TEST); GLES30.glStencilMask(0xFF)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glStencilFunc(GLES30.GL_ALWAYS, 0, 0xFF); GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_INVERT)
        GLES30.glEnable(0x8D69)
        GLES30.glBindVertexArray(vao[i])
        GLES30.glDrawElements(GLES30.GL_TRIANGLE_FAN, counts[i], GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisable(0x8D69)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0, 0xFF); GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP)
        val a = (l.argb ushr 24) / 255f
        if (a > 0f) {
            GLES30.glUseProgram(fillProgram)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "viewSize"), surfW.toFloat(), surfH.toFloat())
            GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "pictSize"), surfW.toFloat(), surfH.toFloat())
            GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "center"), surfW / 2f, surfH / 2f)
            GLES30.glUniform4f(GLES30.glGetUniformLocation(fillProgram, "color"), ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)
            GLES30.glBindVertexArray(fillQuadVao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
        if (l.clip != 1) endClip()
    }

    /** Diagonal lines over the area the fill before marked (the stencil), fixed to the screen as the picture's hatch is to its pixels. */
    private fun drawHatch(l: GpuLayer) {
        if (hatchProgram == 0) { hatchProgram = link(FILL_VERTEX, HATCH_FRAGMENT); if (hatchProgram == 0) return fail("hatch shader did not build") }
        GLES30.glUseProgram(hatchProgram)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(hatchProgram, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(hatchProgram, "pictSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(hatchProgram, "center"), surfW / 2f, surfH / 2f)
        val a = (l.argb ushr 24) / 255f
        GLES30.glUniform4f(GLES30.glGetUniformLocation(hatchProgram, "color"), ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(hatchProgram, "gap"), l.hatchGap)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(hatchProgram, "lineWidth"), l.widthPx)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(hatchProgram, "kind"), l.hatch)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(hatchProgram, "viewHeight"), surfH.toFloat())
        GLES30.glBindVertexArray(fillQuadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        if (l.clip == 3) endClip()
    }

    /**
     * The wind particles, after webgl-wind: (1) a pass over the places texture moves every particle by the wind and starts some again at random on the part of the
     * map on screen; (2) the trails' picture of the last frame is copied a little fainter; (3) the particles are drawn into it as points; (4) it goes over the map.
     * The trails start over when the view moves (they are a picture of the screen) or the wind changes.
     */
    private fun drawParticles(pt: GpuParticles, t: GpuTransform) {
        val w = pt.wind
        val pictW = t.fitW * t.scale; val pictH = t.fitH * t.scale
        if (pictW < 1f || pictH < 1f || surfW == 0 || surfH == 0) return
        if (pUpdate == 0) {
            pUpdate = link(P_QUAD_VERTEX, P_UPDATE_FRAGMENT); pDraw = link(P_DRAW_VERTEX, P_DRAW_FRAGMENT); pScreenProg = link(P_QUAD_VERTEX, P_SCREEN_FRAGMENT)
            if (pUpdate == 0 || pDraw == 0 || pScreenProg == 0) return fail("particle shaders did not build")
        }
        val side = simplemodelview.WindParticleSettings.SIDE
        if (pState[0] == 0) {
            // the places: random bytes, so the particles start spread out (those off screen start again on it in the first frame)
            GLES30.glGenTextures(2, pState, 0); GLES30.glGenFramebuffers(2, pStateFbo, 0)
            val bytes = ByteArray(side * side * 4).also { pRandom.nextBytes(it) }
            for (k in 0..1) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pState[k])
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, side, side, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(bytes.size).put(bytes).also { it.rewind() })
                nearest()
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pStateFbo[k])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, pState[k], 0)
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }
        if (pWindFor !== w) {
            if (pWindTex == 0) { val a = IntArray(1); GLES30.glGenTextures(1, a, 0); pWindTex = a[0] }
            val pairs = w.viewPairs(NO_DATA)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pWindTex)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, w.cols, w.rows, 0, GLES30.GL_RG, GLES30.GL_FLOAT,
                ByteBuffer.allocateDirect(pairs.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(pairs); it.rewind() })
            nearest()
            pWindFor = w; pWindW = w.cols; pWindH = w.rows; pViewKey = null
        }
        if (pScreenW != surfW || pScreenH != surfH) {
            if (pScreen[0] == 0) { GLES30.glGenTextures(2, pScreen, 0); GLES30.glGenFramebuffers(2, pScreenFbo, 0) }
            for (k in 0..1) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pScreen[k])
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, surfW, surfH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                nearest()
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pScreenFbo[k])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, pScreen[k], 0)
            }
            pScreenW = surfW; pScreenH = surfH; pViewKey = null
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST); GLES30.glDisable(GLES30.GL_STENCIL_TEST)
        // the trails are a picture of the screen: a moved view starts them again
        val key = "${t.scale}|${t.offX}|${t.offY}|${t.fitW}|${t.fitH}"
        if (key != pViewKey) {
            for (k in 0..1) { GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pScreenFbo[k]); GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT) }
            pViewKey = key
        }
        val now = System.nanoTime()
        val dt = if (lastStep == 0L) 1f / 30f else ((now - lastStep) / 1e9f).coerceIn(0f, 0.1f)
        lastStep = now
        val left = t.viewW / 2f + t.offX - pictW / 2f; val top = t.viewH / 2f + t.offY - pictH / 2f
        val vl = ((0f - left) / pictW).coerceIn(0f, 1f); val vt = ((0f - top) / pictH).coerceIn(0f, 1f)
        val vr = ((surfW - left) / pictW).coerceIn(0f, 1f); val vb = ((surfH - top) / pictH).coerceIn(0f, 1f)
        val count = simplemodelview.WindParticleSettings.countFor((vr - vl) * pictW, (vb - vt) * pictH, pt.density, pt.size)
        GLES30.glBindVertexArray(quadVao)
        // (2 first) the last frame's trails, a little fainter, into the other picture
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pScreenFbo[1 - pCur]); GLES30.glViewport(0, 0, surfW, surfH)
        GLES30.glUseProgram(pScreenProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pScreen[pCur])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pScreenProg, "screen"), 3)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pScreenProg, "opacity"), simplemodelview.WindParticleSettings.fade(pt.trail))
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        // the frame's move in small steps, each (1) moving the particles and (3) drawing them, so a fast one leaves a line
        val pointSize = maxOf(1.5f, resources.displayMetrics.density * simplemodelview.WindParticleSettings.sizeDp(pt.size))
        val stepPx = maxOf(simplemodelview.WindParticleSettings.STEP_PX, pointSize * 0.75f)
        val steps = Math.ceil((pt.maxSpeed * pt.pxPerUnit * dt / stepPx).toDouble()).toInt().coerceIn(1, simplemodelview.WindParticleSettings.MAX_STEPS)
        val h = dt / steps
        val a = (pt.argb ushr 24) / 255f / steps * (if (pt.bySpeed) 0.6f else 1f)      // (colored by speed: a little fainter, so the field under them still reads; a particle adds the same ink a frame however many steps it is cut into: a slow one is not drawn darker)
        repeat(steps) {
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pStateFbo[1 - pFrom]); GLES30.glViewport(0, 0, side, side)
            GLES30.glUseProgram(pUpdate)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pState[pFrom])
            GLES30.glActiveTexture(GLES30.GL_TEXTURE4); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pWindTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(pUpdate, "state"), 3); GLES30.glUniform1i(GLES30.glGetUniformLocation(pUpdate, "wind"), 4)
            GLES30.glUniform2i(GLES30.glGetUniformLocation(pUpdate, "windSize"), pWindW, pWindH)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(pUpdate, "stepSize"), h * pt.pxPerUnit / pictW, h * pt.pxPerUnit / pictH)
            GLES30.glUniform4f(GLES30.glGetUniformLocation(pUpdate, "visible"), vl, vt, vr, vb)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pUpdate, "seed"), pRandom.nextFloat())
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pUpdate, "drop"), simplemodelview.WindParticleSettings.DROP / steps)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pUpdate, "dropBump"), simplemodelview.WindParticleSettings.DROP_BUMP / steps)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pUpdate, "maxSpeed"), pt.maxSpeed)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            pFrom = 1 - pFrom
            GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pScreenFbo[1 - pCur]); GLES30.glViewport(0, 0, surfW, surfH)
            GLES30.glUseProgram(pDraw)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pState[pFrom])
            GLES30.glUniform1i(GLES30.glGetUniformLocation(pDraw, "state"), 3)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(pDraw, "wind"), 4); GLES30.glUniform2i(GLES30.glGetUniformLocation(pDraw, "windSize"), pWindW, pWindH)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(pDraw, "side"), side)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(pDraw, "viewSize"), surfW.toFloat(), surfH.toFloat())
            GLES30.glUniform2f(GLES30.glGetUniformLocation(pDraw, "pictSize"), pictW, pictH)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(pDraw, "center"), t.viewW / 2f + t.offX, t.viewH / 2f + t.offY)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pDraw, "pointSize"), pointSize); GLES30.glUniform1i(GLES30.glGetUniformLocation(pDraw, "bySpeed"), if (pt.bySpeed) 1 else 0)
            GLES30.glUniform4f(GLES30.glGetUniformLocation(pDraw, "color"), ((pt.argb shr 16) and 255) / 255f * a, ((pt.argb shr 8) and 255) / 255f * a, (pt.argb and 255) / 255f * a, a)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, count)
        }
        pCur = 1 - pCur
        // (4) the trails over the map
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); GLES30.glViewport(0, 0, surfW, surfH)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(pScreenProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pScreen[pCur])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pScreenProg, "opacity"), 1f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun nearest() {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun endClip() { GLES30.glStencilMask(0xFF); GLES30.glClear(GLES30.GL_STENCIL_BUFFER_BIT); GLES30.glDisable(GLES30.GL_STENCIL_TEST) }

    /** A filled area (even-odd): its triangle fans mark the stencil, then a quad over the picture is colored where the mark is set; a hatch may follow, clipped to the same mark. */
    private fun drawFill(i: Int, l: GpuLayer, t: GpuTransform) {
        GLES30.glUseProgram(fillProgram)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "pictSize"), t.fitW * t.scale, t.fitH * t.scale)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(fillProgram, "center"), t.viewW / 2f + t.offX, t.viewH / 2f + t.offY)
        GLES30.glEnable(GLES30.GL_STENCIL_TEST); GLES30.glStencilMask(0xFF)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glStencilFunc(GLES30.GL_ALWAYS, 0, 0xFF); GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_INVERT)
        GLES30.glEnable(0x8D69)    // (GL_PRIMITIVE_RESTART_FIXED_INDEX: the rings are one fan each)
        GLES30.glBindVertexArray(vao[i])
        GLES30.glDrawElements(GLES30.GL_TRIANGLE_FAN, counts[i], GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisable(0x8D69)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0, 0xFF); GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP)
        val a = (l.argb ushr 24) / 255f
        if (a > 0f) {
            GLES30.glUniform4f(GLES30.glGetUniformLocation(fillProgram, "color"), ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)
            GLES30.glBindVertexArray(fillQuadVao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
        if (l.clip != 1) endClip()
    }

    /** The names: one quad a glyph from the atlas, anchored at the place by the transform, sized in screen pixels. */
    private fun drawText(slot: Int, l: GpuTextLayer, atlasSize: Float, t: GpuTransform) {
        if (l.labels.isEmpty()) return
        var a = atlas
        // (the letters are drawn once and scaled a little: names grow with the zoom, and drawing them anew for every size held the screen too)
        if (a == null || atlasSize > a.sizePx || atlasSize < a.sizePx * 0.8f) {
            a = GlyphAtlas(if (a == null) atlasSize else atlasSize * 1.1f); atlas = a; for (sl in textSlots) sl.layer = null
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTex)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, a.width, a.height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, a.rgba)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        }
        while (textSlots.size <= slot) { val v = IntArray(1); val b = IntArray(1); GLES30.glGenVertexArrays(1, v, 0); GLES30.glGenBuffers(1, b, 0); textSlots += TextSlot(v[0], b[0]) }
        val sl = textSlots[slot]
        if (sl.layer !== l) {
            val data = a.instances(l)
            val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(data) }
            GLES30.glBindVertexArray(sl.vao); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, sl.vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, 44, 0); GLES30.glVertexAttribDivisor(0, 1)
            GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 44, 16); GLES30.glVertexAttribDivisor(1, 1)
            GLES30.glEnableVertexAttribArray(2); GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, 44, 24); GLES30.glVertexAttribDivisor(2, 1)
            GLES30.glEnableVertexAttribArray(3); GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, 44, 40); GLES30.glVertexAttribDivisor(3, 1)
            sl.count = data.size / 11
            sl.layer = l
        }
        val p = textProgram
        GLES30.glUseProgram(p)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "pictSize"), t.fitW * t.scale, t.fitH * t.scale)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "center"), t.viewW / 2f + t.offX, t.viewH / 2f + t.offY)
        if (l.sphere) globeUniforms(p, curGlobe ?: return)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "onSphere"), if (l.sphere) 1 else 0)
        fun premult(c: Int, uniform: String) { val al = (c ushr 24) / 255f; GLES30.glUniform4f(GLES30.glGetUniformLocation(p, uniform), ((c shr 16) and 255) / 255f * al, ((c shr 8) and 255) / 255f * al, (c and 255) / 255f * al, al) }
        premult(l.ink, "ink"); premult(l.halo, "halo")
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "atlas"), 2)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTex)
        GLES30.glBindVertexArray(sl.vao)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, sl.count)
        GLES30.glBindVertexArray(0)
    }

    /**
     * A grid's values as the texture takes them (no data for NaN). Copied a block at a time: one value at a time took most of the hand-over of a new grid, which is the
     * pause felt on a big pan or zoom.
     */
    private fun cellsFor(values: FloatArray): ByteBuffer {
        val bytes = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
        val floats = bytes.asFloatBuffer()
        val block = FloatArray(minOf(16384, values.size))
        var at = 0
        while (at < values.size) {
            val n = minOf(block.size, values.size - at)
            System.arraycopy(values, at, block, 0, n)
            for (i in 0 until n) if (block[i].isNaN()) block[i] = NO_DATA
            floats.put(block, 0, n)
            at += n
        }
        return bytes
    }

    /** The field: one quad over the picture; each pixel looks up the value of its place in the grid (the core's rule: between cells smooth, nearest across families or gaps) and its color in the table. */
    /** One field: its own two textures (the values, the color table), made when the field is new; the shader draws it over the picture (or its part of it). */
    /**
     * Textures for a field that has none: those of the field longest out of view, or new ones while a globe's fields fit in [FIELD_CELLS]. The radar globe goes back and forth
     * between its wide and its sharp grids, and sending all of them again at each change held the screen up.
     */
    private fun texturesFor(f: GpuField): FieldTex {
        val free = fieldTex.filter { it.used != frameNo }.minByOrNull { if (it.field.get() == null) -1L else it.used }
        val fits = f.sphere != null && fieldTex.sumOf { it.cells.toLong() } + f.values.size <= FIELD_CELLS
        val e = if (free != null && (!fits || free.field.get() == null)) free
            else FieldTex(IntArray(3).also { GLES30.glGenTextures(3, it, 0) }, java.lang.ref.WeakReference(f), 0, 0L).also { fieldTex += it }
        e.field = java.lang.ref.WeakReference(f); e.cells = f.values.size; e.used = frameNo
        return e
    }

    private fun drawField(f: GpuField, t: GpuTransform) {
        val ready1 = fieldTex.firstOrNull { it.field.get() === f }
        val tex = (ready1 ?: texturesFor(f)).ids
        if (ready1 == null) {
            val uploadStart = System.nanoTime()
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R32F, f.gridCols, f.gridRows, 0, GLES30.GL_RED, GLES30.GL_FLOAT,
                cellsFor(f.values))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[1])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, f.stops.size / 4, 1, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT,
                ByteBuffer.allocateDirect(f.stops.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(f.stops); it.rewind() })
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            f.lut?.let { l ->
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[2])
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, l.lonCount, l.latCount, 0, GLES30.GL_RG, GLES30.GL_FLOAT,
                    ByteBuffer.allocateDirect(l.cells.size * 4).order(ByteOrder.nativeOrder()).also { b -> b.asFloatBuffer().put(l.cells); b.rewind() })
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            }
            Timings.record("gpu field", (System.nanoTime() - uploadStart) / 1_000_000)      // (the new field's textures; a pan or zoom costs none of this)
        }
        val geo = f.sphere
        val px0 = if (geo != null) 0f else t.viewW / 2f + t.offX - t.fitW * t.scale / 2f; val py0 = if (geo != null) 0f else t.viewH / 2f + t.offY - t.fitH * t.scale / 2f
        val pw = if (geo != null) surfW.toFloat() else t.fitW * t.scale; val ph = if (geo != null) surfH.toFloat() else t.fitH * t.scale
        val d = if (geo != null) null else f.dst
        val x0 = if (d != null) px0 + d[0] * pw else px0; val x1 = if (d != null) px0 + d[2] * pw else px0 + pw
        val y0 = if (d != null) py0 + d[1] * ph else py0; val y1 = if (d != null) py0 + d[3] * ph else py0 + ph
        val g = curGlobe
        if (geo != null && g == null) return
        val p = if (geo != null) globeFieldProgram else fieldProgram
        GLES30.glUseProgram(p)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "viewSize"), surfW.toFloat(), surfH.toFloat())
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "rect"), x0, y0, x1, y1)
        if (geo != null && g != null) {
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ex"), g.east[0], g.east[1], g.east[2])
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "ny"), g.north[0], g.north[1], g.north[2])
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "fz"), g.toward[0], g.toward[1], g.toward[2])
            GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "radius"), g.radius)
            polarUniforms(p, g)
            GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "geo"), geo[0], geo[1], geo[2], geo[3])
            val l = f.lut
            GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "wrapX"), if (l == null && Math.abs(geo[3] * f.gridCols) >= 359f) 1 else 0)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "useLut"), if (l != null) 1 else 0)
            if (l != null) {
                GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "lutBox"), l.lat0, l.lon0, l.step, 0f)
                GLES30.glUniform2i(GLES30.glGetUniformLocation(p, "lutSize"), l.lonCount, l.latCount)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "lut"), 2)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[2])
            }
        }
        // a grid of its own over part of the picture shows all its cells; the picture's own grid shows the cells of the view
        if (d != null) GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "cells"), 0f, 0f, f.gridCols.toFloat(), f.gridRows.toFloat())
        else GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "cells"), f.col0.toFloat(), f.row0.toFloat(), f.cols.toFloat(), f.rows.toFloat())
        GLES30.glUniform2i(GLES30.glGetUniformLocation(p, "gridSize"), f.gridCols, f.gridRows)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "scale"), f.factor, f.offset, f.hideBelow, f.alpha)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "stopCount"), f.stops.size / 4)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "banded"), if (f.paintball) 2 else if (f.categorical) 3 else if (f.banded) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "smoothing"), if (f.smooth) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "effect"), f.effect)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "ceiling"), f.hideAbove)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "pxUV"), 1f / maxOf(1f, x1 - x0), 1f / maxOf(1f, y1 - y0))
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "values"), 0); GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "table"), 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[1])
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun link(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type); GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
            val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) { android.util.Log.w("GpuMap", GLES30.glGetShaderInfoLog(s)); return 0 }
            return s
        }
        val v = compile(GLES30.GL_VERTEX_SHADER, vs); val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return 0
        val p = GLES30.glCreateProgram(); GLES30.glAttachShader(p, v); GLES30.glAttachShader(p, f); GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        return if (ok[0] == 0) 0 else p
    }

    fun release() { handler.post { stop(); thread.quitSafely() } }

    private companion object {
        /** The most grid cells kept on the GPU for a globe, shown or not (48 MB). */
        const val FIELD_CELLS = 12_000_000L
        /** The time between particle frames (about 30 a second). */
        const val FRAME_MS = 33L
        const val IDLE_NS = 14_000_000L      // (a frame started longer ago than this: the GPU is idle)
        // the wind particles (after mapbox/webgl-wind, ISC license): a quad over the whole target, with uv 0..1
        const val P_QUAD_VERTEX = """#version 300 es
out vec2 uv;
void main() {
    vec2 c = vec2(float(gl_VertexID % 2), float(gl_VertexID / 2));
    uv = c;
    gl_Position = vec4(c * 2.0 - 1.0, 0.0, 1.0);
}"""
        // one texel a particle: its place (picture fractions, y down) in two bytes a coordinate, as webgl-wind keeps it; moved by the wind (u and v along the grid,
        // v north, so up the picture), started again at random on the part of the map on screen, where there is no wind, and now and then anyway
        const val P_UPDATE_FRAGMENT = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D state;
uniform sampler2D wind;
uniform ivec2 windSize;
uniform vec2 stepSize;
uniform vec4 visible;
uniform float seed;
uniform float drop;
uniform float dropBump;
uniform float maxSpeed;
in vec2 uv;
out vec4 outColor;
const vec3 rc = vec3(12.9898, 78.233, 4375.85453);
float rand(vec2 co) { float t = dot(rc.xy, co); return fract(sin(t) * (rc.z + t)); }
bool bad(float v) { return v != v || v < -1.0e30; }
vec2 w(int c, int r) { return texelFetch(wind, ivec2(clamp(c, 0, windSize.x - 1), clamp(r, 0, windSize.y - 1)), 0).rg; }
void main() {
    vec4 c = texelFetch(state, ivec2(gl_FragCoord.xy), 0);
    vec2 pos = vec2(c.r / 255.0 + c.b, c.g / 255.0 + c.a);
    float column = pos.x * float(windSize.x) - 0.5;
    float row = float(windSize.y) - pos.y * float(windSize.y) - 0.5;
    bool reset = pos.x < visible.x || pos.x > visible.z || pos.y < visible.y || pos.y > visible.w
        || column < 0.0 || row < 0.0 || column > float(windSize.x - 1) || row > float(windSize.y - 1);
    vec2 vel = vec2(0.0);
    if (!reset) {
        int c0 = max(0, min(int(column), windSize.x - 2)), r0 = max(0, min(int(row), windSize.y - 2));
        float fx = column - float(c0), fy = row - float(r0);
        vec2 a = w(c0, r0), b = w(c0 + 1, r0), e = w(c0, r0 + 1), d = w(c0 + 1, r0 + 1);
        if (bad(a.x) || bad(b.x) || bad(e.x) || bad(d.x)) reset = true;
        else vel = mix(mix(a, b, fx), mix(e, d, fx), fy);
    }
    vec2 sd = (pos + uv) * (seed + 1.0);
    float fast = clamp(length(vel) / maxSpeed, 0.0, 1.0);
    if (rand(sd + 1.3) < drop + fast * dropBump) reset = true;
    vec2 np = reset ? visible.xy + vec2(rand(sd + 2.1), rand(sd + 3.7)) * (visible.zw - visible.xy) : pos + vec2(vel.x * stepSize.x, -vel.y * stepSize.y);
    np = clamp(np, 0.0, 0.99998);
    outColor = vec4(fract(np * 255.0), floor(np * 255.0) / 255.0);
}"""
        // a particle: its place from the texture, on the screen by the map's transform
        const val P_DRAW_VERTEX = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D state;
uniform int side;
uniform vec2 viewSize;
uniform vec2 pictSize;
uniform vec2 center;
uniform float pointSize;
uniform sampler2D wind;
uniform ivec2 windSize;
out float ink;
out float speed;
void main() {
    ink = 1.0; speed = 0.0;
    vec4 c = texelFetch(state, ivec2(gl_VertexID % side, gl_VertexID / side), 0);
    vec2 pos = vec2(c.r / 255.0 + c.b, c.g / 255.0 + c.a);
    vec2 p = center + (pos - 0.5) * pictSize;
    gl_PointSize = pointSize;
    // a particle just started where there is no wind (off a model's area) is not drawn: it starts again next step
    vec2 here = texelFetch(wind, ivec2(clamp(int(pos.x * float(windSize.x)), 0, windSize.x - 1), clamp(windSize.y - 1 - int(pos.y * float(windSize.y)), 0, windSize.y - 1)), 0).rg;
    if (here.x != here.x || here.x < -1.0e30) { gl_Position = vec4(2.0, 2.0, 0.0, 1.0); return; }
    // nearly calm air carries a particle almost nowhere, so it would pile up as a dot: fainter the slower (a light surface wind at night)
    speed = length(here);
    ink = smoothstep(1.0, 8.0, speed);
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        const val P_DRAW_FRAGMENT = """#version 300 es
precision highp float;
uniform vec4 color;
uniform int bySpeed;
in float ink;
in float speed;
out vec4 outColor;
// the wind speed (knots) as a color: blue, teal, green, yellow, orange, red, magenta, purple (dark enough to read on the light map, bright enough on the dark)
vec3 ramp(float s) {
    vec3 c0 = vec3(0.23, 0.44, 0.85), c1 = vec3(0.12, 0.65, 0.79), c2 = vec3(0.18, 0.70, 0.35), c3 = vec3(0.85, 0.76, 0.12);
    vec3 c4 = vec3(0.93, 0.54, 0.11), c5 = vec3(0.88, 0.20, 0.17), c6 = vec3(0.76, 0.10, 0.55), c7 = vec3(0.48, 0.18, 0.76);
    if (s < 10.0) return mix(c0, c1, s / 10.0);
    if (s < 20.0) return mix(c1, c2, (s - 10.0) / 10.0);
    if (s < 30.0) return mix(c2, c3, (s - 20.0) / 10.0);
    if (s < 40.0) return mix(c3, c4, (s - 30.0) / 10.0);
    if (s < 55.0) return mix(c4, c5, (s - 40.0) / 15.0);
    if (s < 75.0) return mix(c5, c6, (s - 55.0) / 20.0);
    return mix(c6, c7, clamp((s - 75.0) / 25.0, 0.0, 1.0));
}
void main() { outColor = (bySpeed == 1 ? vec4(ramp(speed) * color.a, color.a) : color) * ink; }"""
        // the trails' picture, at an opacity (rounded down a step, so faint trails end instead of lingering, as webgl-wind does)
        const val P_SCREEN_FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D screen;
uniform float opacity;
in vec2 uv;
out vec4 outColor;
void main() { outColor = floor(255.0 * texture(screen, uv) * opacity) / 255.0; }"""
        // one segment per instance; the four corners of its quad come from the vertex number; the transform is applied here, per frame
        const val VERTEX = """#version 300 es
layout(location = 0) in vec4 seg;
layout(location = 1) in vec4 off;
uniform vec2 viewSize;
uniform vec2 pictSize;
uniform vec2 center;
uniform float halfWidth;
vec2 toPx(vec2 f) { return center + (f - 0.5) * pictSize; }
void main() {
    vec2 a = toPx(seg.xy) + off.xy;
    vec2 b = toPx(seg.zw) + off.zw;
    vec2 d = b - a;
    float len = length(d);
    vec2 dir = len > 0.0001 ? d / len : vec2(1.0, 0.0);
    vec2 n = vec2(-dir.y, dir.x);
    bool atA = gl_VertexID < 2;
    float side = (gl_VertexID % 2 == 0) ? -1.0 : 1.0;
    vec2 p = (atA ? a : b) + n * side * halfWidth + dir * (atA ? -halfWidth : halfWidth);
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        // the field: a quad over the picture (rect in pixels); uv runs 0..1 over it, y down
        const val FIELD_VERTEX = """#version 300 es
precision highp float;
uniform vec2 viewSize;
uniform vec4 rect;
out vec2 uv;
void main() {
    vec2 c = vec2(float(gl_VertexID % 2), float(gl_VertexID / 2));
    vec2 p = mix(rect.xy, rect.zw, c);
    uv = c;
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        const val NO_DATA = -3.0e38f
        const val FIELD_FRAGMENT = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D values;
uniform sampler2D table;
uniform vec4 cells;      // col0, row0, cols, rows of the picture in the grid
uniform ivec2 gridSize;
uniform vec4 scale;      // factor, offset, hide below, opacity
uniform int stopCount;
uniform int banded;
uniform int smoothing;
uniform int effect;      // 0 plain, 1 black edge and white halo, 2 a pixel thicker
uniform float ceiling;   // shown values above this are not drawn
uniform vec2 pxUV;       // one screen pixel in uv
in vec2 uv;
out vec4 outColor;
vec4 colorAt(vec2 q);
float at(int c, int r) { return texelFetch(values, ivec2(clamp(c, 0, gridSize.x - 1), clamp(r, 0, gridSize.y - 1)), 0).r; }
bool bad(float v) { return v != v || v < -1.0e30; }       // (no data is a huge negative number as well as NaN: some GPUs' compilers drop the v != v test)
vec4 colorAt(vec2 q) {
    // cell centers are whole numbers; row 0 is the south edge, the picture's top is its north
    float column = cells.x + q.x * cells.z - 0.5;
    float row = cells.y + cells.w - q.y * cells.w - 0.5;
    if (column < 0.0 || row < 0.0 || column > float(gridSize.x - 1) || row > float(gridSize.y - 1)) { return vec4(0.0); }
    float raw;
    if (smoothing == 0 || banded >= 2) {
        raw = at(int(floor(column + 0.5)), int(floor(row + 0.5)));
    } else {
        float cc = clamp(column, 0.0, float(gridSize.x) - 1.0), rr = clamp(row, 0.0, float(gridSize.y) - 1.0);
        int c0 = min(int(cc), gridSize.x - 2), r0 = min(int(rr), gridSize.y - 2);
        float fx = cc - float(c0), fy = rr - float(r0);
        float a = at(c0, r0), b = at(c0 + 1, r0), c = at(c0, r0 + 1), d = at(c0 + 1, r0 + 1);
        bool apart = abs(a - b) > 500000.0 || abs(a - c) > 500000.0 || abs(a - d) > 500000.0;
        if (apart || bad(a) || bad(b) || bad(c) || bad(d)) raw = fx < 0.5 ? (fy < 0.5 ? a : c) : (fy < 0.5 ? b : d);
        else raw = (a * (1.0 - fx) + b * fx) * (1.0 - fy) + (c * (1.0 - fx) + d * fx) * fy;
    }
    if (bad(raw)) { return vec4(0.0); }
    if (banded == 2) {      // a member paintball: the cell's mask of members, each painted over the ones before it
        int mask = int(raw) & 8191;          // (bits 13 and up say which extra members were there: not colors)
        if (mask <= 0) { return vec4(0.0); }
        vec3 acc = vec3(1.0);
        for (int b = 0; b < 13; b++) { if ((mask & (1 << b)) != 0) acc = mix(acc, texelFetch(table, ivec2(b, 0), 0).yzw, 0.55); }
        return vec4(acc * scale.w, scale.w);
    }
    if (banded == 3) {      // codes: a stop within half a unit of the shown value, else nothing (the style's opacity still applies)
        float code = raw * scale.x + scale.y;
        for (int i = 0; i < stopCount; i++) {
            vec4 st = texelFetch(table, ivec2(i, 0), 0);
            if (abs(code - st.x) < 0.5) return vec4(st.yzw * scale.w, scale.w);
        }
        return vec4(0.0);
    }
    float shown = raw * scale.x + scale.y;
    if (shown < scale.z || shown > ceiling) { return vec4(0.0); }
    vec4 first = texelFetch(table, ivec2(0, 0), 0);
    vec3 rgb;
    if (banded == 1) {
        if (shown < first.x - 1e-9) { return vec4(0.0); }
        int band = 0;
        for (int i = 1; i < stopCount; i++) { if (shown >= texelFetch(table, ivec2(i, 0), 0).x - 1e-9) band = i; else break; }
        rgb = texelFetch(table, ivec2(band, 0), 0).yzw;
    } else if (shown <= first.x) {
        rgb = first.yzw;
    } else {
        rgb = texelFetch(table, ivec2(stopCount - 1, 0), 0).yzw;
        for (int i = 1; i < stopCount; i++) {
            vec4 hi = texelFetch(table, ivec2(i, 0), 0);
            if (shown <= hi.x) {
                vec4 lo = texelFetch(table, ivec2(i - 1, 0), 0);
                rgb = mix(lo.yzw, hi.yzw, (shown - lo.x) / (hi.x - lo.x));
                break;
            }
        }
    }
    return vec4(rgb * scale.w, scale.w);
}
void main() {
    vec4 c = colorAt(uv);
    if (effect == 1) {
        if (c.a > 0.0) {
            // the shape's own border pixels: black
            bool edge = colorAt(uv + vec2(pxUV.x, 0.0)).a == 0.0 || colorAt(uv - vec2(pxUV.x, 0.0)).a == 0.0 || colorAt(uv + vec2(0.0, pxUV.y)).a == 0.0 || colorAt(uv - vec2(0.0, pxUV.y)).a == 0.0;
            if (edge) c = vec4(0.0, 0.0, 0.0, c.a);
        } else {
            // clear pixels within two pixels of a shape: the white halo
            bool near = false;
            for (int k = 0; k < 8 && !near; k++) {
                float a = float(k) * 0.785398;
                vec2 d = vec2(cos(a), sin(a));
                near = colorAt(uv + d * pxUV * 1.5).a > 0.0 || colorAt(uv + d * pxUV * 3.0).a > 0.0;
            }
            if (near) c = vec4(0.92, 0.92, 0.92, 0.92);
        }
    } else if (effect == 2 && c.a == 0.0) {
        vec4 n = colorAt(uv + vec2(pxUV.x, 0.0));
        if (n.a == 0.0) n = colorAt(uv - vec2(pxUV.x, 0.0));
        if (n.a == 0.0) n = colorAt(uv + vec2(0.0, pxUV.y));
        if (n.a == 0.0) n = colorAt(uv - vec2(0.0, pxUV.y));
        c = n;
    }
    outColor = c;
}"""
        /** The field's shader for the globe: the same colors, but each pixel finds its place on the sphere (the camera's axes, orthographic) and from it the grid cell of a latitude / longitude grid. */
        val GLOBE_FIELD_FRAGMENT: String = run {
            fun swap(s: String, a: String, b: String): String { check(s.contains(a)) { "globe field shader: ${a.take(40)}" }; return s.replace(a, b) }
            var s = FIELD_FRAGMENT
            s = swap(s, "uniform vec2 pxUV;       // one screen pixel in uv", "uniform vec2 pxUV;\nuniform vec2 viewSize;\nuniform vec3 ex;\nuniform vec3 ny;\nuniform vec3 fz;\nuniform float radius;\nuniform vec4 geo;   // lat and lon of cell (0, 0), degrees a row and a column\nuniform int wrapX;\nuniform int useLut;\nuniform vec4 lutBox;   // the table: latitude and longitude of its first point, the step in degrees\nuniform ivec2 lutSize;\nuniform sampler2D lut;")
            s = swap(s, "uniform float radius;", "uniform float radius;\nuniform int polarMode;\nuniform vec4 pol;\nuniform float polEdgeSz;")
            s = swap(s, "float at(int c, int r) { return texelFetch(values, ivec2(clamp(c, 0, gridSize.x - 1), clamp(r, 0, gridSize.y - 1)), 0).r; }",
                "float at(int c, int r) { int cc = wrapX == 1 ? ((c % gridSize.x) + gridSize.x) % gridSize.x : clamp(c, 0, gridSize.x - 1); return texelFetch(values, ivec2(cc, clamp(r, 0, gridSize.y - 1)), 0).r; }")
            s = swap(s, "    float column = cells.x + q.x * cells.z - 0.5;\n    float row = cells.y + cells.w - q.y * cells.w - 0.5;\n    if (column < 0.0 || row < 0.0 || column > float(gridSize.x - 1) || row > float(gridSize.y - 1)) { return vec4(0.0); }",
                """    vec2 sp = q * viewSize;
    float sx = (sp.x - viewSize.x * 0.5) / radius;
    float sy = (viewSize.y * 0.5 - sp.y) / radius;
    float rho2 = sx * sx + sy * sy;
    if (rho2 > 1.0) { return vec4(0.0); }
    vec3 P;
    if (polarMode == 0) P = sx * ex + sy * ny + sqrt(1.0 - rho2) * fz;
    else {
        float rho = sqrt(rho2);
        float colat = 2.0 * atan(rho * pol.w);
        float dl = rho < 1e-6 ? 0.0 : (pol.x > 0.0 ? atan(sx, -sy) : atan(sx, sy));
        float xp = sin(colat) * cos(dl); float yp = sin(colat) * sin(dl);
        P = vec3(xp * pol.y - yp * pol.z, xp * pol.z + yp * pol.y, pol.x * cos(colat));
    }
    float lat = degrees(asin(clamp(P.z, -1.0, 1.0)));
    float lon = degrees(atan(P.y, P.x));
    float column = mod(lon - geo.y, 360.0) / geo.w;
    float row = (lat - geo.x) / geo.z;
    if (useLut == 1) {
        vec2 t = vec2((lon - lutBox.y) / lutBox.z, (lat - lutBox.x) / lutBox.z);
        if (t.x < 0.0 || t.y < 0.0 || t.x > float(lutSize.x - 1) || t.y > float(lutSize.y - 1)) { return vec4(0.0); }
        ivec2 i0 = ivec2(min(int(t.x), lutSize.x - 2), min(int(t.y), lutSize.y - 2));
        vec2 fr = t - vec2(i0);
        vec2 a = texelFetch(lut, i0, 0).rg; vec2 b = texelFetch(lut, i0 + ivec2(1, 0), 0).rg;
        vec2 c = texelFetch(lut, i0 + ivec2(0, 1), 0).rg; vec2 d = texelFetch(lut, i0 + ivec2(1, 1), 0).rg;
        vec2 rc = mix(mix(a, b, fr.x), mix(c, d, fr.x), fr.y);
        column = rc.x; row = rc.y;
    }
    if (wrapX == 0 && (column < 0.0 || column > float(gridSize.x - 1))) { return vec4(0.0); }
    if (row < 0.0 || row > float(gridSize.y - 1)) { return vec4(0.0); }""")
            s = swap(s, "float cc = clamp(column, 0.0, float(gridSize.x) - 1.0), rr = clamp(row, 0.0, float(gridSize.y) - 1.0);\n        int c0 = min(int(cc), gridSize.x - 2), r0 = min(int(rr), gridSize.y - 2);",
                "float cc = wrapX == 1 ? column : clamp(column, 0.0, float(gridSize.x) - 1.0), rr = clamp(row, 0.0, float(gridSize.y) - 1.0);\n        int c0 = wrapX == 1 ? int(floor(cc)) : min(int(cc), gridSize.x - 2), r0 = min(int(rr), gridSize.y - 2);")
            s
        }
        const val TEXT_FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D atlas;
uniform vec4 ink;
uniform vec4 halo;
in vec2 uv;
out vec4 outColor;
void main() {
    vec2 t = texture(atlas, uv).rg;      // r: the glyph, g: the glyph and its outline
    outColor = ink * t.r + halo * t.g * (1.0 - t.r);
}"""
        // a filled area: points in picture fractions (the covering quad is 0..1)
        // a globe segment: two unit vectors, put on the screen by the camera's axes
        // the projection of the globe's shaders: the sphere seen from far (the camera's axes) or a polar stereographic map; a place hidden (the far side, beyond the map's edge) answers false
        const val PROJECT_GLSL = """
uniform vec2 center;
uniform float radius;
uniform vec3 ex;
uniform vec3 ny;
uniform vec3 fz;
uniform int polarMode;
uniform vec4 pol;
uniform float polEdgeSz;
vec2 polarRaw(vec3 P) {
    float sz = pol.x * P.z;
    float xp = P.x * pol.y + P.y * pol.z;
    float yp = -P.x * pol.z + P.y * pol.y;
    float k = radius / (pol.w * max(1.0 + sz, 0.001));
    return center + vec2(k * yp, pol.x > 0.0 ? k * xp : -k * xp);
}
bool toScreen(vec3 P, out vec2 s) {
    if (polarMode == 0) { s = center + radius * vec2(dot(P, ex), -dot(P, ny)); return dot(P, fz) > 0.0; }
    s = polarRaw(P);
    return pol.x * P.z >= polEdgeSz;
}"""
        const val TEXT_VERTEX = """#version 300 es
precision highp float;
layout(location = 0) in vec4 anchorOffset;   // anchor (picture fractions), offset of the quad's corner (pixels)
layout(location = 1) in vec2 quadSize;
layout(location = 2) in vec4 uvRect;
uniform vec2 viewSize;
layout(location = 3) in float anchorZ;       // a place on the globe: the anchor is then a unit vector (x, y, z)
uniform vec2 pictSize;
uniform int onSphere;
out vec2 uv;""" + PROJECT_GLSL + """
void main() {
    vec2 c = vec2(float(gl_VertexID % 2), float(gl_VertexID / 2));
    vec2 anchor = center + (anchorOffset.xy - 0.5) * pictSize;
    if (onSphere == 1 && !toScreen(vec3(anchorOffset.xy, anchorZ), anchor)) { uv = vec2(0.0); gl_Position = vec4(2.0, 2.0, 0.0, 1.0); return; }
    vec2 p = floor(anchor + anchorOffset.zw + c * quadSize + 0.5);   // whole pixels keep the glyphs sharp
    uv = mix(uvRect.xy, uvRect.zw, c);
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        const val GLOBE_VERTEX = """#version 300 es
precision highp float;
layout(location = 0) in vec3 pa;
layout(location = 1) in vec3 pb;
uniform vec2 viewSize;
uniform float halfWidth;
out float across;""" + PROJECT_GLSL + """
void main() {
    vec2 a; vec2 b;
    bool seenA = toScreen(pa, a); bool seenB = toScreen(pb, b);
    if (!seenA || !seenB) { across = 0.0; gl_Position = vec4(2.0, 2.0, 0.0, 1.0); return; }
    vec2 d = b - a;
    float len = length(d);
    vec2 dir = len > 0.0001 ? d / len : vec2(1.0, 0.0);
    vec2 n = vec2(-dir.y, dir.x);
    bool atA = gl_VertexID < 2;
    float side = (gl_VertexID % 2 == 0) ? -1.0 : 1.0;
    float reach = halfWidth + 0.5;                  // (half a pixel more: the edge is smoothed over it)
    across = side * reach;
    vec2 p = (atA ? a : b) + n * side * reach + dir * (atA ? -reach : reach);
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        // a barb's glyph on the globe: the place's unit vector, the glyph's points in pixels in a frame where the staff points along +x, and the wind there; the glyph is turned to
        // where the wind lies on the screen (north on the screen at that place, from the camera's axes; the flat map's rule)
        const val BARB_COMMON = """
layout(location = 0) in vec3 place;
layout(location = 1) in vec4 rel;
layout(location = 2) in vec4 extra;
uniform vec2 viewSize;
uniform float halfWidth;
uniform float upright;
out float across;""" + PROJECT_GLSL + """
vec2 putOn(vec2 r) {
    vec3 east = cross(vec3(0.0, 0.0, 1.0), place);
    float el = length(east);
    east = el > 1e-4 ? east / el : vec3(0.0, 1.0, 0.0);
    vec3 north = cross(place, east);
    vec2 a;
    toScreen(place, a);
    vec2 ns;
    if (polarMode == 0) ns = vec2(dot(north, ex), -dot(north, ny));
    else { vec2 b; toScreen(normalize(place + 0.002 * north), b); ns = b - a; }
    float nl = length(ns);
    ns = nl > 1e-5 ? ns / nl : vec2(0.0, -1.0);
    vec2 es = vec2(-ns.y, ns.x);
    float sx = extra.z * es.x + extra.w * ns.x;
    float sy = -(extra.z * es.y + extra.w * ns.y);
    vec2 t = upright > 0.5 ? vec2(1.0, 0.0) : normalize(vec2(-sx, sy));
    return a + vec2(t.x * r.x - t.y * r.y, t.y * r.x + t.x * r.y);
}
vec4 toClip(vec2 p) { return vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0); }"""
        const val BARB_VERTEX = """#version 300 es
precision highp float;""" + BARB_COMMON + """
void main() {
    vec2 seen;
    if (!toScreen(place, seen)) { across = 0.0; gl_Position = vec4(2.0, 2.0, 0.0, 1.0); return; }
    vec2 a = putOn(rel.xy);
    vec2 b = putOn(rel.zw);
    vec2 d = b - a;
    float len = length(d);
    vec2 dir = len > 0.0001 ? d / len : vec2(1.0, 0.0);
    vec2 n = vec2(-dir.y, dir.x);
    bool atA = gl_VertexID < 2;
    float side = (gl_VertexID % 2 == 0) ? -1.0 : 1.0;
    float reach = halfWidth + 0.5;
    across = side * reach;
    gl_Position = toClip((atA ? a : b) + n * side * reach + dir * (atA ? -reach : reach));
}"""
        const val BARB_FLAG_VERTEX = """#version 300 es
precision highp float;""" + BARB_COMMON + """
void main() {
    vec2 seen;
    if (!toScreen(place, seen)) { across = 0.0; gl_Position = vec4(2.0, 2.0, 0.0, 1.0); return; }
    across = 0.0;
    vec2 r = gl_VertexID == 0 ? rel.xy : (gl_VertexID == 1 ? rel.zw : extra.xy);
    gl_Position = toClip(putOn(r));
}"""
        // the globe's lines: the same color, the edges smoothed (a thin line at a shallow angle broke into dashes without it)
        const val GLOBE_FRAGMENT = """#version 300 es
precision highp float;
uniform vec4 color;
uniform float halfWidth;
in float across;
out vec4 outColor;
void main() { outColor = color * clamp(halfWidth + 0.5 - abs(across), 0.0, 1.0); }"""
        const val FILL_VERTEX = """#version 300 es
layout(location = 0) in vec2 pos;
uniform vec2 viewSize;
uniform vec2 pictSize;
uniform vec2 center;
void main() {
    vec2 p = center + (pos - 0.5) * pictSize;
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        // the earlier picture on the sphere: a pixel of the view finds its place on the sphere (the camera's axes, orthographic), and that place's pixel in the picture drawn for the old camera
        const val OVERLAY_FRAGMENT = """#version 300 es
precision highp float;
uniform vec2 viewSize;
uniform vec2 center;
uniform float viewHeight;
uniform float r;
uniform vec3 ex; uniform vec3 ny; uniform vec3 fz;
uniform int nMode; uniform vec4 nPol;
uniform float oldR;
uniform vec3 oex; uniform vec3 ony; uniform vec3 ofz;
uniform int oMode; uniform vec4 oPol; uniform float oEdge;
uniform sampler2D tex;
out vec4 outColor;
bool inverseOf(vec2 p, int mode, vec4 pl, float rad, vec3 xx, vec3 yy, vec3 zz, out vec3 P) {
    vec2 s = (p - center) / rad;
    float s2 = dot(s, s);
    P = vec3(0.0);
    if (s2 >= 1.0) return false;
    if (mode == 0) { P = s.x * xx - s.y * yy + sqrt(1.0 - s2) * zz; return true; }
    float rho = sqrt(s2);
    float colat = 2.0 * atan(rho * pl.w);
    float dl = rho < 1e-6 ? 0.0 : (pl.x > 0.0 ? atan(s.x, s.y) : atan(s.x, -s.y));
    float xp = sin(colat) * cos(dl); float yp = sin(colat) * sin(dl);
    P = vec3(xp * pl.y - yp * pl.z, xp * pl.z + yp * pl.y, pl.x * cos(colat));
    return true;
}
bool forwardOf(vec3 P, int mode, vec4 pl, float edgeSz, float rad, vec3 xx, vec3 yy, vec3 zz, out vec2 q) {
    if (mode == 0) { q = center + rad * vec2(dot(P, xx), -dot(P, yy)); return dot(P, zz) > 0.0; }
    float sz = pl.x * P.z;
    float xp = P.x * pl.y + P.y * pl.z;
    float yp = -P.x * pl.z + P.y * pl.y;
    float k = rad / (pl.w * max(1.0 + sz, 0.001));
    q = center + vec2(k * yp, pl.x > 0.0 ? k * xp : -k * xp);
    return sz >= edgeSz;
}
void main() {
    vec2 p = vec2(gl_FragCoord.x, viewHeight - gl_FragCoord.y);
    vec3 place;
    if (!inverseOf(p, nMode, nPol, r, ex, ny, fz, place)) discard;
    vec2 q;
    if (!forwardOf(place, oMode, oPol, oEdge, oldR, oex, ony, ofz, q)) discard;
    vec2 uv = q / viewSize;
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) discard;
    outColor = texture(tex, uv);
}"""
        // the sphere: the ocean's radial gradient (as the sphere picture draws it, lit from the upper left) inside the circle of radius r about the view's middle, space outside it; "rim": only the edge line
        const val DISC_FRAGMENT = """#version 300 es
precision highp float;
uniform vec2 viewSize;
uniform vec2 center;
uniform vec4 ocean0; uniform vec4 ocean1; uniform vec4 ocean2; uniform vec4 space; uniform vec4 rimColor;
uniform float r;
uniform float viewHeight;
uniform float rimWidth;
uniform int rim;
out vec4 outColor;
void main() {
    vec2 p = vec2(gl_FragCoord.x, viewHeight - gl_FragCoord.y);
    float d = length(p - center);
    if (rim == 1) { outColor = rimColor * clamp(rimWidth * 0.5 + 0.5 - abs(d - r), 0.0, 1.0); return; }
    float inside = clamp(r - d + 0.5, 0.0, 1.0);
    float t = clamp(length(p - (center - 0.35 * r)) / (1.5 * r), 0.0, 1.0);
    vec4 ocean = t < 0.6 ? mix(ocean0, ocean1, t / 0.6) : mix(ocean1, ocean2, (t - 0.6) / 0.4);
    outColor = mix(space, ocean, inside);
}"""
        // a filled area on the globe: the unit vectors put on the screen by the camera; a place on the far side goes to the limb in its direction
        const val SPHERE_FILL_VERTEX = """#version 300 es
precision highp float;
layout(location = 0) in vec3 pos;
uniform vec2 viewSize;""" + PROJECT_GLSL + """
void main() {
    vec2 p;
    if (polarMode == 0) {
        vec2 s = vec2(dot(pos, ex), -dot(pos, ny));
        if (dot(pos, fz) < 0.0) { float l = length(s); s = l > 1e-4 ? s / l : vec2(1.0, 0.0); }
        p = center + radius * s;
    } else {
        p = polarRaw(pos);
        vec2 d = p - center; float l = length(d);
        if (l > radius) p = center + d / l * radius;
    }
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        // diagonal lines "gap" pixels apart horizontally ("/" rises to the right on the screen), lineWidth pixels across, smoothed at the edge
        const val HATCH_FRAGMENT = """#version 300 es
precision highp float;
uniform vec4 color;
uniform float gap;
uniform float lineWidth;
uniform int kind;
uniform float viewHeight;
out vec4 outColor;
float lines(float v) {
    float d = mod(v, gap);
    float dist = min(d, gap - d) * 0.70711;
    return clamp(lineWidth * 0.5 + 0.5 - dist, 0.0, 1.0);
}
void main() {
    float x = gl_FragCoord.x; float y = viewHeight - gl_FragCoord.y;      // (y down, as the picture's)
    float cover = 0.0;
    if ((kind & 1) != 0) cover = max(cover, lines(x + y));                // "/": x + y constant (y down)
    if ((kind & 2) != 0) cover = max(cover, lines(x - y));
    outColor = color * cover;
}"""
        const val FRAGMENT = """#version 300 es
precision highp float;
uniform vec4 color;
out vec4 outColor;
void main() { outColor = color; }"""
    }
}
