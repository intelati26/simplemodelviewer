package io.github.intelati26.simplemodelview

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/** A panel over the map keeps the taps on its empty parts: they are not meant for the map under it. */
internal fun Modifier.blockTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }
