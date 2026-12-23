package io.github.intelati26.simplemodelview

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A padlock that moves between locked and unlocked: the shackle swings open on its left leg and lifts (a spring, so it settles with a small bounce) while the body changes
 * color, in place of a symbol that just swaps. 24 dp.
 */
@Composable
internal fun LockIcon(locked: Boolean, modifier: Modifier = Modifier) {
    val open by animateFloatAsState(if (locked) 0f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "lock")
    val body by animateColorAsState(if (locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "lockColor")
    val hole = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(24.dp)) {
        val u = size.width / 24f
        val stroke = Stroke(width = 2.2f * u, cap = StrokeCap.Round)
        // the shackle: up the left leg, over the top, down the right leg; unlocked it swings out of the body around the left leg's foot and lifts a little
        val shackle = Path().apply {
            moveTo(8f * u, 11f * u); lineTo(8f * u, 7.5f * u)
            arcTo(androidx.compose.ui.geometry.Rect(8f * u, 3.5f * u, 16f * u, 11.5f * u), 180f, 180f, false)
            lineTo(16f * u, 11f * u)
        }
        rotate(degrees = -32f * open, pivot = Offset(8f * u, 11f * u)) { drawPath(shackle, body, style = stroke) }
        drawRoundRect(body, Offset(5f * u, 11f * u), Size(14f * u, 10f * u), CornerRadius(2.5f * u))
        drawCircle(hole, 1.6f * u, Offset(12f * u, 15.5f * u))      // the keyhole
    }
}

/** The pan lock's button, for a page's header (or the minimal layout's top row): the animated padlock on a 32 dp toggle. */
@Composable
internal fun PanLockButton(modifier: Modifier = Modifier) {
    Hint(if (PanLock.on) "Pan lock on: a drag moves the crosshair" else "Lock the map to read by dragging") {
        androidx.compose.material3.IconToggleButton(
            checked = PanLock.on, onCheckedChange = { PanLock.toggle() },
            modifier = modifier.size(width = if (ButtonSize.compact) 32.dp else 40.dp, height = ButtonSize.height).semantics { contentDescription = if (PanLock.on) "Pan lock on: a drag moves the crosshair" else "Pan lock off" },
        ) { LockIcon(PanLock.on) }
    }
}
