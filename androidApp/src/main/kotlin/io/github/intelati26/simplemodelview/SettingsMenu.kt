package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The settings every page shares (Wi-Fi only, data saver, cache size, contact e-mail, layout, display choices), as a dialog for a page that has no view model of its own for
 * them: read from and saved to the same preferences, so the pages that do have one pick the change up when they are opened. Backup (export / import) stays on the map pages.
 */
@Composable
internal fun GlobalSettingsDialog(onDismiss: () -> Unit) {
    var settings by remember { mutableStateOf(PageSettings.read(AppContainer.prefs)) }
    SettingsDialog(settings, { settings = it; PageSettings.save(AppContainer.prefs, it) }, onExport = null, onImport = null, onDismiss = onDismiss)
}

/** The three-dot menu for a page that has none: Settings (and what the page adds in [extra]). The button owns its menu and its dialog. */
@Composable
internal fun SettingsMenuButton(extra: @Composable (close: () -> Unit) -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮", fontSize = 22.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            extra { open = false }
            DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; dialog = true })
        }
    }
    if (dialog) GlobalSettingsDialog { dialog = false }
}
