package io.github.intelati26.simplemodelview

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import simplemodelview.ContourSpec
import simplemodelview.Contours
import simplemodelview.View

/**
 * One map picture drawn by the GPU (the screen's field, line and text layers into an off-screen surface): what an export, a compare tile or a widget gets instead of the
 * native rasteriser's bitmap. Null (the caller draws the old picture) for what the GPU does not draw yet.
 */
    /** The wind stack's level key ("850 mb  700 mb  500 mb", each in its barbs' color) along the bottom left, as the old picture draws it. */
private fun stackKeyText(view: View): List<GpuTextLayer> {
        val w = view.pixelWidth.toFloat(); val h = view.pixelHeight.toFloat()
        val size = maxOf(14f, w / 70f)
        val paint = android.graphics.Paint().apply { textSize = size; isFakeBoldText = true }
        val inks = listOf(0xFF157A3A.toInt(), 0xFF1F5FBF.toInt(), 0xFFC62828.toInt())
        var x = w / 60f
        val y = h - w / 60f - size * 0.35f
        return simplemodelview.WindProducts.stackLevels.indices.map { i ->
            val label = "${simplemodelview.WindProducts.stackLevels[i]} mb"
            val layer = GpuTextLayer(listOf(GpuLabel(label, x / w, y / h, 0f, 0f, -1)), size, inks[i], 0xE6FFFFFF.toInt(), dots = false)
            x += paint.measureText("$label   ")
            layer
        }
    }


    /**
     * A flat pane drawn by the GPU as the screen draws it: the field, the borders, the contour lines and their labels, the warning and outlook outlines and the location marks.
     * Null for what the GPU cannot draw (a wind product without its planes, the streamlines, an underlay or overlay without a GPU field), which the old picture draws.
     */
internal suspend fun gpuPicture(eng: GpuMapEngine, renderer: MapRenderer, pf: PaneField, view: View, extras: RenderExtras, d: Drawing, dark: Boolean = false, background: Int = 0xFFEDEFF2.toInt(), marks: List<LocationMark> = LocationMarks.forExport(), roads: Boolean = false): Bitmap? {
        fun no(why: String): Bitmap? { android.util.Log.d("GpuExport", "flat export drawn by the CPU: $why"); return null }
        if (eng.off || eng.mode() != 4) return no("engine off")
        if (extras.overlays.any { it.source == null && !it.marker } || extras.underlay?.source == null && extras.underlay != null || false) return no("extras: underlay ${extras.underlay != null} overlays ${extras.overlays.count { it.source == null }} lines ${extras.fieldLines.size} stations ${extras.stations.size} halo ${extras.halo} wind ${extras.surfaceWind != null}")
        val paintLines = simplemodelview.PaintballLines.isPaintballLines(pf.product.id)
        val level = simplemodelview.WindProducts.planeLevel(pf.product.id)
        val cells = pf.product.grid.cells
        val windPlanes = level != null && simplemodelview.WindProducts.hasPlanes(pf.values, cells)
        if (level != null && (!windPlanes || WindDraw.streamlines)) return no("wind product without planes, or streamlines")
        val field = (if (paintLines) eng.field(simplemodelview.Style(simplemodelview.Kind.Paintball, units = "members"), pf.values, view, pf.members) else if (windPlanes) eng.field(pf.style, pf.values.copyOfRange(0, cells), view) else if (pf.members.isNotEmpty()) eng.field(pf.style, pf.values, view, pf.members) else eng.fieldOn(pf.style, pf.values, pf.grid, view, null, if (extras.halo) 1 else 0, smooth = false)) ?: return no("no GPU field")
        fun overlayField(o: Overlay): GpuField? { val src = o.source ?: return null; return eng.fieldOn(src.style, src.values, src.grid ?: view.grid, view, if (src.grid != null && src.grid.id != view.grid.id) o.dst else null, if (o.halo) 1 else if (o.bold) 2 else 0, src.smooth) }
        // the REFS wind products' absolute vorticity: a translucent field over the color plane, under the lines and barbs, as the screen has it
        val vorticityField = if (WindDraw.vorticity && level != null && pf.product.grid == simplemodelview.Grid.REFS) renderer.vorticityOf(pf.product, pf.values)?.let { z -> eng.field(VORTICITY_STYLE, z, view) ?: return no("vorticity field") } else null
        val underField = extras.underlay?.let { overlayField(it) ?: return no("no GPU field for the underlay") }
        val overlayFields = extras.overlays.filter { it.source != null }.map { overlayField(it) ?: return no("no GPU field for an overlay") }
        val markLayers = extras.overlays.filter { it.source == null && it.marker }.flatMap { eng.markerLayers(it.bitmap, it.markerScale, it.markerColor) ?: return no("too many marker colors") }
        val lines = eng.layers(view, dark, roads, d.counties) ?: return no("no GPU lines")
        val k = (view.pixelWidth / android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()).coerceAtLeast(0.35f)
        val stackKey = if (windPlanes && level == simplemodelview.WindProducts.STACK && simplemodelview.WindProducts.isStackFrame(pf.values, cells)) stackKeyText(view) else emptyList()
        val (contours, labels) = withContext(Dispatchers.Default) {
            if (d.contours) eng.traceContours(pf.product, pf.style, pf.values, view, dark).let { it?.layers.orEmpty() to it?.labels } else emptyList<GpuLayer>() to null
        }
        // a member-probability product: the share of members over the threshold, blurred, as lines in each level's color (the paintball itself is the field)
        val paintParts = if (!paintLines) null else withContext(Dispatchers.Default) {
            val grid = pf.product.grid
            val share = simplemodelview.PaintballLines.blur(simplemodelview.PaintballLines.neighborhoodPercent(pf.values, grid.columns, grid.rows, pf.members.size.takeIf { it > 0 } ?: 10, simplemodelview.PaintballLines.NEIGHBORHOOD), grid.columns, grid.rows, simplemodelview.PaintballLines.BLUR_RADIUS)
            eng.paintballLayers(Contours.lines(share, grid, view, simplemodelview.Style(), ContourSpec(10.0, boldEvery = 50.0, labelSuffix = "%"), smoothing = 1, levelsOverride = simplemodelview.PaintballLines.levels) + simplemodelview.PaintballLines.outlines(pf.values, grid, view), view, dark, k)
        }
        val text = (paintParts?.second.orEmpty()) + labels?.let { listOf(GpuTextLayer(it.labels, it.sizePx * k * 0.6f, it.ink, it.halo, it.dots, it.dotScale)) }.orEmpty() + stackKey
        val windBarbs = if (windPlanes) eng.windBarbs(pf.product, pf.values, view, dark, d.barbDensity) ?: return no("wind barbs") else emptyList()
        val barbs = windBarbs + extras.surfaceWind?.let { eng.surfaceWindBarbs(it, view, dark, d.barbDensity) ?: return no("surface wind barbs") }.orEmpty()
        // contour lines of other fields (the surface dewpoint, REFS guidance), solid ones: a layer pair and labels each
        val fieldLineLayers = ArrayList<GpuLayer>()
        val fieldLineText = ArrayList<GpuTextLayer>()
        withContext(Dispatchers.Default) {
            for (f in extras.fieldLines) {
                val traced = renderer.fieldLinesFor(f, view)
                fieldLineLayers += GpuExport.widened(eng.contourLayers(traced, view, f.spec.color, dark, f.dashed, k), f.widthScale)
                if (f.labeled) eng.contourLabels(traced, view, f.spec.color, dark)?.let { l -> fieldLineText += GpuTextLayer(l.labels, l.sizePx * k * 0.6f, l.ink, l.halo, l.dots, l.dotScale) }
            }
        }
        // station plots: made in this picture's own pixels, so they are not scaled again
        val plotParts = if (extras.stations.isEmpty()) null else eng.plotGraphics(extras.stations, view.pixelWidth.toFloat(), view.pixelHeight.toFloat(), stationTextSize(view.pixelWidth), 1f, dark)
        val layers = lines + markLayers + contours + paintParts?.first.orEmpty() + fieldLineLayers + barbs + eng.alertLayers(extras.alerts, view) + eng.markLayers(marks, view, dark)
        return GpuExport.flat(view.pixelWidth, view.pixelHeight, background, null, GpuExport.widened(layers, k) + plotParts?.second.orEmpty(), listOfNotNull(underField) + field + listOfNotNull(vorticityField) + overlayFields, text + fieldLineText + plotParts?.first.orEmpty())
    }

