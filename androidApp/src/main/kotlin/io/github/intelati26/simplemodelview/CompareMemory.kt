package io.github.intelati26.simplemodelview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.core.content.edit

/**
 * What each page had in its compare's second pane, as a short text under [key] in the preferences (so a settings backup carries it): written while a compare
 * is on, and read when one is turned on again, which brings that product back.
 */
internal class CompareMemory(private val key: String) {
    val saved: String? get() = AppContainer.prefs.getString(key, null)

    /** Keeps what [second] gives for each state: its text while a compare shows something that can be kept, else null (what was kept stays). */
    fun <S> follow(scope: CoroutineScope, states: Flow<S>, second: (S) -> String?) {
        scope.launch { states.map(second).filterNotNull().distinctUntilChanged().collect { AppContainer.prefs.edit { putString(key, it) } } }
    }
}
