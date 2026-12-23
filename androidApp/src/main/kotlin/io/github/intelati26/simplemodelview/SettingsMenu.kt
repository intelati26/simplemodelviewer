package io.github.intelati26.simplemodelview

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import simplemodelview.Units

/**
 * The app's settings, the same on every page: everything is always listed. They are read from the preferences and saved there; a page with a view model of its own
 * passes [onChange] (and the radar page [onUnits]) so what it shows follows at once. Other pages pick a change up when they are opened. Backup (export / import) is part
 * of it; after an import the app is asked to restart, so every page starts from what was read.
 */
@Composable
internal fun AppSettingsDialog(onDismiss: () -> Unit, onChange: ((Settings) -> Unit)? = null, onUnits: ((Units) -> Unit)? = null) {
    val prefs = AppContainer.prefs
    var settings by remember { mutableStateOf(PageSettings.read(prefs)) }
    var units by remember { mutableStateOf(PageSettings.readUnits(prefs)) }
    var restartAsk by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun save(next: Settings) { settings = next; if (onChange != null) onChange(next) else PageSettings.save(prefs, next) }
    fun saveUnits(next: Units) { units = next; if (onUnits != null) onUnits(next) else PageSettings.saveUnits(prefs, next) }
    fun say(text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            say(PageSettings.export(context.contentResolver, uri, PageSettings.backup(prefs, settings, prefs.getStringSet("favorites", emptySet()).orEmpty(), AppContainer.places.places.value)))
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val backup = PageSettings.import(context.contentResolver, uri, prefs, settings, ::say, ::save) ?: return@launch
            val extras = SettingsTransfer.apply(prefs, backup)
            settings = PageSettings.read(prefs)
            units = PageSettings.readUnits(prefs)
            say(PageSettings.importedNotice(backup, extras))
            restartAsk = true
        }
    }
    if (restartAsk) RestartDialog(onLater = { restartAsk = false })
    SettingsDialog(
        settings, ::save, onExport = { exportLauncher.launch("simplemodelview-settings.json") },
        onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }, units = units, onUnits = ::saveUnits, onDismiss = onDismiss,
    )
}

/** The three-dot menu for a page that has none: Settings (and what the page adds in [extra]). The button owns its menu and its dialog. */
@Composable
internal fun SettingsMenuButton(onChange: ((Settings) -> Unit)? = null, extra: @Composable (close: () -> Unit) -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮", fontSize = 22.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            extra { open = false }
            DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; dialog = true })
        }
    }
    if (dialog) AppSettingsDialog(onDismiss = { dialog = false }, onChange = onChange)
}
