package io.github.intelati26.simplemodelview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * A page keeps the globe's camera in the same state as everything else it shows, and a drag changes the camera at every movement of the finger. A page that reads the whole
 * state is then composed anew each time: its buttons, legends and time bar with it. So the page reads its state [exceptTurns], and only the globe reads it [Live].
 */

/** The state as the page around the globe needs it: a change for which [onlyTurned] is true (nothing but the camera differs) is not told. The camera in it may be an old one. */
@Composable
internal fun <S> StateFlow<S>.exceptTurns(onlyTurned: (S, S) -> Boolean): State<S> =
    remember(this) { distinctUntilChanged(onlyTurned) }.collectAsStateWithLifecycle(value)

/** One thing out of the state, told only when it changes. */
@Composable
internal fun <S, T> StateFlow<S>.only(pick: (S) -> T): T {
    val picked by remember(this) { map { pick(it) }.distinctUntilChanged() }.collectAsStateWithLifecycle(pick(value))
    return picked
}

/** [content] with every change of the state, the camera's too, without the page around it being composed anew. */
@Composable
internal fun <S> Live(state: StateFlow<S>, content: @Composable (S) -> Unit) {
    val s by state.collectAsStateWithLifecycle()
    content(s)
}
