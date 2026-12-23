package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A small arrow beside the product chip that steps to the previous (‹) or next (›) product in the picker's order. */
@Composable
internal fun ProductStepButton(next: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Hint(if (next) "Next product" else "Previous product") {
        TextButton(
            onClick = onClick, enabled = enabled,
            modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width).semantics { contentDescription = if (next) "Next product" else "Previous product" },
            contentPadding = PaddingValues(horizontal = 6.dp),
        ) { Text(if (next) "›" else "‹", fontSize = 24.sp) }
    }
}

/** A line under the timeline: back (‹), Play / Pause and forward (›) one time step, with the place in the list ("12 / 48"). Used by the model pages and MRMS. */
@Composable
internal fun TimeStepRow(index: Int, count: Int, playing: Boolean, onToggle: () -> Unit, onPick: (Int) -> Unit, loopToggle: Boolean = false,
    /** The page's one Loop menu (length, start, range bar), at the end of the line; in place of the bare range-bar toggle. */
    loop: (@Composable () -> Unit)? = null,
    /** The frames the arrows go to (null: every one), and the control that chooses the step. */
    kept: List<Int>? = null, step: (@Composable () -> Unit)? = null,
) {
    val back = if (kept == null) (index - 1).takeIf { it >= 0 } else simplemodelview.stepNeighbor(kept, index, -1)
    val forward = if (kept == null) (index + 1).takeIf { it < count } else simplemodelview.stepNeighbor(kept, index, 1)
    androidx.compose.foundation.layout.Row(
        androidx.compose.ui.Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { back?.let(onPick) }, enabled = back != null,
            modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 40.dp else maxOf(40.dp, ButtonSize.width)).semantics { contentDescription = "Previous time" }, contentPadding = PaddingValues(horizontal = 12.dp),
        ) { Text("\u2039", fontSize = 24.sp) }
        TextButton(
            onClick = onToggle, modifier = Modifier.height(ButtonSize.height).widthIn(min = 56.dp).semantics { contentDescription = if (playing) "Pause" else "Play" }, contentPadding = PaddingValues(horizontal = 10.dp),
        ) { Text(if (playing) "\u275A\u275A" else "\u25B6", fontSize = 18.sp) }
        TextButton(
            onClick = { forward?.let(onPick) }, enabled = forward != null,
            modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 40.dp else maxOf(40.dp, ButtonSize.width)).semantics { contentDescription = "Next time" }, contentPadding = PaddingValues(horizontal = 12.dp),
        ) { Text("\u203A", fontSize = 24.sp) }
        Text("${index + 1} / $count", Modifier.padding(start = 8.dp), style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        step?.invoke()
        if (loop != null) loop() else if (loopToggle && count >= 3) LoopToggle()
    }
}

/**
 * The whole time control on one line: Play / Pause, back, the slider, forward, and (with [loopMenu]) a Loop button holding how many frames the loop covers, where it
 * starts and the range bar. The place in the list is not repeated here: the page's top line shows it.
 */
@Composable
internal fun TimeBar(
    index: Int, count: Int, playing: Boolean, onToggle: () -> Unit, onPick: (Int) -> Unit, loopMenu: Boolean, length: Int, onLength: (Int) -> Unit,
    /** More rows at the end of the Loop menu (the radar page's history spans); they get a function that closes it. */
    more: (@Composable (close: () -> Unit) -> Unit)? = null,
    /** The frames the arrows visit (null: every one). */
    kept: List<Int>? = null,
    /** A control of the page's own at the end of the line. */
    trailing: (@Composable () -> Unit)? = null,
) {
    val back = if (kept == null) (index - 1).takeIf { it >= 0 } else simplemodelview.stepNeighbor(kept, index, -1)
    val forward = if (kept == null) (index + 1).takeIf { it < count } else simplemodelview.stepNeighbor(kept, index, 1)
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(
            onClick = onToggle, modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 44.dp else maxOf(44.dp, ButtonSize.width)).semantics { contentDescription = if (playing) "Pause" else "Play" }, contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text(if (playing) "\u275A\u275A" else "\u25B6", fontSize = 18.sp) }
        TextButton(
            onClick = { back?.let(onPick) }, enabled = back != null,
            modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 36.dp else maxOf(36.dp, ButtonSize.width)).semantics { contentDescription = "Previous time" }, contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("\u2039", fontSize = 24.sp) }
        CompactSlider(value = index.toFloat(), onValueChange = { onPick(it.toInt()) }, valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(), modifier = Modifier.weight(1f))
        TextButton(
            onClick = { forward?.let(onPick) }, enabled = forward != null,
            modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 36.dp else maxOf(36.dp, ButtonSize.width)).semantics { contentDescription = "Next time" }, contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("\u203A", fontSize = 24.sp) }
        if (loopMenu) LoopButton(length, count, onLength, more)
        trailing?.invoke()
    }
}

/** A slider that takes [height] of the screen instead of the 48 dp a Material slider reserves (its track and handle are drawn in the middle of that and kept). */
internal fun Modifier.compactSlider(height: androidx.compose.ui.unit.Dp = 26.dp): Modifier = this.then(Modifier.layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val h = height.roundToPx().coerceAtMost(p.height)
    layout(p.width, h) { p.place(0, -(p.height - h) / 2) }
})

/** The time and level sliders: a slim handle and track in a shorter row than the Material default. */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
internal fun CompactSlider(
    value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier,
    steps: Int = 0, onValueChangeFinished: (() -> Unit)? = null,
) {
    val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    // A range of no width (one frame, one level) makes the thumb position NaN and the layout throws "Cannot round NaN value": widen it and keep the value inside
    val range = if (valueRange.endInclusive > valueRange.start) valueRange else valueRange.start..(valueRange.start + 1f)
    androidx.compose.material3.Slider(
        value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range, steps = if (range === valueRange) steps else 0, onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.compactSlider(),
        interactionSource = source,
        thumb = { androidx.compose.material3.SliderDefaults.Thumb(source, thumbSize = androidx.compose.ui.unit.DpSize(5.dp, 20.dp)) },
        track = { st -> androidx.compose.material3.SliderDefaults.Track(st, Modifier.height(6.dp), drawStopIndicator = null, thumbTrackGapSize = 2.dp, trackInsideCornerSize = 2.dp) },
    )
}
