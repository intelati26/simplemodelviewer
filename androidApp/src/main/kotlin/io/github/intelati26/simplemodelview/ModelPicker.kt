package io.github.intelati26.simplemodelview

import androidx.compose.runtime.Composable
import simplemodelview.GfsProduct
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.Style

/** The buckets of the GFS and HRRR/RRFS product pickers, in order (the REFS and NBM pickers have buckets too). */
internal val MODEL_GROUPS = listOf("Winds aloft", "Radar (simulated)", "Temperature", "Rain and snow", "Pressure and moisture", "Wind", "Storms")

/** The bucket of a GFS or HRRR/RRFS product by its id. */
internal fun modelGroup(id: String): String = when {
    id == "hw" -> "Winds aloft"
    id.startsWith("refc") || id.startsWith("refd") -> "Radar (simulated)"
    id.startsWith("t2m") || id.startsWith("td2m") || id.startsWith("t850") || id.startsWith("t925") -> "Temperature"
    id.startsWith("apcp") || id.startsWith("snod") || id.startsWith("asnow") || id.startsWith("weasd") || id.startsWith("cpofp") || id.startsWith("ptype") -> "Rain and snow"
    id.startsWith("pmsl") || id.startsWith("pwat") -> "Pressure and moisture"
    id.startsWith("gust") || id.startsWith("wind10") -> "Wind"
    id.contains("cape") || id.contains("cin") || id.startsWith("uh") || id.startsWith("wm") || id.startsWith("srh") -> "Storms"
    else -> "Pressure and moisture"
}

/** The GFS and HRRR/RRFS products in the same bucketed, searchable picker with favorites as the REFS and NBM pages have. [extra] are entries that are not a [GfsProduct] (the GFS's heights and winds). */
@Composable
internal fun ModelProductPicker(
    products: List<GfsProduct>, extra: List<Pair<String, String>> = emptyList(), current: String?, favorites: Set<String>,
    onToggle: (String) -> Unit, onPick: (String) -> Unit, onDismiss: () -> Unit, topItem: (@Composable () -> Unit)? = null,
) {
    val list = extra.map { (id, title) -> Product(id, title, modelGroup(id), Style(), false, null, Grid.REFS) } + products.map { Product(it.id, it.title, modelGroup(it.id), it.style, false, null, Grid.REFS) }
    ProductPicker(list, list.firstOrNull { it.id == current }, favorites, onToggle = { onToggle(it.id) }, onPick = { onPick(it.id) }, onDismiss = onDismiss, groups = MODEL_GROUPS, topItem = topItem)
}
