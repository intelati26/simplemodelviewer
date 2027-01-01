package io.github.intelati26.simplemodelview

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import simplemodelview.Sector
import simplemodelview.VideoSize
import simplemodelview.Style

/**
 * The top of a model page, the same on every page that uses it: [top] (the page's own chips and menus: model, product), the lock and page menu; then the time on show
 * ([timeText]), the page's [run] control, and a line of the region (the shared chooser), Share and Reload. A page gives what is its own and gets the rest.
 * Every map page uses it: HRRR/RRFS, NBM, GFS, MRMS and REFS.
 */
@Composable
internal fun ModelHeader(
    page: String, onOpen: (String) -> Unit,
    top: @Composable RowScope.() -> Unit,
    timeText: String, busy: Boolean, run: @Composable () -> Unit,
    sector: String, onSector: (Sector) -> Unit, sectors: List<Sector> = Sector.all,
    canShare: Boolean, onShare: () -> Unit,
    notice: String? = null, onDismissNotice: () -> Unit = {},
    reloadLabel: String = "Now", onReload: (() -> Unit)? = null, canReload: Boolean = true,
    status: String?,
    modifier: Modifier = Modifier,
    /** A line under the top row for the page's product control, which needs the width. */
    product: (@Composable () -> Unit)? = null,
    /** The page's own region control (one with a globe, say), in place of the plain chooser. */
    region: (@Composable () -> Unit)? = null,
    /** The page's own ⋮ menu, in place of the one with Settings only. */
    menu: (@Composable () -> Unit)? = null,
    /** Lines at the foot of the header (what the page knows of its run, say). */
    extra: (@Composable () -> Unit)? = null,
    /** True inside a layout that already gives the panel its background and the status bar's room (ModelLayout). */
    bare: Boolean = false,
    /** Tapping the time line: UTC or local time, unless the page gives it another job (MRMS opens its time picker). */
    onTimeClick: (() -> Unit)? = null,
    /** Shorter forms of [timeText], longest first, for when it does not fit the line ("F002: 17Z"). */
    timeShort: List<String> = emptyList(),
    /** Region, Share and Reload on the time line (a page whose run control is short), not on a line of their own. */
    inline: Boolean = false,
    /** False where the page's menu has Share instead, for the row's width. */
    shareOnRow: Boolean = true,
) {
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    var regionPicker by remember { mutableStateOf(false) }
    Column(if (bare) modifier.fillMaxWidth() else modifier.fillMaxWidth().background(panel).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(ButtonSize.gap), verticalAlignment = Alignment.CenterVertically) {
            top()
            PanLockButton()
            PageMenu(page, onOpen)
            if (menu != null) menu() else SettingsMenuButton()
        }
        product?.let { Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { it() } }
        val actions: @Composable () -> Unit = {
            if (region != null) region()
            else TextButton(onClick = { regionPicker = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("$sector ▾", maxLines = 1) }
            if (shareOnRow) TextButton(onClick = onShare, enabled = canShare, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Share") }
            if (onReload != null) TextButton(onClick = onReload, enabled = canReload, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 10.dp)) { Text(reloadLabel) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FitText(listOf(timeText) + timeShort, Modifier.weight(1f).let { if (onTimeClick != null) it.clickable(onClick = onTimeClick) else it.tapLocalTimes() }, MaterialTheme.typography.bodySmall)
            if (busy) BusySpinner(Modifier.padding(end = 2.dp))
            run()
            if (inline) actions()
        }
        if (!inline) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { actions() }
        if (regionPicker) SectorPicker(sector, sectors, onGlobe = null, onMapHere = null, onPick = { regionPicker = false; onSector(it) }, onDismiss = { regionPicker = false })
        status?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        notice?.let {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onDismissNotice) { Text("OK") }
            }
        }
        extra?.invoke()
    }
}

/**
 * The Share dialog of a model page with what happens after it: a picture is made and the share sheet opens; a loop is made in the background (the Renders list and a
 * notification show how far it is) and the share sheet opens when it is done. A page gives how to make each ([makePicture], [makeLoop]) and gets the rest, so the
 * pages do not each carry this.
 */
@Composable
internal fun ModelShareDialog(
    sector: String, canLoop: Boolean, estimate: (ShareArea, VideoSize) -> Double,
    makePicture: suspend (ShareArea, VideoSize) -> java.io.File?,
    makeLoop: suspend (ShareArea, VideoSize, (Int, Int) -> Unit) -> java.io.File?,
    loopTitle: String, onNotice: (String) -> Unit, disclaimer: String, onDismiss: () -> Unit,
    globe: Boolean = false, comparing: Boolean = false, mesoAreas: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // (the dialog is hidden, not left, while a picture is made: its scope would end with it)
    var hidden by remember { mutableStateOf(false) }
    if (!hidden) ShareDialog(
        canLoop = canLoop, current = sector, globe = globe, comparing = comparing, mesoAreas = mesoAreas, onDismiss = onDismiss,
        initialSize = AppContainer.videoSize, estimate = estimate,
        onShare = { area, loop, size ->
            AppContainer.videoSize = size
            hidden = true
            scope.launch {
                try {
                    if (!loop) (makePicture(area, size) ?: throw IllegalStateException("there is no map at this time")).let { shareFile(context, it, "image/png", "Share map") }
                    else AppContainer.renders.enqueueLoop(loopTitle, onNotice) { progress -> makeLoop(area, size, progress) }
                } catch (e: Exception) {
                    onNotice("Could not make the ${if (loop) "video" else "picture"}: ${e.message}")
                } finally { onDismiss() }
            }
        },
        disclaimer = disclaimer,
    )
}

/** The shorter forms of a forecast frame's time line, longest first: "12/09 17Z (+2 h)  2/107", then "F002: 12/09 17Z", then the time alone. [position] is "2/107". */
internal fun modelTimeShort(valid: Long, leadHours: Int, position: String): List<String> {
    val c = simplemodelview.civilFromEpoch(valid)
    fun p(n: Int, w: Int = 2) = n.toString().padStart(w, '0')
    val when_ = if (LocalTimes.on) LocalTimes.day(valid) else "${p(c[1])}/${p(c[2])} ${p(c[3])}Z"
    return listOf("$when_ (+$leadHours h)  $position", "F${p(leadHours, 3)}: $when_", when_)
}

/**
 * A line of text that steps down through [options] (longest first) until one fits the width it is given; the last is cut with an ellipsis if even it does not.
 * The step starts again from the longest when the width changes (a rotation, a wider chip beside it).
 */
@Composable
internal fun FitText(options: List<String>, modifier: Modifier, style: androidx.compose.ui.text.TextStyle) {
    var step by remember { mutableIntStateOf(0) }
    var width by remember { mutableIntStateOf(0) }
    val shown = options[step.coerceAtMost(options.lastIndex)]
    Text(
        shown, modifier.onSizeChanged { if (it.width != width) { width = it.width; step = 0 } }, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && step < options.lastIndex) step += 1 },
    )
}

/** One line of text that gives up the system's larger text, as far as it has to and no further than the normal size, before it is cut. */
@Composable
internal fun ShrinkText(text: String, color: androidx.compose.ui.graphics.Color, style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current) {
    val larger = androidx.compose.ui.platform.LocalDensity.current.fontScale
    var width by remember { mutableIntStateOf(0) }
    var part by remember(text, larger, width) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    Text(
        text, Modifier.onSizeChanged { if (it.width > width) width = it.width }, color = color, style = style, fontSize = style.fontSize * part, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && part * larger > 1f) part = maxOf(part - 0.05f, 1f / larger) },
    )
}

/**
 * The tap read-out of a model page: the text with Save (when the page can save the place) and Clear. [before] is shown above it, whether or not there is a read-out
 * (alert cards, say), [after] under it (reports near the tap).
 */
@Composable
internal fun ModelReadout(
    text: String?, onSave: (() -> Unit)?, onClear: () -> Unit,
    before: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {},
    after: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {},
) {
    Column {
        BackgroundWorkLine()          // (the standard line for what runs off this page: scoring, renders)
        before()
        text?.let {
            // tight on purpose: it covers the map it describes. Clear is a cross and Save is narrow, so the lines have the width, and no room is reserved above or below
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                val action = MaterialTheme.typography.labelLarge
                if (onSave != null) Text("Save", Modifier.clickable(onClick = onSave).padding(horizontal = 8.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.primary, style = action)
                Text("\u2715", Modifier.clickable(onClickLabel = "Clear", onClick = onClear).semantics { contentDescription = "Clear" }.padding(horizontal = 14.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.primary, style = action)
            }
            after()
        }
    }
}

/**
 * The time controls of a page that steps through the frames of a run (NBM, GFS): the loop span, the time list and the slider, the range bar for a loop, and Play with
 * the step buttons. [upperAir] is the time step of the product (heights and winds have their own). [note] says a product stops short of the run, in the time list.
 */
@Composable
internal fun ModelTimeControls(
    frames: List<simplemodelview.NbmFile>, index: Int, playing: Boolean, spanHours: Int, loopTimes: Boolean, upperAir: Boolean,
    onPick: (Int) -> Unit, onTogglePlay: () -> Unit, onSpan: (Int) -> Unit, onLoopTimes: (Pair<Long, Long>?) -> Unit, loopWindow: () -> IntRange, onRestart: () -> Unit,
    note: String? = null,
) {
    val valids = frames.map { it.valid }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TimeMenu(valids, index, { i -> LocalTimes.frame(frames[i]) }, onPick, note = note)
        CompactSlider(value = index.toFloat(), onValueChange = { onPick(it.toInt()) }, valueRange = 0f..(frames.size - 1).toFloat(), modifier = Modifier.weight(1f).padding(end = 8.dp))
    }
    LoopRangeBar(valids, loopWindow, index, loopTimes, onLoopTimes, TimeStep.frames(valids, upperAir)) { onSpan(0) }
    TimeStepRow(index, frames.size, playing, onTogglePlay, onPick, loop = { NbmLoopMenu(spanHours, frames, onSpan) }, kept = TimeStep.frames(valids, upperAir)) { TimeStepMenu(upperAir, valids, onRestart) }
}

/** The bottom of a model page: the tap read-out with its Clear, the legend, the time slider with Play and the steps, and the page's disclaimer. */
@Composable
internal fun ModelFooter(
    readout: String?, onClearReadout: () -> Unit,
    style: Style?,
    index: Int, count: Int, playing: Boolean, onToggle: () -> Unit, onPick: (Int) -> Unit,
    disclaimer: String,
    modifier: Modifier = Modifier,
    onSaveReadout: (() -> Unit)? = null,
    /** True inside a layout that gives the panel its background and the navigation bar's room (ModelLayout). */
    bare: Boolean = false,
) {
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    Column(if (bare) modifier.fillMaxWidth() else modifier.fillMaxWidth().background(panel).navigationBarsPadding()) {
        ModelReadout(readout, onSaveReadout, onClearReadout)
        ModelFooterControls(style, index, count, playing, onToggle, onPick, disclaimer)
    }
}

/** The legend, the time slider with Play and the steps, and the disclaimer: the part of the footer that is the same without the read-out (the minimal layout's sheet). */
@Composable
internal fun ModelFooterControls(style: Style?, index: Int, count: Int, playing: Boolean, onToggle: () -> Unit, onPick: (Int) -> Unit, disclaimer: String) {
    Column {
        style?.let { Legend(it, emptyList()) }
        if (count > 1) {
            CompactSlider(value = index.toFloat(), onValueChange = { onPick(it.toInt()) }, valueRange = 0f..(count - 1).toFloat(), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            TimeStepRow(index, count, playing, onToggle, onPick)
        }
        Text(disclaimer, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * How a model page puts its controls over the map, the same on REFS-style pages: in the minimal interface the page's [minimal] chrome (floating pill and sheet); on a wide
 * screen a column of [head] and [foot] on the left; otherwise [head] floats over the top of the map and [foot] over the bottom, their heights reported ([onTopHeight],
 * [onBottomHeight]) so that a compare's panes can fit between them. The page decides what its head and foot hold.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ModelLayout(
    wide: Boolean,
    head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    foot: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    onTopHeight: (Int) -> Unit, onBottomHeight: (Int) -> Unit,
    minimal: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    if (MinimalUi.on) minimal()
    else if (wide) Column(
        Modifier.align(Alignment.TopStart).width(380.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
    ) { head(); foot() }
    else {
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(panel).blockTaps().onSizeChanged { onTopHeight(it.height) }.statusBarsPadding()) { head() }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(panel).blockTaps().onSizeChanged { onBottomHeight(it.height) }.navigationBarsPadding()) { foot() }
    }
}

/**
 * The frames Play and a loop video show on a page that steps through the frames of a run (NBM, GFS): those of the time step ([upperAir]: heights and winds have their own),
 * within the range chosen on the time bar ([loopTimes]); else, in a history, all of them; else the span from the start, or from the frame shown when [fromShown] is on.
 */
internal fun modelLoopFrames(
    frames: List<simplemodelview.NbmFile>, upperAir: Boolean, loopTimes: Pair<Long, Long>?, spanHours: Int, index: Int, history: Boolean, fromShown: Boolean,
): List<Int> {
    val valid = frames.map { it.valid }
    val kept = TimeStep.frames(valid, upperAir)
    loopTimes?.let { (a, b) -> simplemodelview.loopIndices(valid, a, b) }?.let { range -> return kept.filter { it in range }.ifEmpty { range.toList() } }
    if (history) return kept
    val shown = kept.indexOfFirst { it >= index }.let { if (it < 0) kept.lastIndex else it }
    return kept.slice(simplemodelview.nbmLoopWindow(kept.map { frames[it] }, spanHours, if (fromShown) shown else 0))
}

/** From the first to the last of [loop], for the range bar. */
internal fun modelLoopWindow(loop: List<Int>): IntRange = if (loop.isEmpty()) IntRange.EMPTY else loop.first()..loop.last()
