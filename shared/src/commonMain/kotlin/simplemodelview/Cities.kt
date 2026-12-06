package simplemodelview

class City(val name: String, val lat: Double, val lon: Double, val population: Int)

/** wX's city list ("state, name, lat, west lon, population" a line), the largest first. A line that does not read is left out. */
fun parseCities(text: String): List<City> = text.lineSequence().mapNotNull { line ->
    val c = line.split(",")
    if (c.size < 5) return@mapNotNull null
    val lat = c[2].trim().toDoubleOrNull() ?: return@mapNotNull null
    val lon = c[3].trim().toDoubleOrNull() ?: return@mapNotNull null
    City(c[1].trim(), lat, -kotlin.math.abs(lon), c[4].trim().toIntOrNull() ?: 0)
}.sortedByDescending { it.population }.toList()
