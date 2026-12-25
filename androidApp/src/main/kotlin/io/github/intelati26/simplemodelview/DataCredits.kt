package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

/** Whose data the app shows. ECMWF's sentences are the ones its terms of use ask of a service built on its open data (https://apps.ecmwf.int/datasets/licenses/general/). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DataCredits() {
    val uri = LocalUriHandler.current
    @Composable fun Source(name: String, text: String) = Column {
        Text(name, style = MaterialTheme.typography.bodyMedium)
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
    @Composable fun Link(label: String, to: String) = TextButton(onClick = { uri.openUri(to) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(label) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Source(
            "ECMWF (AIFS)",
            "This service is based on data and products of the European Centre for Medium-Range Weather Forecasts (ECMWF). Source: www.ecmwf.int. This ECMWF data is published " +
                "under a Creative Commons Attribution 4.0 International (CC BY 4.0) license. ECMWF does not accept any liability whatsoever for any error or omission in the data, " +
                "their availability, or for any loss or damage arising from their use. Modified here: cropped, reprojected, converted and colored. Surface fields come by way of dynamical.org.",
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Link("ECMWF", "https://www.ecmwf.int")
            Link("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/")
            Link("dynamical.org", "https://dynamical.org")
        }
        Source("NOAA / NWS", "SPC, MRMS, NBM, GFS, HRRR, RRFS and REFS; NSSL's experimental MPAS.")
        Source("CIMSS, University of Wisconsin-Madison", "LightningCast and ProbSevere.")
        Source("Iowa State University", "BUFKIT sounding profiles.")
        Source("Place search", "Wikipedia, \u00A9 OpenStreetMap contributors.")
        Source("Map lines and cities", "From the wX project (GPLv3).")
        Source("Highways", "U.S. Census Bureau (2026 TIGER/Line) and Bureau of Transportation Statistics.")
    }
}
