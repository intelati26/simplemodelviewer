package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/**
 * The size of the map pages' buttons: full size (48 dp tall, the touch target Android asks for) unless the "Compact buttons" setting trades it for map. The width of a
 * button that is only a picture is a little under that in full size, so the radar page's top row still has room for the product's name.
 */
object ButtonSize {
    var compact by mutableStateOf(AppContainer.prefs.getBoolean("compact_buttons", false))
        private set

    fun chooseCompact(on: Boolean) {
        compact = on
        AppContainer.prefs.edit { putBoolean("compact_buttons", on) }
    }

    val height: Dp get() = if (compact) 32.dp else 48.dp
    val width: Dp get() = if (compact) 32.dp else 44.dp
    val gap: Dp get() = if (compact) 6.dp else 0.dp
}

/** A boxed chip keeps its 32 dp look at either size; full size gives it the room around it, so the touch target is 48 dp without the box growing. */
internal fun Modifier.chipSize(): Modifier = (if (ButtonSize.compact) this else padding(vertical = 8.dp)).height(32.dp)
