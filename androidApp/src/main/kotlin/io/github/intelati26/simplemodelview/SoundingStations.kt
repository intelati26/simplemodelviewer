package io.github.intelati26.simplemodelview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import simplemodelview.BufkitModel
import simplemodelview.BufkitStation
import simplemodelview.placeLabel
import androidx.core.content.edit

/**
 * The sounding stations the user starred: kept as text lines ("id, name, latitude, longitude" with tabs) in the preferences, so a favorite is offered from any point, near it or not.
 * Distances are worked out from the point asked about, each time.
 */
internal object SoundingFavorites {
    private const val KEY = "sounding_favorites"

    fun read(): List<BufkitStation> = AppContainer.prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size < 4) null else p[2].toDoubleOrNull()?.let { la -> p[3].toDoubleOrNull()?.let { lo -> BufkitStation(p[0], p[1], la, lo, 0.0) } }
    }

    /** Stars the station, or takes the star off; the list after the change. */
    fun toggle(station: BufkitStation): List<BufkitStation> {
        val now = read()
        val next = if (now.any { it.id == station.id }) now.filter { it.id != station.id } else now + station
        AppContainer.prefs.edit { putStringSet(KEY, next.map { "${it.id}\t${it.name.replace('\t', ' ')}\t${it.lat}\t${it.lon}" }.toSet()) }
        return next
    }
}

/** What was found for one model: its nearest stations with a file, or null when they could not be looked up. */
private class StationsFound(val model: BufkitModel, val stations: List<BufkitStation>?)

/**
 * The stations near a point that have a model sounding (BUFKIT files of Iowa State, one per ASOS airport): the nearest few for the RRFS and for the GFS. The
 * profiles themselves are not read yet; this is the station lookup.
 */
@Composable
internal fun SoundingStationsDialog(lat: Double, lon: Double, onDismiss: () -> Unit) {
    var found by remember(lat, lon) { mutableStateOf<List<StationsFound>?>(null) }
    var open by remember { mutableStateOf<Pair<BufkitStation, BufkitModel>?>(null) }
    var favorites by remember { mutableStateOf(SoundingFavorites.read()) }
    open?.let { (station, model) -> SoundingScreen(station, model) { open = null } }
    LaunchedEffect(lat, lon) {
        found = BufkitModel.entries.map { StationsFound(it, try { AppContainer.bufkit.near(lat, lon, it) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Soundings near ${placeLabel(lat, lon)}") },
        text = {
            Column {
                val result = found
                // the starred stations first, whatever their distance from this point: one tap to a sounding
                if (favorites.isNotEmpty()) {
                    Text("Favorites", Modifier.padding(top = 4.dp), fontWeight = FontWeight.Bold)
                    for (f in favorites.map { it.copy(km = simplemodelview.Bufkit.distanceKm(lat, lon, it.lat, it.lon)) }.sortedBy { it.km }) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { open = f to BufkitModel.entries.first() }.padding(vertical = 5.dp)) {
                            Text("${f.id}  \u00B7  ${if (f.km < 10) "%.1f".format(f.km) else "%.0f".format(f.km)} km", style = MaterialTheme.typography.bodyMedium)
                            Text(f.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { favorites = SoundingFavorites.toggle(f) }) { Text("\u2605", style = MaterialTheme.typography.titleLarge) }
                    }
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
                if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                else for (r in result) {
                    Text(r.model.label, Modifier.padding(top = 8.dp), fontWeight = FontWeight.Bold)
                    when {
                        r.stations == null -> Text("Could not look up stations (needs a U.S. point and the network).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        r.stations.isEmpty() -> Text("No station with a ${r.model.label} file near here.", style = MaterialTheme.typography.bodySmall)
                        else -> for (s in r.stations) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { open = s to r.model }.padding(vertical = 5.dp)) {
                                Text("${s.id}  ·  ${if (s.km < 10) "%.1f".format(s.km) else "%.0f".format(s.km)} km", style = MaterialTheme.typography.bodyMedium)
                                Text(s.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { favorites = SoundingFavorites.toggle(s) }) { Text(if (favorites.any { it.id == s.id }) "\u2605" else "\u2606", style = MaterialTheme.typography.titleLarge) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
                Text("Tap a station for its sounding, \u2606 to keep it in your favorites. Model profiles: Iowa State's BUFKIT feed; stations are the airports' ASOS ids.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}
