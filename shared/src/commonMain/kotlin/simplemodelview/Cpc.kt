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
