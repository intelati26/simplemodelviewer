package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/** The pages of the app: the id saved as the page last used, and the name on the page menu. */
internal val APP_PAGES = listOf("today" to "Today", "spc" to "REFS", "mrms" to "MRMS", "nbm" to "NBM", "gfs" to "GFS", "hourly" to "HRRR/RRFS", "overview" to "Overview", "compare" to "Compare", "point" to "Extended")

/** When a page looks: what is happening now (radar and the surface analysis) or what is coming (the models and the outlooks); pages that are neither have no tag. */
internal val PAGE_WHEN = mapOf("mrms" to "Now", "overview" to "Now", "spc" to "Near future", "nbm" to "Near future", "gfs" to "Near future", "hourly" to "Hourly")

internal fun pageLabel(id: String, name: String): String = PAGE_WHEN[id]?.let { "$name ($it)" } ?: name

/**
 * Simple or Advanced: which pages the app offers. Today is the home in both; Simple adds the radar, the outlook, the REFS models and the extended forecast, Advanced adds the rest.
 * An install from before the switch (it has a page saved) stays Advanced; a new one is asked once on Today.
 */
internal object AppMode {
    private val prefs get() = AppContainer.prefs
    val SIMPLE_PAGES = listOf("today", "mrms", "overview", "spc", "point")
    var simple by mutableStateOf(prefs.getString("app_mode", null) == "simple")
        private set
    /** True until the first choice is made on a new install. */
    var undecided by mutableStateOf(prefs.getString("app_mode", null) == null && !prefs.contains("page"))
        private set
    fun set(simple: Boolean) { this.simple = simple; undecided = false; prefs.edit { putString("app_mode", if (simple) "simple" else "advanced") } }
    fun offers(id: String) = !simple || id in SIMPLE_PAGES
    fun pages() = APP_PAGES.filter { offers(it.first) }
}

/** The page menu's sections, in order: where a page looks (your place, what is happening now, the models by how far out they go). A section with no page on offer (Simple mode) is not shown. */
internal val PAGE_SECTIONS = listOf(
    "My place" to listOf("today", "point"),
    "Now" to listOf("mrms", "overview"),
    "Models, next 2 days" to listOf("spc", "hourly", "compare"),
    "Models, days out" to listOf("nbm", "gfs"),
)

/** One button with the name of the page on show; it opens a list of the pages (all of them, the current one marked). */
@Composable
internal fun PageMenu(current: String, onOpen: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text((APP_PAGES.firstOrNull { it.first == current }?.second ?: "Pages") + " ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val names = APP_PAGES.toMap()
            for ((section, ids) in PAGE_SECTIONS) {
                val offered = ids.filter { AppMode.offers(it) }
                if (offered.isEmpty()) continue
                Text(section, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                for (id in offered) DropdownMenuItem(
                    text = { Text((names[id] ?: id).let { if (id == current) "$it  ✓" else it }) },
                    onClick = { open = false; if (id != current) onOpen(id) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (AppMode.simple) "Show all pages (Advanced)" else "Fewer pages (Simple)") },
                onClick = { open = false; AppMode.set(!AppMode.simple); if (!AppMode.offers(current)) onOpen("today") },
            )
        }
    }
}
