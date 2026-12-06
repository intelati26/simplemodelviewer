package io.github.intelati26.simplemodelview

import android.content.Context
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

/** One layer of line segments for the GPU, as (x1, y1, x2, y2) in fractions of the picture (x right, y down), drawn [widthPx] pixels wide in [argb], once the zoom reaches [showFromScale]. */
class GpuLayer(val segments: FloatArray, val argb: Int, val widthPx: Float, val showFromScale: Float = 0f)

/** Where the picture sits on the screen: the zoom, the pan, and the size the picture has at zoom 1 (as [ZoomableMap] lays it out). */
class GpuTransform(val viewW: Float, val viewH: Float, val fitW: Float, val fitH: Float, val scale: Float, val offX: Float, val offY: Float)

/**
 * The GPU map surface (first slice): line layers uploaded once, drawn as instanced quads; a zoom or a pan changes only the transform handed to the shader, nothing is
 * projected or drawn again on the CPU. Drawing runs on its own thread; [failed] tells the page the GPU path could not start (it keeps the bitmap lines then).
 */
class GpuMapView(context: Context, private val onFailed: () -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    private val thread = HandlerThread("gpu-map").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var layers: List<GpuLayer> = emptyList()
    @Volatile private var uploaded: List<GpuLayer>? = null
    @Volatile private var transform: GpuTransform? = null
    private var queued = false

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var vao = IntArray(0)
    private var vbo = IntArray(0)
    private var counts = IntArray(0)
    private var ready = false
    var failed = false; private set

    init { surfaceTextureListener = this; isOpaque = false }

    fun set(newLayers: List<GpuLayer>, t: GpuTransform) {
        layers = newLayers
        transform = t
        render()
    }

    private fun render() {
        synchronized(this) { if (queued) return; queued = true }
        handler.post { synchronized(this) { queued = false }; draw() }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { handler.post { try { start(st) } catch (e: Throwable) { fail("start failed: $e") }; draw() } }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { render() }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { handler.post { stop() }; return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun fail(why: String) {
        android.util.Log.w("GpuMap", why)
        failed = true
        stop()
        post { onFailed() }
    }

    private fun start(st: SurfaceTexture) {
        if (AppContainer.prefs.getInt("gpu_lines_test", 0) == 3) return fail("forced by the test preference (3)")   // (to see the fallback)
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, ver, 0, ver, 1)) return fail("no EGL display")
        val attrs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SAMPLES, 0, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) return fail("no ES3 config")
        eglContext = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return fail("no ES3 context")
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], st, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) return fail("cannot use the surface")
        program = link(VERTEX, FRAGMENT)
        if (program == 0) return fail("shader did not build")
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
        ready = false; uploaded = null
    }

    /** New segment arrays go into GPU buffers (once); the same arrays again are not uploaded. */
    private fun upload(now: List<GpuLayer>) {
        val old = uploaded
        if (old != null && old.size == now.size && old.indices.all { old[it].segments === now[it].segments }) { uploaded = now; return }
        if (vbo.isNotEmpty()) { GLES30.glDeleteBuffers(vbo.size, vbo, 0); GLES30.glDeleteVertexArrays(vao.size, vao, 0) }
        vbo = IntArray(now.size); vao = IntArray(now.size); counts = IntArray(now.size)
        GLES30.glGenBuffers(now.size, vbo, 0); GLES30.glGenVertexArrays(now.size, vao, 0)
        for ((i, l) in now.withIndex()) {
            val buf = ByteBuffer.allocateDirect(l.segments.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(l.segments) }
            GLES30.glBindVertexArray(vao[i]); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[i])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, l.segments.size * 4, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, 16, 0); GLES30.glVertexAttribDivisor(0, 1)
            counts[i] = l.segments.size / 4
        }
        GLES30.glBindVertexArray(0)
        uploaded = now
    }

    private fun draw() {
        try { drawNow() } catch (e: Throwable) { fail("drawing failed: $e") }   // (an out-of-memory upload or a lost context must not take the app down: the page falls back to the bitmap lines)
    }

    private fun drawNow() {
        if (!ready) return
        val t = transform ?: return
        val now = layers
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) return fail("context lost")
        upload(now)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        // lines stay inside the picture (a segment that crosses its edge would otherwise be drawn out over the margin)
        val left = (t.viewW / 2f + t.offX - t.fitW * t.scale / 2f).coerceIn(0f, width.toFloat()); val right = (t.viewW / 2f + t.offX + t.fitW * t.scale / 2f).coerceIn(0f, width.toFloat())
        val top = (t.viewH / 2f + t.offY - t.fitH * t.scale / 2f).coerceIn(0f, height.toFloat()); val bottom = (t.viewH / 2f + t.offY + t.fitH * t.scale / 2f).coerceIn(0f, height.toFloat())
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glScissor(Math.round(left), Math.round(height - bottom), Math.max(0, Math.round(right - left)), Math.max(0, Math.round(bottom - top)))
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(program)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "viewSize"), width.toFloat(), height.toFloat())
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "pictSize"), t.fitW * t.scale, t.fitH * t.scale)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "center"), t.viewW / 2f + t.offX, t.viewH / 2f + t.offY)
        val colorAt = GLES30.glGetUniformLocation(program, "color"); val widthAt = GLES30.glGetUniformLocation(program, "halfWidth")
        for ((i, l) in now.withIndex()) {
            if (t.scale < l.showFromScale) continue   // (a layer that belongs to a closer view only: counties, highways)
            val a = (l.argb ushr 24) / 255f
            GLES30.glUniform4f(colorAt, ((l.argb shr 16) and 255) / 255f * a, ((l.argb shr 8) and 255) / 255f * a, (l.argb and 255) / 255f * a, a)   // (premultiplied)
            GLES30.glUniform1f(widthAt, l.widthPx / 2f)
            GLES30.glBindVertexArray(vao[i])
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, counts[i])
        }
        GLES30.glBindVertexArray(0)
        EGL14.eglSwapBuffers(display, eglSurface)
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
        // one segment per instance; the four corners of its quad come from the vertex number; the transform is applied here, per frame
        const val VERTEX = """#version 300 es
layout(location = 0) in vec4 seg;
uniform vec2 viewSize;
uniform vec2 pictSize;
uniform vec2 center;
uniform float halfWidth;
vec2 toPx(vec2 f) { return center + (f - 0.5) * pictSize; }
void main() {
    vec2 a = toPx(seg.xy);
    vec2 b = toPx(seg.zw);
    vec2 d = b - a;
    float len = length(d);
    vec2 dir = len > 0.0001 ? d / len : vec2(1.0, 0.0);
    vec2 n = vec2(-dir.y, dir.x);
    bool atA = gl_VertexID < 2;
    float side = (gl_VertexID % 2 == 0) ? -1.0 : 1.0;
    vec2 p = (atA ? a : b) + n * side * halfWidth + dir * (atA ? -halfWidth : halfWidth);
    gl_Position = vec4(p.x / viewSize.x * 2.0 - 1.0, 1.0 - p.y / viewSize.y * 2.0, 0.0, 1.0);
}"""
        const val FRAGMENT = """#version 300 es
precision mediump float;
uniform vec4 color;
out vec4 outColor;
void main() { outColor = color; }"""
    }
}
