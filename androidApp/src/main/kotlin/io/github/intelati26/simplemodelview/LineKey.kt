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
import simplemodelview.Contours
import simplemodelview.LineDesc
import simplemodelview.LineKeys
import simplemodelview.Product
import simplemodelview.Style
import kotlin.math.roundToInt

/** One entry of a map's line key: a short line in each of [colors] (the inks the lines are drawn in) and what the lines show. */
class LineKeyItem(val colors: List<Int>, val text: String, val dash: Int? = null)

/** The ink a contour in [color] is drawn in: the spec's own color on the light map, a lighter tint of it on the dark one (the plain dark-gray ones turn near-white). */
internal fun contourInk(color: Int, dark: Boolean): Int {
    if (!dark) return 0xFF000000.toInt() or color
    if (color == 0x202020) return 0xFFF0F0F0.toInt()
    fun mix(c: Int) = (c + (255 - c) * 0.55).roundToInt().coerceIn(0, 255)
    return 0xFF000000.toInt() or (mix(color shr 16 and 0xFF) shl 16) or (mix(color shr 8 and 0xFF) shl 8) or mix(color and 0xFF)
}

/** What the lines of a map are, for the key under the color bar (on screen and in the shared picture); the wording is the shared rule ([LineKeys]). */
internal object LineKey {
    /** The product's own contours (when the page draws them) and each extra line layer that has a name. */
    fun lines(product: Product, style: Style, contours: Boolean, fieldLines: List<FieldLines>, dark: Boolean): List<LineDesc> {
        val out = ArrayList<LineDesc>()
        if (contours) Contours.specFor(product.id, style.units)?.let { out += LineDesc(contourInk(it.color, dark), product.title + " lines", it, style.units) }
        for (f in fieldLines) if (f.name.isNotEmpty()) out += LineDesc(contourInk(f.spec.color, dark), f.name, f.spec, f.style.units)
        return out
    }

    fun items(lines: List<LineDesc>): List<LineKeyItem> = LineKeys.entries(lines).map { LineKeyItem(it.colors, it.text) }

    /** The key of the warning outlines on a picture (see [simplemodelview.AlertKeys]). */
    fun alerts(shapes: List<simplemodelview.AlertShape>, box: DoubleArray?): List<LineKeyItem> =
        simplemodelview.AlertKeys.entries(shapes, box).map { e -> LineKeyItem(e.colors.map { 0xFF000000.toInt() or it }, e.text, e.dash?.let { 0xFF000000.toInt() or it }) }

    fun of(product: Product, style: Style, contours: Boolean, fieldLines: List<FieldLines>, dark: Boolean): List<LineKeyItem> = items(lines(product, style, contours, fieldLines, dark))
}

/** The key of the lines on a map, under its color bar: a short line in the lines' own color and what it shows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LineKeyRow(items: List<LineKeyItem>) {
    if (items.isEmpty()) return
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in items) Row(verticalAlignment = Alignment.CenterVertically) {
            for (c in i.colors) Box(Modifier.padding(end = 2.dp).width(18.dp).height(3.dp).background(Color(c)))
            Text(i.text, Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelSmall)
        }
    }
}
