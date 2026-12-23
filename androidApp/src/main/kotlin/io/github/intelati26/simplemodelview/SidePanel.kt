package io.github.intelati26.simplemodelview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * A panel that slides in from the right edge over the page, leaving the map beside it undimmed, so a layer can be switched while watching what it does. The arrow tab
 * on its edge, a tap outside it, or Back closes it.
 */
@Composable
internal fun SidePanel(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
            AnimatedVisibility(shown, enter = slideInHorizontally { it }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = onDismiss, shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp), tonalElevation = 6.dp,
                        modifier = Modifier.semantics { contentDescription = "Close panel" },
                    ) { Text("›", Modifier.padding(horizontal = 8.dp, vertical = 20.dp), fontSize = 22.sp) }
                    Surface(Modifier.width(272.dp).fillMaxHeight(), tonalElevation = 6.dp) {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = onDismiss) { Text("Done") }
                            }
                            HorizontalDivider()
                            content()
                        }
                    }
                }
            }
        }
    }
}
