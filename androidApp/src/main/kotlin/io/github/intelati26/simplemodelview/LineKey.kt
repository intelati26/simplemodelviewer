package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import simplemodelview.ContourSpec
import simplemodelview.Contours
import simplemodelview.Product
import simplemodelview.Style
import kotlin.math.abs
import kotlin.math.roundToInt

/** One entry of a map's line key: a short line in [color] (the ink the lines are drawn in) and what the lines show. */
class LineKeyItem(val color: Int, val text: String)

/** The ink a contour in [color] is drawn in: the spec's own color on the light map, a lighter tint of it on the dark one (the plain dark-gray ones turn near-white). */
internal fun contourInk(color: Int, dark: Boolean): Int {
    if (!dark) return 0xFF000000.toInt() or color
    if (color == 0x202020) return 0xFFF0F0F0.toInt()
    fun mix(c: Int) = (c + (255 - c) * 0.55).roundToInt().coerceIn(0, 255)
    return 0xFF000000.toInt() or (mix(color shr 16 and 0xFF) shl 16) or (mix(color shr 8 and 0xFF) shl 8) or mix(color and 0xFF)
}

/** What the lines of a map are, for the key under the color bar (on screen and in the shared picture). */
internal object LineKey {
    private fun number(v: Double) = if (abs(v - v.roundToInt()) < 1e-6) v.roundToInt().toString() else ((v * 10).roundToInt() / 10.0).toString()
    private fun unit(u: String) = when (u) { "F" -> " °F"; "C" -> " °C"; "%" -> "%"; "" -> ""; else -> " $u" }

    /** "Dewpoint: every 10 °F, 60 °F heavier". */
    fun describe(name: String, spec: ContourSpec, units: String): String {
        val u = unit(units)
        val heavier = when {
            spec.boldEvery <= 0 -> ""
            spec.boldEvery >= 1000 -> ", ${number(spec.boldBase)}$u heavier"
            else -> ", every ${number(spec.boldEvery)}$u heavier"
        }
        return "$name: every ${number(spec.interval)}$u$heavier" + if (spec.labelDivisor != 1.0) " (labeled in 1/${number(spec.labelDivisor)})" else ""
    }

    /** The product's own contours (when the page draws them) and each extra line layer that has a name. */
    fun of(product: Product, style: Style, contours: Boolean, fieldLines: List<FieldLines>, dark: Boolean): List<LineKeyItem> {
        val out = ArrayList<LineKeyItem>()
        if (contours) Contours.specFor(product.id, style.units)?.let { out += LineKeyItem(contourInk(it.color, dark), describe(product.title + " lines", it, style.units)) }
        for (f in fieldLines) if (f.name.isNotEmpty()) out += LineKeyItem(contourInk(f.spec.color, dark), describe(f.name, f.spec, f.style.units))
        return out
    }
}

/** The key of the lines on a map, under its color bar: a short line in the lines' own color and what it shows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LineKeyRow(items: List<LineKeyItem>) {
    if (items.isEmpty()) return
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in items) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(18.dp).height(3.dp).background(Color(i.color)))
            Text(" " + i.text, style = MaterialTheme.typography.labelSmall)
        }
    }
}
