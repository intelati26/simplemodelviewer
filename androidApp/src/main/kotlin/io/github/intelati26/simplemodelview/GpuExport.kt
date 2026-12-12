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

    suspend fun composite(side: Int, under: Bitmap?, over: Bitmap, layers: List<GpuLayer>, fields: List<GpuField>, cam: simplemodelview.GlobeCamera): Bitmap? {
        if (AppContainer.gpuFallbackReason != null && AppContainer.prefs.getInt("gpu_lines_test", 4) != 4) return null
        val v = view ?: withContext(Dispatchers.Main) { GpuMapView(AppContainer.context) { } }.also { view = it }
        if (v.failed) return null
        val snap = suspendCancellableCoroutine<Bitmap?> { c -> v.snapshot(side, side, layers, fields, GpuGlobe.of(cam)) { c.resume(it) } } ?: return null
        val out = createBitmap(side, side)
        val canvas = Canvas(out)
        under?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        canvas.drawBitmap(snap, 0f, 0f, null)
        canvas.drawBitmap(over, 0f, 0f, null)
        snap.recycle()
        android.util.Log.d("GpuExport", "a globe picture of $side px drawn by the GPU")
        return out
    }
}
