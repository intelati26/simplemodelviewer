package io.github.intelati26.simplemodelview

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Which build this is: "Version 0.5.0 (19) · io.github.intelati26.simplemodelview". The package name tells the beta (release) app from the alpha app (".alpha"). */
internal fun buildInfoLine(context: Context): String {
    val info = try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (_: Exception) { null }
    return "Version ${info?.versionName ?: "?"} (${info?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) } ?: 0}) · ${context.packageName}"
}

/** The About dialog of every page: the page's own [body], then the version of the app. */
@Composable
internal fun AboutDialog(title: String, onDismiss: () -> Unit, body: String) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(body)
                Text(buildInfoLine(context), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}
