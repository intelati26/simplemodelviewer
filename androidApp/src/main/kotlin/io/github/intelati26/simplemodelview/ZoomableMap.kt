package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import simplemodelview.GlobeCamera
import simplemodelview.globeForward
import simplemodelview.visibleFractions
import androidx.core.content.edit

/**
 * "Pan lock", for reading values with the crosshair: while it is on, a one-finger drag moves the crosshair (the read-out follows) instead of panning the map. Two fingers
 * still pinch and pan, and a double tap still zooms. One setting for every map page, remembered.
 */
internal object PanLock {
    var on by mutableStateOf(AppContainer.prefs.getBoolean("pan_lock", false))
        private set
    fun toggle() { on = !on; AppContainer.prefs.edit { putBoolean("pan_lock", on) } }
}

/** The zoom and pan of a map, so that two panes of a compare can share them. */
internal class ZoomState { var scale by mutableFloatStateOf(1f); var offset by mutableStateOf(Offset.Zero) }

/**
 * A map picture with pinch-zoom, pan, double-tap zoom and tap-for-value. Tap positions are converted back through the zoom and pan
 * and reported as fractions of the picture; [onViewport] gets the visible part (left, top, right, bottom fractions).
 */
@Composable
internal fun ZoomableMap(
    bitmap: android.graphics.Bitmap, crosshair: Pair<Float, Float>?, description: String,
    detail: DetailLayer? = null, onViewport: (Float, Float, Float, Float) -> Unit, onTap: (Float, Float) -> Unit,
    focus: simplemodelview.MapFocus? = null, onFocusApplied: () -> Unit = {},
    onScrub: (Float, Float) -> Unit = onTap,
    /** For a compare: the picture is these layers (the first sets the shape) drawn in order on [layersBackground]; [zoom] is shared with the other pane. */
    layers: List<android.graphics.Bitmap>? = null, layersBackground: Color = Color.Unspecified, zoom: ZoomState? = null, reportViewport: Boolean = true,
    /** How far the picture can be zoomed (a page with a finer redraw of what is zoomed into can allow more). */
    maxZoom: Float = 12f,
    /** The pan lock's behavior (a page whose map has no crosshair to move leaves it off); its button is [PanLockButton]. */
    panLock: Boolean = true,      // (the button is in each page's header, or in the minimal layout's top row: PanLockButton)
    /** Lines drawn on the GPU over the picture (first slice): they follow the zoom and pan by a transform alone. Null: none. */
    gpuLayers: List<GpuLayer>? = null,
    /** With [gpuLayers]: the field drawn by the GPU too, under the picture (which then holds only what goes over the field and the lines). */
    gpuField: GpuField? = null, gpuFields: List<GpuField> = emptyList(), gpuText: List<GpuTextLayer> = emptyList(), onGpuFailed: () -> Unit = {},
    /** The wind as moving particles, drawn by the GPU over the field (only with [gpuLayers]). */
    gpuParticles: GpuParticles? = null,
    /** The read-out of the crosshair's point, as a card beside it. */
    card: TapCard? = null,
) {
    // keyed to the picture's shape (not its pixel count): another product over the same area comes with other cells, and keeps the zoom
    val shape = (bitmap.width.toFloat() / bitmap.height * 1000f).roundToInt()
    val z = zoom ?: remember(shape) { ZoomState() }
    var scale by z::scale
    var offset by z::offset
    var size by remember { mutableStateOf(IntSize.Zero) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    // coming back from the globe: zoom to the part of the picture it was showing (this picture's first composition, so the zoom state is fresh)
    LaunchedEffect(focus, bitmap, size) {
        if (focus == null || size.width == 0) return@LaunchedEffect
        val aspect = bitmap.width.toFloat() / bitmap.height
        val fitW = if (size.width.toFloat() / size.height > aspect) size.height * aspect else size.width.toFloat()
        val fitH = fitW / aspect
        val s = minOf(size.width / ((focus.right - focus.left) * fitW), size.height / ((focus.bottom - focus.top) * fitH)).coerceIn(1f, maxZoom)
        val cx = ((focus.left + focus.right) / 2f - 0.5f) * fitW
        val cy = ((focus.top + focus.bottom) / 2f - 0.5f) * fitH
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        scale = s
        offset = Offset((-cx * s).coerceIn(-maxX, maxX), (-cy * s).coerceIn(-maxY, maxY))
        onFocusApplied()
    }
    // tell the view model which part of the picture is on screen, for "export this screen area"
    LaunchedEffect(scale, offset, size, bitmap) {
        if (size.width == 0 || !reportViewport) return@LaunchedEffect
        val f = visibleFractions(size.width.toFloat(), size.height.toFloat(), bitmap.width.toFloat() / bitmap.height, scale, offset.x, offset.y)
        onViewport(f[0], f[1], f[2], f[3])
    }

    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            // keyed to the picture's size like the zoom state above: a handler started for the previous picture would keep driving that picture's (old) state
            .pointerInput(shape, PanLock.on && panLock) {
                val lockedPan = PanLock.on && panLock
                fun transform(centroid: Offset, pan: Offset, zoom: Float) {
                    val newScale = (scale * zoom).coerceIn(1f, maxZoom)
                    // keep the point under the fingers fixed, then pan
                    val center = Offset(size.width / 2f, size.height / 2f)
                    offset = (offset + (centroid - center - offset) * (1f - newScale / scale) + pan)
                    scale = newScale
                    val maxX = size.width * (scale - 1f) / 2f
                    val maxY = size.height * (scale - 1f) / 2f
                    offset = Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
                }
                if (!lockedPan) detectTransformGestures { centroid, pan, zoom, _ -> transform(centroid, pan, zoom) }
                else awaitEachGesture {
                    // pan lock: one finger moves the crosshair (once it is past the touch slop, so a tap is still a tap), two fingers pinch and pan
                    val first = awaitFirstDown(requireUnconsumed = false)
                    var scrubbing = false
                    do {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        if (down.size >= 2) {
                            scrubbing = false
                            transform(event.calculateCentroid(), event.calculatePan(), event.calculateZoom())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (down.size == 1) {
                            val c = down[0]
                            if (!scrubbing && (c.position - first.position).getDistance() > viewConfiguration.touchSlop) scrubbing = true
                            if (scrubbing) {
                                // the finger's place on the screen, back through the zoom and pan to a fraction of the picture
                                val aspect = bitmap.width.toFloat() / bitmap.height
                                val fitW = if (size.width.toFloat() / size.height > aspect) size.height * aspect else size.width.toFloat()
                                val fitH = fitW / aspect
                                val fx = ((c.position.x - size.width / 2f - offset.x) / scale / fitW + 0.5f).coerceIn(0f, 1f)
                                val fy = ((c.position.y - size.height / 2f - offset.y) / scale / fitH + 0.5f).coerceIn(0f, 1f)
                                onScrub(fx, fy)
                                c.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val aspect = bitmap.width.toFloat() / bitmap.height
        // the GPU surface: the size of the screen, not inside the zoom layer (the zoom reaches it as numbers). Under the picture when it draws the field, else over it.
        var gpuFailed by remember { mutableStateOf(false) }
        // the zoom and pan the GPU surface shows now: the bitmap layers use these (not the live gesture) while it draws, so the field, the lines and the bitmaps move as one, however late the GPU frame is
        var presented by remember { mutableStateOf<GpuTransform?>(null) }
        val follow = if (gpuLayers != null && !gpuFailed) presented else null
        val allFields = if (gpuFields.isNotEmpty()) gpuFields else listOfNotNull(gpuField)     // (drawn in this order: what lies under the radar, the radar, what is over it)
        val gpuBelow = allFields.isNotEmpty()
        @Composable fun gpuView() {
            if (gpuLayers != null && !gpuFailed && size.width > 0) {
                val fitW = if (size.width.toFloat() / size.height > aspect) size.height * aspect else size.width.toFloat()
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { GpuMapView(it) { gpuFailed = true; onGpuFailed() }.also { v -> v.onPresented = { t -> val p = presented; if (p == null || p.scale != t.scale || p.offX != t.offX || p.offY != t.offY) presented = t } } },
                    modifier = Modifier.fillMaxSize(),
                    update = { it.set(gpuLayers, allFields, gpuText, GpuTransform(size.width.toFloat(), size.height.toFloat(), fitW, fitW / aspect, scale, offset.x, offset.y), gpuParticles) },
                    onRelease = { it.release() },
                )
            }
        }
        if (gpuBelow) gpuView()
        // the GPU could not start: say so, so a slower map is never a mystery
        if (gpuFailed) androidx.compose.material3.Text(
            "The GPU map failed; drawing on the CPU, which is slower" + (AppContainer.gpuFallbackReason?.let { " ($it)" } ?: ""),
            Modifier.align(Alignment.TopCenter).padding(top = 4.dp)
                .background(Color(0xCC000000), androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            color = Color(0xFFFFD54F), style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
        )
        Box(
            Modifier.aspectRatio(aspect)
                .graphicsLayer { val f = follow; scaleX = f?.scale ?: scale; scaleY = f?.scale ?: scale; translationX = f?.offX ?: offset.x; translationY = f?.offY ?: offset.y }
                // touch and hold, then drag: the crosshair follows the finger and the read-out follows the crosshair (a drag that starts at once still pans)
                .pointerInput(bitmap) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { p -> onScrub((p.x / this.size.width).coerceIn(0f, 1f), (p.y / this.size.height).coerceIn(0f, 1f)) },
                        onDrag = { change, _ -> change.consume(); onScrub((change.position.x / this.size.width).coerceIn(0f, 1f), (change.position.y / this.size.height).coerceIn(0f, 1f)) },
                    )
                }
                .pointerInput(bitmap) {
                    detectTapGestures(
                        onTap = { p -> onTap(p.x / this.size.width, p.y / this.size.height) },
                        // zoom in on that spot (the wide US map leaves room above and below it), or back out
                        onDoubleTap = { q ->
                            if (scale > 1.05f) { scale = 1f; offset = Offset.Zero } else {
                                val target = 2.5f
                                val t = (q - Offset(this.size.width / 2f, this.size.height / 2f)) * (1f - target)   // keeps that point under the finger
                                val maxX = size.width * (target - 1f) / 2f
                                val maxY = size.height * (target - 1f) / 2f
                                scale = target
                                offset = Offset(t.x.coerceIn(-maxX, maxX), t.y.coerceIn(-maxY, maxY))
                            }
                        },
                    )
                },
        ) {
            if (layers != null) {
                if (layersBackground != Color.Unspecified && !gpuBelow) Box(Modifier.fillMaxSize().background(layersBackground))
                for (l in layers) Image(remember(l) { l.asImageBitmap() }, contentDescription = description, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else Image(image, contentDescription = description, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            // a finer picture of the zoomed-in part, over the overview
            detail?.let { d ->
                val images = remember(d) { (listOf(d.bitmap) + d.above).map { it.asImageBitmap() } }
                Canvas(Modifier.fillMaxSize()) {
                    val w = this.size.width; val h = this.size.height   // this.size: the picture's, not the screen's `size` above
                    val x = (d.left * w).roundToInt(); val y = (d.top * h).roundToInt()
                    val at = IntOffset(x, y); val area = IntSize((d.right * w).roundToInt() - x, (d.bottom * h).roundToInt() - y)
                    d.backing?.let { drawRect(Color(it), androidx.compose.ui.geometry.Offset(x.toFloat(), y.toFloat()), androidx.compose.ui.geometry.Size(area.width.toFloat(), area.height.toFloat())) }
                    for (image in images) drawImage(image, dstOffset = at, dstSize = area)
                }
            }
            crosshair?.let { (fx, fy) ->
                Canvas(Modifier.fillMaxSize()) {
                    val x = fx * this.size.width
                    val y = fy * this.size.height
                    val r = 10.dp.toPx() / scale
                    val stroke = 1.5.dp.toPx() / scale
                    drawLine(Color.Black, Offset(x - r, y), Offset(x + r, y), stroke * 2.4f)
                    drawLine(Color.Black, Offset(x, y - r), Offset(x, y + r), stroke * 2.4f)
                    drawLine(Color.White, Offset(x - r, y), Offset(x + r, y), stroke)
                    drawLine(Color.White, Offset(x, y - r), Offset(x, y + r), stroke)
                }
            }
        }
        if (!gpuBelow) gpuView()
        if (card != null && crosshair != null && size.width > 0) {
            val fitW = if (size.width.toFloat() / size.height > aspect) size.height * aspect else size.width.toFloat()
            val s = follow?.scale ?: scale
            TapPopup(card, Offset(size.width / 2f + (follow?.offX ?: offset.x) + s * (crosshair.first - 0.5f) * fitW, size.height / 2f + (follow?.offY ?: offset.y) + s * (crosshair.second - 0.5f) * fitW / aspect))
        }
    }
}

/** Two products of the same area and time one above the other (side by side when that shows the maps larger): A is the page's full picture; B is its own field on the shared lines. Zoom, pan and the crosshair are shared. */
@Composable
internal fun ComparePanes(
    modifier: Modifier, a: android.graphics.Bitmap, b: List<android.graphics.Bitmap>?, titleA: String, titleB: String, background: Color, crosshair: Pair<Float, Float>?,
    detail: DetailLayer?, onViewport: (Float, Float, Float, Float) -> Unit, onTap: (Float, Float) -> Unit, onScrub: (Float, Float) -> Unit,
    focus: simplemodelview.MapFocus?, onFocusApplied: () -> Unit,
    /** Which pane the product controls change (0 above, 1 below): a tap on a pane selects it. */
    active: Int = 0, onSelect: (Int) -> Unit = {},
    /** What each pane is loading, null when its picture is the current one. */
    loadingA: String? = null, loadingB: String? = null,
    /** What the GPU draws in each pane (null: that pane is bitmaps), and what to do when it cannot. */
    gpuA: GpuPane? = null, gpuB: GpuPane? = null, onGpuFailed: () -> Unit = {},
) {
    val zoom = remember(a.width, a.height) { ZoomState() }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
        // whichever arrangement shows the (fitted) maps larger: a wide map stacks, a tall one sits side by side
        val fitStacked = minOf(maxWidth.value / a.width, maxHeight.value / 2 / a.height)
        val fitSide = minOf(maxWidth.value / 2 / a.width, maxHeight.value / a.height)
        val side = fitSide > fitStacked
        // the selected pane's label is in the accent color, with a thin line along its top edge
        @Composable fun label(text: String, selected: Boolean) = androidx.compose.material3.Text(
            text, Modifier.padding(4.dp).background(if (selected) Color(0xE02F5DA8) else Color(0xB0000000)).padding(horizontal = 6.dp, vertical = 1.dp),
            color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, maxLines = 1,
        )
        val paneA: @Composable (Modifier) -> Unit = { m -> Box(m) {
            ZoomableMap(a, crosshair, "First product", detail = detail, onViewport = onViewport, onTap = { x, y -> onSelect(0); onTap(x, y) }, onScrub = onScrub, focus = focus, onFocusApplied = onFocusApplied, zoom = zoom,
                gpuLayers = gpuA?.layers, gpuFields = gpuA?.fields.orEmpty(), gpuText = gpuA?.text.orEmpty(), onGpuFailed = onGpuFailed)
            LoadingCover(loadingA)
            label("1 \u00B7 $titleA", active == 0)
            if (active == 0) Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF2F5DA8)))
        } }
        val paneB: @Composable (Modifier) -> Unit = { m -> Box(m.background(background)) {
            if (b != null) ZoomableMap(b.first(), crosshair, "Second product", onViewport = { _, _, _, _ -> }, onTap = { x, y -> onSelect(1); onTap(x, y) }, panLock = true, onScrub = onScrub, layers = b, layersBackground = background, zoom = zoom, reportViewport = false,
                gpuLayers = gpuB?.layers, gpuFields = gpuB?.fields.orEmpty(), gpuText = gpuB?.text.orEmpty(), onGpuFailed = onGpuFailed)
            else Box(Modifier.fillMaxSize().background(background))
            LoadingCover(loadingB)
            label("2 \u00B7 $titleB", active == 1)
            if (active == 1) Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF2F5DA8)))
        } }
        if (side) androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) { paneA(Modifier.weight(1f).fillMaxHeight()); paneB(Modifier.weight(1f).fillMaxHeight()) }
        else androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) { paneA(Modifier.weight(1f).fillMaxWidth()); paneB(Modifier.weight(1f).fillMaxWidth()) }
    }
}

/**
 * Drag and pinch for the globe, with a small slop and no lost distance: Compose's own detector waits for a finger to move about 8 dp before it reports anything and then
 * drops those first pixels, so the globe seemed to hesitate and then jump. Here the first movement past about 2.5 dp is reported at once, with everything the finger has
 * moved since it touched.
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectGlobeGestures(onRead: ((Float, Float) -> Unit)?, onChange: (centroid: androidx.compose.ui.geometry.Offset, pan: androidx.compose.ui.geometry.Offset, zoom: Float) -> Unit) {
    val slop = 2.5f * density
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var started = false
        var panSum = androidx.compose.ui.geometry.Offset.Zero
        var zoomSum = 1f
        var reading = onRead != null              // (until a second finger comes: what is left of a pinch does not read)
        var moved = false
        do {
            val event = awaitPointerEvent()
            val taken = event.changes.any { it.isConsumed }
            if (event.changes.count { it.pressed } > 1) reading = false
            if (!taken && onRead != null && event.changes.size == 1) {
                // pan lock: one finger reads the map (once it is past the touch slop, so a tap is still a tap), two turn and zoom the globe
                val c = event.changes[0]
                panSum += event.calculatePan()
                if (panSum.getDistance() > viewConfiguration.touchSlop) moved = true
                if (reading && moved && c.pressed) { onRead(c.position.x, c.position.y); c.consume() }
            } else if (!taken) {
                val pan = event.calculatePan(); val zoom = event.calculateZoom(); val centroid = event.calculateCentroid(useCurrent = true)
                if (!started) {
                    panSum += pan; zoomSum *= zoom
                    if (panSum.getDistance() > slop || kotlin.math.abs(zoomSum - 1f) > 0.01f) { started = true; onChange(centroid, panSum, zoomSum) }
                } else if (pan != androidx.compose.ui.geometry.Offset.Zero || zoom != 1f) onChange(centroid, pan, zoom)
                if (started) event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (!taken && event.changes.any { it.pressed })
    }
}

/** The globe: drag to turn it (with the pan lock on, two fingers turn it and one reads it), pinch to zoom, tap for a value. The picture is drawn by the core at the screen's pixel size. */
@Composable
internal fun GlobeSurface(
    bitmap: android.graphics.Bitmap?, cam: GlobeCamera, tapLatLon: Pair<Double, Double>?, description: String,
    onSize: (Int, Int) -> Unit, onGesture: (Float, Float, Float, Float, Float) -> Unit, onTap: (Float, Float) -> Unit,
    /** Touch and hold, then drag: the read-out follows the finger, as on the flat maps. */
    onScrub: (Float, Float) -> Unit = onTap,
    polar: simplemodelview.PolarCamera? = null, onPolarGesture: ((Float, Float, Float, Float, Float) -> Unit)? = null,
    /** The moving wind over the picture (its wind laid out on the picture's pixels), drawn by a GPU layer over it. */
    particles: GpuParticles? = null,
    /** Line layers the GPU draws on the globe (see [GpuLayer.sphere]) with the live camera. */
    gpuLines: List<GpuLayer> = emptyList(),
    /** Names and station texts the GPU draws on the globe (see [GpuTextLayer.sphere]). */
    gpuText: List<GpuTextLayer> = emptyList(),
    /** [bitmap] is empty (the GPU draws all of it): it is not laid over the globe, which saves a pass over the screen every frame. */
    blank: Boolean = false,
    /** The field drawn by the GPU on the globe (with [under], the sphere below it, and the bitmap then only what goes over it). */
    gpuFields: List<GpuField> = emptyList(),
    under: android.graphics.Bitmap? = null,
    /** The camera [bitmap] was drawn for: while the globe has turned on from it (a drag in progress) and the GPU draws the data, the picture is left out (its labels would lag) until the next one. */
    mapCam: GlobeCamera? = null,
    /** The polar map [bitmap] was drawn for (null: it is a sphere's). */
    mapPolar: simplemodelview.PolarCamera? = null,
    /** The read-out of the tapped point, as a card beside it. */
    card: TapCard? = null,
    /** What is being loaded (null: nothing). Said over the globe only until its first data is on screen: a bare globe looks like calm weather. */
    loading: String? = null,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it; onSize(it.width, it.height) }
            .pointerInput(PanLock.on, polar != null) { detectGlobeGestures(onScrub.takeIf { PanLock.on }) { centroid, pan, zoom -> if (polar != null && onPolarGesture != null) onPolarGesture(pan.x, pan.y, zoom, centroid.x, centroid.y) else onGesture(pan.x, pan.y, zoom, centroid.x, centroid.y) } }
            // (after the turning handler, so it sees the events first: what it takes does not turn the globe)
            .pointerInput(Unit) { detectDragGesturesAfterLongPress(onDragStart = { p -> onScrub(p.x, p.y) }, onDrag = { change, _ -> change.consume(); onScrub(change.position.x, change.position.y) }) }
            .pointerInput(Unit) { detectTapGestures { p -> onTap(p.x, p.y) } },
    ) {
        val gpuHere = (particles != null || gpuLines.isNotEmpty() || gpuFields.isNotEmpty() || gpuText.isNotEmpty()) && size.width > 0
        val gpuUnder = gpuFields.isNotEmpty() && under != null
        // (the GPU draws the sphere itself with the data, so the sphere picture under it is not needed, and a turn of the globe does not wait for a new picture)
        val dark = androidx.compose.foundation.isSystemInDarkTheme()
        val backdrop = if (gpuUnder) (if (dark) 2 else 1) else 0
        if (gpuUnder && backdrop == 0) Image(under!!.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        // (the GPU lays the picture, drawn for an earlier camera, on the sphere again every frame, so its labels and marks turn with the globe exactly until the next picture)
        val pictureFrom = mapPolar?.let { GpuGlobe.ofPolar(it) } ?: mapCam?.let { GpuGlobe.of(it) }
        val gpuPicture = backdrop != 0 && bitmap != null && pictureFrom != null && gpuHere
        val skip = blank && gpuUnder && gpuHere
        val overlay = if (gpuPicture && !skip) GpuOverlay(bitmap!!, pictureFrom!!) else null
        // (the GPU's first frame, with the outlines and the field to send, comes some time after the data: up to seconds on a slow phone)
        var drawn by remember { mutableStateOf(false) }
        var lastLoading by remember { mutableStateOf<String?>(null) }
        androidx.compose.runtime.LaunchedEffect(loading) { if (loading != null) lastLoading = loading }
        if (gpuUnder && gpuHere) GpuGlobeLayer(particles, gpuLines, gpuFields, cam, polar, size, backdrop, overlay, gpuText, onShown = { drawn = true })
        if (!gpuPicture && !skip) bitmap?.let { Image(it.asImageBitmap(), contentDescription = description, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        if (!gpuUnder && gpuHere) GpuGlobeLayer(particles, gpuLines, gpuFields, cam, polar, size, 0, null, gpuText)
        tapLatLon?.let { (lat, lon) ->
            val p = if (polar != null) polar.project(size.width, size.height, lat, lon) else globeForward(cam, size.width, size.height, lat, lon)
            if (p != null) Canvas(Modifier.fillMaxSize()) {
                val x = p[0].toFloat(); val y = p[1].toFloat(); val r = 10.dp.toPx(); val w = 1.5.dp.toPx()
                drawLine(Color.Black, Offset(x - r, y), Offset(x + r, y), w * 2.4f); drawLine(Color.Black, Offset(x, y - r), Offset(x, y + r), w * 2.4f)
                drawLine(Color.White, Offset(x - r, y), Offset(x + r, y), w); drawLine(Color.White, Offset(x, y - r), Offset(x, y + r), w)
            }
            if (p != null && card != null) TapPopup(card, Offset(p[0].toFloat(), p[1].toFloat()))
        }
        LoadingCover(if (mapCam == null) loading else if (gpuUnder && gpuHere && !drawn) loading ?: lastLoading else null)
    }
}

/** The GPU's part of a globe: line layers, fields and the moving wind, with the globe's camera. */
@Composable
private fun GpuGlobeLayer(particles: GpuParticles?, lines: List<GpuLayer>, fields: List<GpuField>, cam: simplemodelview.GlobeCamera, polar: simplemodelview.PolarCamera?, size: IntSize, backdrop: Int, overlay: GpuOverlay?, text: List<GpuTextLayer> = emptyList(), /** A frame is on screen, or the GPU has given up and none will come. */ onShown: () -> Unit = {}) {
    var failed by remember { mutableStateOf(false) }
    if (!failed) androidx.compose.ui.viewinterop.AndroidView(
        factory = { GpuMapView(it) { failed = true; onShown() }.also { v -> v.onPresented = { onShown() } } },
        modifier = Modifier.fillMaxSize(),
        update = {
            val w = size.width.toFloat(); val h = size.height.toFloat()
            val onSphere = lines.isNotEmpty() || text.isNotEmpty() || fields.any { f -> f.sphere != null }
            it.set(lines, fields, text, GpuTransform(w, h, w, h, 1f, 0f, 0f), particles, if (!onSphere) null else if (polar != null) GpuGlobe.ofPolar(polar, backdrop) else GpuGlobe.of(cam, backdrop), overlay)
        },
        onRelease = { it.release() },
    )
}
