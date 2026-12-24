package io.github.intelati26.simplemodelview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import simplemodelview.ColorChoice
import simplemodelview.ColorScales
import simplemodelview.Style
import androidx.core.content.edit

/**
 * The color bar's choices (the range shown and the color-vision-safe colors), one per color scale, kept in the prefs; every picture and legend draws its style through
 * [styled]. [version] changes with each choice, so that the pages draw again.
 */
object ColorChoices {
    private const val KEY = "color_choices"
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    @Volatile private var all: Map<String, ColorChoice>? = null

    private fun choices(): Map<String, ColorChoice> =
        all ?: ColorScales.parse(AppContainer.prefs.getString(KEY, "").orEmpty()).also { all = it }

    fun of(style: Style): ColorChoice? = ColorScales.key(style)?.let { choices()[it] }

    /** [style] with its scale's choice in force. */
    fun styled(style: Style): Style = ColorScales.apply(style, of(style))

    fun set(style: Style, choice: ColorChoice) {
        val key = ColorScales.key(style) ?: return
        val next = choices().toMutableMap().apply { if (choice.isDefault) remove(key) else put(key, choice) }
        all = next
        AppContainer.prefs.edit { putString(KEY, ColorScales.format(next)) }
        _version.value += 1
    }
}

/** Where the range starts and ends on [stops] (indices; the end is past the last band shown) for [choice]. */
internal fun choiceRange(stops: List<simplemodelview.Stop>, choice: ColorChoice?): IntRange {
    val n = stops.size
    val a = choice?.low?.let { low -> stops.indexOfFirst { it.value >= low - 1e-9 }.takeIf { it >= 0 } ?: (n - 1) } ?: 0
    val b = choice?.high?.let { high -> stops.indexOfFirst { it.value >= high - 1e-9 }.takeIf { it >= 0 } ?: n } ?: n
    return a..maxOf(a + 1, b)
}

/** A band of [stops] the range hides. */
internal fun hiddenBand(i: Int, range: IntRange) = i < range.first || i >= range.last

/**
 * The color bar's popup: the bar itself as the track of a two-ended slider (drag the ends to hide the bands below and above), what is shown in words, Reset, and for
 * reflectivity the standard or the color-vision-safe colors. The range is kept when a handle is let go; every map drawn with this scale follows it.
 */
@androidx.compose.runtime.Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
internal fun ColorBarPopup(style: Style, stops: List<simplemodelview.Stop>, note: String? = null, onDismiss: () -> Unit) {
    val version by ColorChoices.version.collectAsState()
    val choice = androidx.compose.runtime.remember(style, version) { ColorChoices.of(style) ?: ColorChoice() }
    val n = stops.size
    var range by androidx.compose.runtime.remember(style, version) { mutableStateOf(choiceRange(stops, choice).let { it.first.toFloat()..it.last.toFloat() }) }
    val colors = ColorScales.apply(style, choice.copy(low = null, high = null)).stops.associate { it.value to it.rgb }
    fun label(i: Int) = MapRenderer.label(stops[i], style)
    val a = Math.round(range.start).coerceIn(0, n - 1); val b = Math.round(range.endInclusive).coerceIn(a + 1, n)
    val words = when {
        a == 0 && b == n -> "Showing every value"
        b == n -> "Showing ${label(a)} ${style.units} and up"
        a == 0 -> "Showing below ${label(b)} ${style.units}"
        else -> "Showing ${label(a)} to below ${label(b)} ${style.units}"
    }
    fun commit(next: ColorChoice) = ColorChoices.set(style, next)
    androidx.compose.ui.window.Popup(
        alignment = Alignment.BottomCenter, offset = androidx.compose.ui.unit.IntOffset(0, -120),
        onDismissRequest = onDismiss, properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Surface(Modifier.padding(horizontal = 10.dp).fillMaxWidth(), shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp, shadowElevation = 10.dp) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(words, style = MaterialTheme.typography.titleSmall)
                val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val thumb = SliderDefaults.colors()
                RangeSlider(
                    value = range, onValueChange = { range = it }, valueRange = 0f..n.toFloat(), steps = n - 1,
                    onValueChangeFinished = {
                        val lo = Math.round(range.start).coerceIn(0, n - 1); val hi = Math.round(range.endInclusive).coerceIn(lo + 1, n)
                        commit(choice.copy(low = if (lo == 0) null else stops[lo].value, high = if (hi == n) null else stops[hi].value))
                    },
                    startThumb = { SliderDefaults.Thumb(source, colors = thumb, thumbSize = androidx.compose.ui.unit.DpSize(6.dp, 34.dp)) },
                    endThumb = { SliderDefaults.Thumb(source, colors = thumb, thumbSize = androidx.compose.ui.unit.DpSize(6.dp, 34.dp)) },
                    // the track is the color bar: the bands the range hides are drawn faded
                    track = { _ ->
                        Row(Modifier.fillMaxWidth().height(22.dp)) {
                            for (i in 0 until n) Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000.toInt() or (colors[stops[i].value] ?: stops[i].rgb)).copy(alpha = if (hiddenBand(i, a..b)) 0.15f else 1f)))
                        }
                    },
                )
                // the numbers under the bar, as many as fit
                Row(Modifier.fillMaxWidth()) {
                    val every = maxOf(1, (n + 7) / 8)
                    for (i in 0 until n) Box(Modifier.weight(1f)) { if (i % every == 0) Text(label(i), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true)) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ColorScales.safeAvailable(style)) {
                        FilterChip(selected = !choice.safe, onClick = { commit(choice.copy(safe = false)) }, label = { Text("Standard") })
                        Spacer(Modifier.width(6.dp))
                        FilterChip(selected = choice.safe, onClick = { commit(choice.copy(safe = true)) }, label = { Text("Colorblind-safe") })
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { commit(choice.copy(low = null, high = null)) }, enabled = choice.low != null || choice.high != null) { Text("Reset") }
                }
                Text("Applies to every map with this color scale.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
