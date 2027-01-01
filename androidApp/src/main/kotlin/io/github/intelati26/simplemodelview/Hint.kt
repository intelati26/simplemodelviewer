package io.github.intelati26.simplemodelview

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

/** A button that is only a picture says what it does when it is pressed and held. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Hint(text: String, button: @Composable () -> Unit) {
    TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(text) } }, state = rememberTooltipState()) { button() }
}

/** A small ⓘ that shows [text] when it is tapped, until the next tap anywhere; [name] is what a screen reader calls it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InfoTip(text: String, name: String, modifier: Modifier = Modifier) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(text) } }, state = state) {
        Box(modifier.clickable { scope.launch { state.show() } }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
            Text("\u24D8", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        }
    }
}
