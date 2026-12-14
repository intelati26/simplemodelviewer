package io.github.intelati26.simplemodelview

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * A globe picture for sharing and videos drawn by the GPU renderer the screen uses: the layers and the field go through an off-screen GPU view
 * ([GpuMapView.snapshot]), between the sphere picture under and the picture over (labels, marks, outlooks). Null when the GPU cannot draw it: the page then draws the old picture.
 */
internal object GpuExport {
    private var view: GpuMapView? = null

    suspend fun composite(w: Int, h: Int, under: Bitmap?, over: Bitmap, layers: List<GpuLayer>, fields: List<GpuField>, cam: simplemodelview.GlobeCamera): Bitmap? {
        if (AppContainer.gpuFallbackReason != null && AppContainer.prefs.getInt("gpu_lines_test", 4) != 4) return null
        val v = view ?: withContext(Dispatchers.Main) { GpuMapView(AppContainer.context) { } }.also { view = it }
        if (v.failed) return null
        val snap = suspendCancellableCoroutine<Bitmap?> { c -> v.snapshot(w, h, layers, fields, GpuGlobe.of(cam)) { c.resume(it) } } ?: return null
        val out = createBitmap(w, h)
        val canvas = Canvas(out)
        under?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        canvas.drawBitmap(snap, 0f, 0f, null)
        canvas.drawBitmap(over, 0f, 0f, null)
        snap.recycle()
        android.util.Log.d("GpuExport", "a globe picture of $w x $h px drawn by the GPU")
        return out
    }

    /**
     * A flat map picture drawn by the GPU: the map's background, then the field and the line layers (an off-screen view, the same GL code as the screen), then [over] (what lies over
     * them: outlines, names). Null when the GPU cannot draw it: the page then draws the old picture.
     */
    suspend fun flat(w: Int, h: Int, background: Int, over: Bitmap?, layers: List<GpuLayer>, fields: List<GpuField>, text: List<GpuTextLayer> = emptyList()): Bitmap? {
        if (AppContainer.gpuFallbackReason != null && AppContainer.prefs.getInt("gpu_lines_test", 4) != 4) return null
        val v = view ?: withContext(Dispatchers.Main) { GpuMapView(AppContainer.context) { } }.also { view = it }
        if (v.failed) return null
        val snap = suspendCancellableCoroutine<Bitmap?> { c -> v.snapshot(w, h, layers, fields, null, text) { c.resume(it) } } ?: return null
        val out = createBitmap(w, h)
        val canvas = Canvas(out)
        canvas.drawColor(background)
        canvas.drawBitmap(snap, 0f, 0f, null)
        over?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        snap.recycle()
        android.util.Log.d("GpuExport", "a flat picture of $w x $h px drawn by the GPU")
        return out
    }

    /** [layers] with their line widths multiplied by [k]: the screen's widths (set for a hand-held screen) made for a picture [k] times as wide. */
    fun widened(layers: List<GpuLayer>, k: Float): List<GpuLayer> = if (k == 1f) layers else layers.map {
        // (an anchored layer's segments are eight numbers each: the anchor's two points as picture fractions, then the two offsets from it in screen pixels, which grow too)
        val segs = if (!it.anchored) it.segments else it.segments.copyOf().also { s -> for (i in s.indices) if (i % 8 >= 4) s[i] *= k }
        GpuLayer(segs, it.argb, it.widthPx * k, it.showFromScale, it.anchored, it.fillRings, it.clip, it.sphere, it.barb, it.beneath, it.upright, it.ringSizes, it.hatch, it.hatchGap)
    }
}
