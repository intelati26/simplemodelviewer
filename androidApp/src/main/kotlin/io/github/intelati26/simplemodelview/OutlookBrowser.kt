package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.Grid
import simplemodelview.Kind
import simplemodelview.OutlookChoice
import simplemodelview.OutlookData
import simplemodelview.OutlookRepository
import simplemodelview.OutlookType
import simplemodelview.Place
import simplemodelview.Product
import simplemodelview.SpcDiscussion
import simplemodelview.SpcDiscussionText
import simplemodelview.Stop
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.formatClock
import simplemodelview.outlookAt
import simplemodelview.placeLabel

/** What an outlook of [day] can show, for the kind chips: the hazards for Days 1 and 2, the categorical map and the severe chance for Day 3, the severe chance after it. */
internal fun outlookKindsFor(day: Int): List<OutlookType> = when {
    day <= 2 -> listOf(OutlookType.Categorical, OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail, OutlookType.Rainfall)
    day == 3 -> listOf(OutlookType.Categorical, OutlookType.Probability, OutlookType.Rainfall)
    day <= 5 -> listOf(OutlookType.Probability, OutlookType.Rainfall)         // (the WPC's excessive rainfall outlook covers Days 1 to 5)
    else -> listOf(OutlookType.Probability)
}

internal fun outlookChoiceOf(day: Int, type: OutlookType): OutlookChoice = OutlookChoice(day, when {
    type == OutlookType.Rainfall && day <= 5 -> OutlookType.Rainfall
    day >= 4 -> OutlookType.Probability
    day == 3 -> if (type == OutlookType.Categorical) OutlookType.Categorical else OutlookType.Probability
    type == OutlookType.Probability -> OutlookType.Categorical
    else -> type
})

/** The forecasters' discussion: the headline and summary first, the rest on a tap. */
@Composable
internal fun OutlookTextBlock(d: SpcDiscussion?, note: String?, full: Boolean, onToggle: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("The forecasters' discussion", fontWeight = FontWeight.SemiBold)
        if (d == null) { Text(note ?: "Reading the discussion…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); return@Column }
        Text(listOfNotNull(d.title, d.issued, d.valid).joinToString("  ·  "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.headline?.let { Text(it, fontWeight = FontWeight.Medium, fontSize = 15.sp) }
        val shown = if (full) d.sections else d.sections.take(1)
        for (sec in shown) {
            Text(sec.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            for (p in sec.paragraphs) Text(p, fontSize = 14.sp, lineHeight = 20.sp)
        }
        if (d.sections.size > 1) TextButton(onClick = onToggle, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(if (full) "Show less" else "Read the full discussion") }
        if (full) d.forecaster?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private const val RAINFALL_EXPLAINER = "Excessive rainfall: the Weather Prediction Center's outlook of the chance that rain exceeds flash-flood guidance within 25 miles of a point (Marginal 5%, Slight 15%, Moderate 40%, High 70% or more). Unofficial copy of public WPC data."

/** What WPC's excessive rainfall levels mean (shown where the SPC text would be about something else). */
@Composable
internal fun RainfallExplainer() = Text(RAINFALL_EXPLAINER, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
