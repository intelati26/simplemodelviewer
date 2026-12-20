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
import androidx.core.content.edit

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

    /**
     * Makes the object's states now (the application's start, before any page or widget work runs): a state first made inside a composition's snapshot, or by the widget's
     * worker while the page was being composed, is "created after the snapshot was taken" for the other and crashes it when read (resizing a widget, then opening the app).
     */
    fun load(): Int = listOf(palette.id, background, skyPanel, lowPanel, gridColor, gridPercent).hashCode()      // (the values are read and returned: an empty function is removed by the release build, and the states would then be made by whoever first reads them)
    var palette by mutableStateOf(MeteogramColors.byId(AppContainer.prefs.getString(MeteogramColors.PREF, null)))
        private set
    var background by mutableStateOf<Int?>(AppContainer.prefs.takeIf { it.contains(BG) }?.getInt(BG, 0))
        private set

    /** The Classic look's two panels (null: its amber sky and charcoal temperature panel), and the grid: its color (null: the ink of the panel) and strength in percent (null: the look's own). */
    const val SKY_DEFAULT = 0xFFFFBF22.toInt()
    const val LOW_DEFAULT = 0xFF1A1C1E.toInt()
    private fun saved(key: String): Int? = AppContainer.prefs.takeIf { it.contains(key) }?.getInt(key, 0)
    var skyPanel by mutableStateOf(saved("meteo_sky")); private set
    var lowPanel by mutableStateOf(saved("meteo_low")); private set
    var gridColor by mutableStateOf(saved("meteo_grid")); private set
    var gridPercent by mutableStateOf(saved("meteo_grid_alpha")); private set

    private fun store(key: String, value: Int?) { AppContainer.prefs.edit { if (value == null) remove(key) else putInt(key, value) } }
    fun setSkyPanel(context: Context, argb: Int?) { store("meteo_sky", argb); skyPanel = argb; MeteogramWidgetProvider.enqueueNow(context) }
    fun setLowPanel(context: Context, argb: Int?) { store("meteo_low", argb); lowPanel = argb; MeteogramWidgetProvider.enqueueNow(context) }
    fun setGridColor(context: Context, argb: Int?) { store("meteo_grid", argb); gridColor = argb; MeteogramWidgetProvider.enqueueNow(context) }
    fun setGridPercent(context: Context, percent: Int?) { store("meteo_grid_alpha", percent); gridPercent = percent; MeteogramWidgetProvider.enqueueNow(context) }

    fun setPalette(context: Context, p: MeteogramColors) { AppContainer.prefs.edit { putString(MeteogramColors.PREF, p.id) }; palette = p; MeteogramWidgetProvider.enqueueNow(context) }

    /** [argb] null goes back to the defaults. */
    fun setBackground(context: Context, argb: Int?) {
        AppContainer.prefs.edit { if (argb == null) remove(BG) else putInt(BG, argb) }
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
        ColorChoice("Background", bg, null, "Default (the app's surface; a widget's own background)", listOf(0xFF202428, 0xFF000000, 0xFF0B2545, 0xFF1B3A2A, 0xFF3B1F2B, 0xFFF4F4F6, 0xFFFFF3D6, 0xFFDCEBFA).map { it.toInt() }) { MeteogramLook.setBackground(context, it) }
        Text("A widget uses this color when its background is set to Custom; the Today card uses it unless Classic colors is on.", style = MaterialTheme.typography.bodySmall)
        Text("Classic colors: the two panels", style = MaterialTheme.typography.titleSmall)
        ColorChoice("Sky panel (clouds, rain, wind)", MeteogramLook.skyPanel, MeteogramLook.SKY_DEFAULT, "Default (amber)", listOf(0xFFFFBF22, 0xFFFFD98A, 0xFFB8D8F0, 0xFFCFD8DC, 0xFF37474F, 0xFF0B2545, 0xFF000000, 0xFFFFFFFF).map { it.toInt() }) { MeteogramLook.setSkyPanel(context, it) }
        ColorChoice("Temperature panel", MeteogramLook.lowPanel, MeteogramLook.LOW_DEFAULT, "Default (charcoal)", listOf(0xFF1A1C1E, 0xFF000000, 0xFF0B2545, 0xFF1B3A2A, 0xFF3B1F2B, 0xFF37474F, 0xFFF4F4F6, 0xFFDCEBFA).map { it.toInt() }) { MeteogramLook.setLowPanel(context, it) }
        Text("Grid lines", style = MaterialTheme.typography.titleSmall)
        ColorChoice("Grid color", MeteogramLook.gridColor, null, "Automatic (the panel's text color)", listOf(0xFFFFFFFF, 0xFF000000, 0xFF9E9E9E, 0xFF1E6FD9, 0xFFD8431A, 0xFF2E9E4F).map { it.toInt() }, fineTune = false) { MeteogramLook.setGridColor(context, it) }
        val percent = MeteogramLook.gridPercent
        Text(if (percent == null) "Grid strength: the look's own" else "Grid strength: $percent%", style = MaterialTheme.typography.labelSmall)
        Slider(value = (percent ?: 17).toFloat(), onValueChange = { MeteogramLook.setGridPercent(context, it.toInt()) }, valueRange = 0f..60f)
        FilterChip(selected = percent == null, onClick = { MeteogramLook.setGridPercent(context, null) }, label = { Text("Default strength") })
    }
}

/**
 * One color to choose: ready colors, "default" ([current] null), and hue / saturation / brightness sliders to fine-tune ([fineTune] off: only the ready colors). [startAt]
 * is where the sliders begin while nothing is chosen (the default color, when it has one).
 */
@Composable
private fun ColorChoice(title: String, current: Int?, startAt: Int?, defaultLabel: String, ready: List<Int>, fineTune: Boolean = true, onSet: (Int?) -> Unit) {
    Text(title)
    val hsv = remember(current) { FloatArray(3).also { android.graphics.Color.colorToHSV(current ?: startAt ?: 0xFF202428.toInt(), it) } }
    var hue by remember(current == null) { mutableFloatStateOf(hsv[0]) }
    var sat by remember(current == null) { mutableFloatStateOf(hsv[1]) }
    var value by remember(current == null) { mutableFloatStateOf(hsv[2]) }
    fun apply() { onSet(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))) }
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = current == null, onClick = { onSet(null) }, label = { Text("Default") })
        for (c in ready) {
            Box(
                Modifier.size(34.dp).background(Color(c), RoundedCornerShape(6.dp)).border(if (current == c) 3.dp else 1.dp, if (current == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                    .clickable { android.graphics.Color.colorToHSV(c, hsv); hue = hsv[0]; sat = hsv[1]; value = hsv[2]; onSet(c) },
            )
        }
    }
    if (fineTune) {
        Text("Hue", style = MaterialTheme.typography.labelSmall)
        Slider(value = hue, onValueChange = { hue = it; apply() }, valueRange = 0f..360f)
        Text("Saturation", style = MaterialTheme.typography.labelSmall)
        Slider(value = sat, onValueChange = { sat = it; apply() }, valueRange = 0f..1f)
        Text("Brightness", style = MaterialTheme.typography.labelSmall)
        Slider(value = value, onValueChange = { value = it; apply() }, valueRange = 0f..1f)
        val shown = current ?: startAt ?: 0xFF202428.toInt()
        Box(Modifier.fillMaxWidth().height(40.dp).background(Color(shown), RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Text(if (current == null) defaultLabel else "Sample", color = MeteogramLook.inkOn(shown), fontSize = 12.sp)
        }
    } else if (current == null) Text(defaultLabel, style = MaterialTheme.typography.bodySmall)
}
