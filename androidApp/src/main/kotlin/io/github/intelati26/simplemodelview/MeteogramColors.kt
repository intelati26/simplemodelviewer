package io.github.intelati26.simplemodelview

import androidx.compose.ui.graphics.Color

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
