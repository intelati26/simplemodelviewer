package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The Climate Prediction Center's 6-10 day and 8-14 day outlooks of temperature and precipitation (NWS map services, one layer each: temperature 0, precipitation 1). Every area says
 * which way the odds lean (above, below, near normal) and how strongly (33% and up); where nothing leans, the chances are equal and no area is drawn. An [OutlookChoice]'s day is the
 * first day of the period: 6 for the 6-10 day outlook, 8 for the 8-14 day.
 */
object Cpc {
    const val BASE = "https://mapservices.weather.noaa.gov/vector/rest/services/outlooks"

    /** The service's service name of a period (6 or 8). */
    private fun service(day: Int) = if (day >= 8) "cpc_8_14_day_outlk" else "cpc_6_10_day_outlk"

    /** The query for the layer of [type]. The geometry is thinned to 0.05 degrees (about 5 km): 12 MB of vertices become half a megabyte. */
    fun url(day: Int, type: OutlookType): String =
        "$BASE/${service(day)}/MapServer/${if (type == OutlookType.CpcPrecip) 1 else 0}/query?where=1%3D1&outFields=prob,cat,fcst_date,start_date,end_date" +
            "&outSR=4326&maxAllowableOffset=0.05&geometryPrecision=2&f=geojson"

    /** "6-10 day" or "8-14 day". */
    fun period(day: Int) = if (day >= 8) "8-14 day" else "6-10 day"

    /** The period that covers a frame [days] after today (the UTC dates counted): 6 for days 6 to 10, 8 for 11 to 14, null elsewhere. */
    fun periodFor(days: Int): Int? = when (days) { in 6..10 -> 6; in 11..14 -> 8; else -> null }

    private val lows = listOf(33, 40, 50, 60, 70, 80, 90)

    private val warm = listOf(0xFFCC80, 0xFFA726, 0xF57C00, 0xE64A19, 0xC62828, 0x8E0000, 0x4A0000)
    private val cold = listOf(0xBBDEFB, 0x64B5F6, 0x1E88E5, 0x1565C0, 0x0D47A1, 0x311B92, 0x1A0F4F)
    private val wet = listOf(0xC8E6C9, 0x81C784, 0x43A047, 0x2E7D32, 0x1B5E20, 0x0D3B13, 0x0A2A0E)
    private val dry = listOf(0xD7CCC8, 0xBCAAA4, 0xA1887F, 0x8D6E63, 0x6D4C41, 0x4E342E, 0x3E2723)
    const val NEAR = 0x9E9E9E

    private fun band(percent: Int) = lows.indexOfLast { it <= percent }.coerceAtLeast(0)

    /** The color of a lean ("Above" / "Below") at a chance (the lower bound of its band: 33, 40, 50 ...). */
    fun color(type: OutlookType, above: Boolean, percent: Int): Int {
        val scale = if (type == OutlookType.CpcPrecip) (if (above) wet else dry) else (if (above) warm else cold)
        return scale[band(percent)]
    }

    /** "40-50% above normal" (33-40, ... 90+). */
    fun title(type: OutlookType, cat: String, percent: Int): String {
        if (cat.equals("Normal", ignoreCase = true)) return "Leaning near normal"
        val i = band(percent)
        val range = if (i == lows.lastIndex) "${lows[i]}%+" else "${lows[i]}-${lows[i + 1]}%"
        return "$range ${if (cat.equals("Above", ignoreCase = true)) "above" else "below"} normal"      // (the kind, temperature or precipitation, is in the choice's label)
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The areas of a service answer (GeoJSON with prob, cat and the dates in milliseconds). Damaged text gives no areas, never an exception; the weaker areas come first. */
    fun parse(text: String, type: OutlookType): OutlookData {
        val features = try { json.parseToJsonElement(text).jsonObject["features"]?.jsonArray } catch (e: Exception) { null } ?: return OutlookData(emptyList(), null, null, null)
        val shapes = ArrayList<OutlookShape>()
        var issued: Long? = null; var valid: Long? = null; var expires: Long? = null
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                fun seconds(key: String) = props[key]?.jsonPrimitive?.doubleOrNull?.let { (it / 1000).toLong() }
                issued = issued ?: seconds("fcst_date"); valid = valid ?: seconds("start_date"); expires = expires ?: seconds("end_date")?.plus(86400L)   // the end date is the last day's start
                val polygons = polygonsOf(obj["geometry"] as? kotlinx.serialization.json.JsonObject)
                if (polygons.isEmpty()) continue
                val cat = props["cat"]?.jsonPrimitive?.contentOrNull ?: continue
                val percent = props["prob"]?.jsonPrimitive?.doubleOrNull?.toInt() ?: continue
                val near = cat.equals("Normal", ignoreCase = true)
                val above = cat.equals("Above", ignoreCase = true)
                val color = if (near) NEAR else color(type, above, percent)
                shapes += OutlookShape(title(type, cat, percent), if (near) 1 else percent * 2 + (if (above) 1 else 0), color, polygons, shaded = true)
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return OutlookData(shapes.sortedBy { it.rank }, issued, valid, expires)
    }
}

/**
 * The Climate Prediction Center's U.S. Hazards Outlook (NWS map service `hazards/cpc_weather_hazards`): areas where a hazard is expected on some of days 3 to 7 or 8 to 14, each polygon
 * with its own `label` (High Winds, Heavy Precipitation, Heavy Rain, Flooding Likely, Heavy Snow, Frost/Freeze, Hazardous Cold, Severe Drought, ...) and its own first and last day
 * (`start_date`, `end_date`, milliseconds at 00Z; one day when they are equal). Layers: 3-7 day temperature 1, precipitation 4, wildfire and drought 7; 8-14 day 3, 6 and 8.
 * "Severe Weather" is left out: it repeats SPC's own Day 3-7 areas (checked on 22 and 23 Dec 2026), which the Overview draws from SPC.
 */
object CpcHazards {
    private const val SERVICE = "https://mapservices.weather.noaa.gov/vector/rest/services/hazards/cpc_weather_hazards/MapServer"

    /** The service layers of the outlook that starts at [day]: 8 for the 8-14 day one, else the 3-7 day one. */
    fun layers(day: Int): List<Int> = if (day >= 8) listOf(3, 6, 8) else listOf(1, 4, 7)

    /** The query of one layer (the geometry thinned to 0.05 degrees, as for [Cpc.url]). */
    fun url(layer: Int): String = "$SERVICE/$layer/query?where=1%3D1&outFields=label,start_date,end_date&outSR=4326&maxAllowableOffset=0.05&geometryPrecision=2&f=geojson"

    /** One hazard area: [start] and [end] are epoch seconds of the first and last day's 00Z. */
    class Hazard(val label: String, val start: Long, val end: Long, val polygons: List<List<DoubleArray>>)

    private val skipped = setOf("Severe Weather")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The areas of a layer's answer; damaged text gives none, never an exception. */
    fun parse(text: String): List<Hazard> {
        val features = try { json.parseToJsonElement(text).jsonObject["features"]?.jsonArray } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<Hazard>()
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                val label = props["label"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it !in skipped } ?: continue
                val start = props["start_date"]?.jsonPrimitive?.doubleOrNull?.let { (it / 1000).toLong() } ?: continue
                val end = props["end_date"]?.jsonPrimitive?.doubleOrNull?.let { (it / 1000).toLong() } ?: start
                val polygons = polygonsOf(obj["geometry"] as? kotlinx.serialization.json.JsonObject)
                if (polygons.isEmpty()) continue
                out += Hazard(label, start, maxOf(start, end), polygons)
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return out
    }

    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "26 Dec", "26-27 Dec" or "30 Dec-2 Jan" for the days a hazard covers. */
    fun dates(start: Long, end: Long): String {
        val a = civilFromEpoch(start); val b = civilFromEpoch(end)
        fun one(c: IntArray) = "${c[2]} ${months[c[1] - 1]}"
        return when {
            start == end -> one(a)
            a[1] == b[1] && a[0] == b[0] -> "${a[2]}-${one(b)}"
            else -> "${one(a)}-${one(b)}"
        }
    }

    /** How serious a hazard is (the more serious areas are drawn on top and win a tap), and its color. */
    private fun style(label: String): Pair<Int, Int> = when {
        label.contains("Occurring") -> 6 to 0x0D47A1
        label.contains("Flooding") -> 5 to 0x1976D2
        label.contains("Heavy Rain") -> 4 to 0x2E7D32
        label.contains("Heavy Snow") -> 4 to 0x5C6BC0
        label.contains("High Wind") -> 4 to 0xEF6C00
        label.contains("Heat") -> 4 to 0xC62828
        label.contains("Wildfire") || label.contains("Fire") -> 4 to 0xD84315
        label.contains("Heavy Precip") -> 3 to 0x43A047
        label.contains("Cold") -> 3 to 0x4FC3F7
        label.contains("Frost") || label.contains("Freeze") -> 2 to 0x80DEEA
        label.contains("Drought") -> 2 to 0x8D6E63
        else -> 2 to 0x757575
    }

    /** The areas as shapes, titled with their label and days; [day] (epoch seconds of a day's 00Z) keeps only the hazards that cover that day. Most serious last (drawn on top). */
    fun shapes(hazards: List<Hazard>, day: Long? = null): List<OutlookShape> = hazards
        .filter { day == null || (day >= it.start && day <= it.end) }
        .map { h -> val (rank, color) = style(h.label); OutlookShape("${h.label}, ${dates(h.start, h.end)}", rank, color, h.polygons, shaded = true) }
        .sortedBy { it.rank }

    /** A layer set as one outlook (the hazards that cover [day], when given): the times are the first start and the last end of the areas it holds. */
    fun data(hazards: List<Hazard>, day: Long? = null): OutlookData {
        val kept = hazards.filter { day == null || (day >= it.start && day <= it.end) }
        return OutlookData(shapes(kept), null, kept.minOfOrNull { it.start }, kept.maxOfOrNull { it.end }?.plus(86400L))
    }
}
