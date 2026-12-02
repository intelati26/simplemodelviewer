package io.github.intelati26.simplemodelview

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colors the forecast graph draws its data in (rain bars, wind, the temperature line, the dewpoint, the warm and cold fills, the freezing line). */
class MeteogramInks(val rain: Color, val wind: Color, val temp: Color, val dew: Color, val warm: Color, val cold: Color, val freeze: Color)

/**
 * A color scheme of the forecast graph (the Today card's and the home-screen widget's: both draw with drawMeteogram). A scheme has its colors for a dark background and for a
 * light one, since a pale tint that reads on dark disappears on light. The "classic" look of the graph keeps its own colors whatever is picked here.
 */
class MeteogramColors(val id: String, val label: String, val onDark: MeteogramInks, val onLight: MeteogramInks) {
    fun pick(light: Boolean) = if (light) onLight else onDark

    companion object {
        const val PREF = "meteo_colors"

        val STANDARD = MeteogramColors(
            "standard", "Standard",
            MeteogramInks(Color(0xFF1E6FD9), Color(0xFF2E9E4F), Color(0xFFE0663A).copy(alpha = 0.6f), Color(0xFF1AA6A6), Color(0xFFD9692A), Color(0xFF3F7FD6), Color(0xFF8E7CF0)),
            MeteogramInks(Color(0xFF1E6FD9), Color(0xFF2E9E4F), Color(0xFFD8431A).copy(alpha = 0.85f), Color(0xFF007C7C), Color(0xFFE8590C), Color(0xFF1565C0), Color(0xFF8E7CF0)),
        )

        /** The Okabe-Ito colors: told apart with the common kinds of color blindness (no red against green). */
        val COLORBLIND = MeteogramColors(
            "colorblind", "Color-blind safe",
            MeteogramInks(Color(0xFF56B4E9), Color(0xFF009E73), Color(0xFFE69F00).copy(alpha = 0.8f), Color(0xFFCC79A7), Color(0xFFD55E00), Color(0xFF56B4E9), Color(0xFFF0E442)),
            MeteogramInks(Color(0xFF0072B2), Color(0xFF009E73), Color(0xFFD55E00).copy(alpha = 0.85f), Color(0xFFCC79A7), Color(0xFFD55E00), Color(0xFF0072B2), Color(0xFF7B3294)),
        )

        /** Saturated colors. */
        val VIVID = MeteogramColors(
            "vivid", "Vivid",
            MeteogramInks(Color(0xFF2979FF), Color(0xFF00E676), Color(0xFFFF9100).copy(alpha = 0.8f), Color(0xFF18FFFF), Color(0xFFFF6D00), Color(0xFF2979FF), Color(0xFFE040FB)),
            MeteogramInks(Color(0xFF0050E6), Color(0xFF00A152), Color(0xFFE65100).copy(alpha = 0.9f), Color(0xFF00B8D4), Color(0xFFFF3D00), Color(0xFF1A40FF), Color(0xFFAA00FF)),
        )

        /** Grays: the lines and bars are told apart by their shapes and dashes. */
        val MONO = MeteogramColors(
            "mono", "Grayscale",
            MeteogramInks(Color(0xFF9E9E9E), Color(0xFFE0E0E0), Color(0xFFFFFFFF).copy(alpha = 0.6f), Color(0xFFBDBDBD), Color(0xFFBDBDBD), Color(0xFF757575), Color(0xFF9E9E9E)),
            MeteogramInks(Color(0xFF757575), Color(0xFF424242), Color(0xFF212121).copy(alpha = 0.7f), Color(0xFF616161), Color(0xFF9E9E9E), Color(0xFF616161), Color(0xFF757575)),
        )

        val all = listOf(STANDARD, COLORBLIND, VIVID, MONO)
        fun byId(id: String?): MeteogramColors = all.firstOrNull { it.id == id } ?: STANDARD
    }
}

/**
 * What the forecast graph looks like, one choice for the Today card and every forecast-graph widget (picked in Settings): the color scheme of its data, and the color of its
 * background (null: the card's own surface, and the widget's own background choice). A state, so the card follows a change at once.
 */
object MeteogramLook {
    private const val BG = "meteo_bg"
    var palette by mutableStateOf(MeteogramColors.byId(AppContainer.prefs.getString(MeteogramColors.PREF, null)))
        private set
    var background by mutableStateOf<Int?>(AppContainer.prefs.takeIf { it.contains(BG) }?.getInt(BG, 0))
        private set

    fun setPalette(context: Context, p: MeteogramColors) { AppContainer.prefs.edit().putString(MeteogramColors.PREF, p.id).apply(); palette = p; MeteogramWidgetProvider.enqueueNow(context) }

    /** [argb] null goes back to the defaults. */
    fun setBackground(context: Context, argb: Int?) {
        AppContainer.prefs.edit().apply { if (argb == null) remove(BG) else putInt(BG, argb) }.apply()
        background = argb
        MeteogramWidgetProvider.enqueueNow(context)
    }

    /** The ink (text, lines, wind arrows) that reads on [bg]: dark on a light color, light on a dark one. */
    fun inkOn(bg: Int): Color = if (Color(bg).luminance() > 0.5f) Color(0xFF202124) else Color(0xFFE8E8E8)
}

/** The Settings section of the forecast graph's colors: the scheme of the data, and a picker for the background (hue, saturation and brightness, or a few ready colors). */
@Composable
internal fun MeteogramColorSettings() {
    val context = LocalContext.current
    val palette = MeteogramLook.palette
    val bg = MeteogramLook.background
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("For the forecast graph on the Today page and the forecast-graph widgets.", style = MaterialTheme.typography.bodySmall)
        Text("Colors of the lines and bars")
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in MeteogramColors.all) FilterChip(selected = p === palette, onClick = { MeteogramLook.setPalette(context, p) }, label = { Text(p.label) })
        }
        Text("Background")
        val hsv = remember(bg) { FloatArray(3).also { android.graphics.Color.colorToHSV(bg ?: 0xFF202428.toInt(), it) } }
        var hue by remember(bg == null) { mutableFloatStateOf(hsv[0]) }
        var sat by remember(bg == null) { mutableFloatStateOf(hsv[1]) }
        var value by remember(bg == null) { mutableFloatStateOf(hsv[2]) }
        fun apply() { MeteogramLook.setBackground(context, android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))) }
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = bg == null, onClick = { MeteogramLook.setBackground(context, null) }, label = { Text("Default") })
            for (c in listOf(0xFF202428, 0xFF000000, 0xFF0B2545, 0xFF1B3A2A, 0xFF3B1F2B, 0xFFF4F4F6, 0xFFFFF3D6, 0xFFDCEBFA).map { it.toInt() }) {
                Box(
                    Modifier.size(34.dp).background(Color(c), RoundedCornerShape(6.dp)).border(if (bg == c) 3.dp else 1.dp, if (bg == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                        .clickable { android.graphics.Color.colorToHSV(c, hsv); hue = hsv[0]; sat = hsv[1]; value = hsv[2]; MeteogramLook.setBackground(context, c) },
                )
            }
        }
        Text("Hue", style = MaterialTheme.typography.labelSmall)
        Slider(value = hue, onValueChange = { hue = it; apply() }, valueRange = 0f..360f)
        Text("Saturation", style = MaterialTheme.typography.labelSmall)
        Slider(value = sat, onValueChange = { sat = it; apply() }, valueRange = 0f..1f)
        Text("Brightness", style = MaterialTheme.typography.labelSmall)
        Slider(value = value, onValueChange = { value = it; apply() }, valueRange = 0f..1f)
        val shown = bg ?: 0xFF202428.toInt()
        Box(Modifier.fillMaxWidth().height(40.dp).background(Color(shown), RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Text(if (bg == null) "Default (the app's surface; a widget's own background)" else "Sample", color = MeteogramLook.inkOn(shown), fontSize = 12.sp)
        }
        Text("A widget uses this color when its background is set to Custom; the Today card uses it unless Classic colors is on.", style = MaterialTheme.typography.bodySmall)
    }
}
