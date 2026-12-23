package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The minimal layout (a setting): the map has the whole screen. What is left over it is a small menu button with a one-line status next to it, and, only
 * while a point is tapped, the read-out strip at the bottom. The menu button opens a sheet over the lower part of the screen with everything the normal
 * layout shows in its two strips ([menu]: the product, run, sector, share, overlays, legend, hour slider and loop controls); the map stays visible above it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoxScope.MinimalChrome(
    summary: String, busy: Boolean, panel: Color,
    readout: @Composable ColumnScope.() -> Unit,
    menu: @Composable ColumnScope.() -> Unit,
    /** The page on show and the way to another one: a button beside the menu button, so a page can be switched without opening the sheet. */
    page: String? = null, onOpenPage: ((String) -> Unit)? = null,
    /** Floating arrows at the foot of the map: one frame back / forward in time ([onStep] gets -1 or +1), shown while there is more than one frame. */
    onStep: ((Int) -> Unit)? = null, canBack: Boolean = false, canForward: Boolean = false,
    /** The time step control, floating between the arrows. */
    step: (@Composable () -> Unit)? = null,
    /** A small control after the status pill (the radar page's frame spacing); the pill gives up room to it. */
    trailing: (@Composable () -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            onClick = { open = true }, shape = CircleShape, color = panel, shadowElevation = 2.dp,
            modifier = Modifier.size(44.dp).semantics { contentDescription = "Menu" },
        ) { Box(contentAlignment = Alignment.Center) { Text("☰", style = MaterialTheme.typography.titleLarge) } }
        if (page != null && onOpenPage != null) Surface(shape = RoundedCornerShape(16.dp), color = panel, shadowElevation = 2.dp) { PageMenu(page, onOpenPage) }
        // the pan lock stays on the map in the minimal layout, where the header is folded into the sheet
        if (page != null) Surface(shape = CircleShape, color = panel, shadowElevation = 2.dp) { Box(Modifier.size(if (ButtonSize.compact) 36.dp else ButtonSize.height), contentAlignment = Alignment.Center) { PanLockButton() } }
        if (summary.isNotEmpty() || busy) Surface(shape = RoundedCornerShape(16.dp), color = panel, modifier = Modifier.weight(1f, fill = false)) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (busy) BusySpinner(size = 14.dp)
                Text(summary, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) Surface(shape = RoundedCornerShape(16.dp), color = panel, shadowElevation = 2.dp) { trailing() }
    }
    // the strip sits above the navigation bar and has a background only while it has something to show (a tapped point)
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding()) {
        // the arrows float over the map at the two corners, above the read-out strip (which has a background only while it has something to show)
        if (onStep != null && (canBack || canForward)) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            for ((delta, glyph, enabled) in listOf(Triple(-1, "\u2039", canBack), Triple(1, "\u203A", canForward))) {
                if (delta > 0 && step != null) Surface(shape = RoundedCornerShape(16.dp), color = panel, shadowElevation = 2.dp) { step() }
                Surface(
                onClick = { onStep(delta) }, enabled = enabled, shape = CircleShape, color = panel.copy(alpha = if (enabled) 0.92f else 0.45f), shadowElevation = 2.dp,
                modifier = Modifier.size(48.dp).semantics { contentDescription = if (delta < 0) "Previous time" else "Next time" },
            ) { Box(contentAlignment = Alignment.Center) { Text(glyph, style = MaterialTheme.typography.headlineMedium) } }
            }
        }
        Column(Modifier.fillMaxWidth().background(panel)) { readout() }
    }
    if (open) ModalBottomSheet(
        onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState(),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), scrimColor = Color.Transparent,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) { menu() }
    }
}

/**
 * The room a compare's two panes leave in the minimal layout: below the top row of buttons and above the navigation bar, nothing else (the strips of the normal layout are not
 * there, and their last measured heights must not be used: they left the two panes squeezed into the middle of the screen).
 */
@Composable
internal fun minimalCompareTop(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp

@Composable
internal fun minimalCompareBottom(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
