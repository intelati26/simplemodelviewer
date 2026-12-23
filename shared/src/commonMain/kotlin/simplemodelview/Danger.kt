package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One warning or watch of the NWS alerts API, with how dangerous it says it is. [tier]: 3 an emergency (a tornado emergency, a flash flood emergency), 2 a dangerous one (a confirmed
 * tornado or a considerable tornado threat, a destructive thunderstorm, a considerable flash flood threat, a particularly dangerous situation watch), 1 a notable one (any tornado warning, a
 * considerable thunderstorm threat), 0 an ordinary one. [note] says why in words. [rings] are the warning's polygon (a watch has none here: it is by county).
 */
class DangerAlert(
    val event: String, val area: String, val issued: Long?, val expires: Long?, val tier: Int, val note: String, val headline: String, val description: String,
    val rings: List<DoubleArray>,
    val onset: Long? = null, val gustMph: Int? = null, val id: String = "",
) {
    val isWarning: Boolean get() = event.endsWith("Warning")
    val isWatch: Boolean get() = event.endsWith("Watch")
}

object Danger {
    private val noteGust = Regex("""(\d{2,3})\s*mph""", RegexOption.IGNORE_CASE)
    /** The forecast hazards beside the storms: wind, winter weather and fire weather products, which the NWS issues a day or more ahead. */
    val forecastEvents = listOf(
        "Extreme Wind Warning", "High Wind Warning", "High Wind Watch", "Wind Advisory", "Blizzard Warning", "Ice Storm Warning", "Winter Storm Warning", "Winter Storm Watch",
        "Red Flag Warning", "Fire Weather Watch",
        "Excessive Heat Warning", "Excessive Heat Watch", "Heat Advisory", "Extreme Cold Warning", "Extreme Cold Watch", "Wind Chill Warning", "Wind Chill Advisory",
        "Dense Fog Advisory", "Flash Flood Watch", "Flood Watch", "Winter Weather Advisory", "Lake Effect Snow Warning",
    )

    /** The 48 states and DC: the overview is of the contiguous country, and the API also lists Alaska, Hawaii and the territories. */
    const val CONUS_AREA = "AL,AZ,AR,CA,CO,CT,DE,DC,FL,GA,ID,IL,IN,IA,KS,KY,LA,ME,MD,MA,MI,MN,MS,MO,MT,NE,NV,NH,NJ,NM,NY,NC,ND,OH,OK,OR,PA,RI,SC,SD,TN,TX,UT,VT,VA,WA,WV,WI,WY"

    /** "3 High Wind Warnings", "1 Wind Advisory", "36 Wind Advisories". */
    fun plural(n: Int, event: String): String = "$n " + if (n == 1) event else if (event.endsWith("y")) event.dropLast(1) + "ies" else if (event.endsWith("ch")) event + "es" else event + "s"

    /** The colors of the forecast hazards on the map (0xRRGGBB). */
    val forecastColors = mapOf(
        "Extreme Wind Warning" to 0xFF8C00, "High Wind Warning" to 0xDAA520, "High Wind Watch" to 0xB8860B, "Wind Advisory" to 0xD2B48C, "Blizzard Warning" to 0xFF4500,
        "Ice Storm Warning" to 0x8B008B, "Winter Storm Warning" to 0xFF69B4, "Winter Storm Watch" to 0x4682B4, "Red Flag Warning" to 0xFF1493, "Fire Weather Watch" to 0xFFDEAD,
        "Excessive Heat Warning" to 0xC71585, "Excessive Heat Watch" to 0xFF4500, "Heat Advisory" to 0xFF7F50, "Extreme Cold Warning" to 0x0000FF, "Extreme Cold Watch" to 0x0000CD,
        "Wind Chill Warning" to 0xB0C4DE, "Wind Chill Advisory" to 0xAFEEEE, "Dense Fog Advisory" to 0x708090, "Flash Flood Watch" to 0x2E8B57, "Flood Watch" to 0x2E8B57,
        "Winter Weather Advisory" to 0x7B68EE, "Lake Effect Snow Warning" to 0x008B8B,
    )

    /** The highest gust the text promises ("gusts up to 65 mph", "gusts as high as 70 mph"), in mph; null when it names none. */
    fun gustOf(text: String): Int? =
        Regex("""gusts?\s+(?:up\s+to|as\s+high\s+as|to|near|around)\s+(\d{2,3})\s*mph""", RegexOption.IGNORE_CASE).findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()

    /** True when the alert is in force at some time of [start, end) (epoch seconds): it begins before the end and ends after the start. */
    fun overlaps(a: DangerAlert, start: Long, end: Long): Boolean = (a.onset ?: a.issued ?: 0L) < end && (a.expires ?: Long.MAX_VALUE) > start

    val events = listOf("Tornado Warning", "Severe Thunderstorm Warning", "Flash Flood Warning", "Tornado Watch", "Severe Thunderstorm Watch", "Flash Flood Watch")

    /** The alerts API's list of the active alerts of these events (actual alerts only, no tests). */
    val url: String get() = "https://api.weather.gov/alerts/active?status=actual&area=$CONUS_AREA&event=" + urlEncode(events.joinToString(","))

    /** The NWS's special weather statements: its short notices of a notable but sub-warning storm or hazard (strong storms, gusty winds, dense fog, ...). */
    const val STATEMENT = "Special Weather Statement"
    const val TORNADO_POSSIBLE = "Tornado possible"
    val statementUrl: String get() = "https://api.weather.gov/alerts/active?status=actual&area=$CONUS_AREA&event=" + urlEncode(STATEMENT)

    /** The same list for the forecast hazards. */
    val forecastUrl: String get() = "https://api.weather.gov/alerts/active?status=actual&area=$CONUS_AREA&event=" + urlEncode(forecastEvents.joinToString(","))

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun param(parameters: JsonObject?, key: String): String? =
        (parameters?.get(key) as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** How dangerous an alert is, from the API's parameters, and the text as a second source (emergencies and PDS watches are also said in the text). */
    fun tierOf(event: String, parameters: JsonObject?, text: String): Pair<Int, String> {
        val upper = text.uppercase()
        val tornadoThreat = param(parameters, "tornadoDamageThreat")?.uppercase()
        val floodThreat = param(parameters, "flashFloodDamageThreat")?.uppercase()
        val stormThreat = param(parameters, "thunderstormDamageThreat")?.uppercase()
        val observed = param(parameters, "tornadoDetection")?.uppercase()?.contains("OBSERVED") == true
        val gust = param(parameters, "maxWindGust"); val hail = param(parameters, "maxHailSize")?.takeIf { h -> (h.filter { c -> c.isDigit() || c == '.' }.toDoubleOrNull() ?: 0.0) > 0.0 }       // (no hail is "0.00 IN")
        return when (event) {
            "Tornado Warning" -> when {
                tornadoThreat == "CATASTROPHIC" || "TORNADO EMERGENCY" in upper -> 3 to "Tornado emergency"
                tornadoThreat == "CONSIDERABLE" -> 2 to (if (observed) "Confirmed tornado, considerable damage threat" else "Considerable damage threat")
                observed -> 2 to "Confirmed tornado"
                else -> 1 to "Radar-indicated rotation"
            }
            "Flash Flood Warning" -> when {
                floodThreat == "CATASTROPHIC" || "FLASH FLOOD EMERGENCY" in upper -> 3 to "Flash flood emergency"
                floodThreat == "CONSIDERABLE" -> 2 to "Considerable damage threat"
                else -> 0 to ""
            }
            "Severe Thunderstorm Warning" -> {
                val size = listOfNotNull(gust?.let { "$it gusts" }, hail?.let { "$it in hail" }).joinToString(", ")
                // the "tornado possible" tag: said first in the note; the tier stays with the damage threat
                val possible = param(parameters, "tornadoDetection")?.uppercase()?.contains("POSSIBLE") == true
                val flagged = when {
                    stormThreat == "DESTRUCTIVE" -> 2 to "Destructive" + if (size.isNotEmpty()) ": $size" else ""
                    stormThreat == "CONSIDERABLE" -> 1 to "Considerable" + if (size.isNotEmpty()) ": $size" else ""
                    else -> 0 to size
                }
                if (possible) flagged.first to listOf(TORNADO_POSSIBLE, flagged.second).filter { it.isNotEmpty() }.joinToString(" · ") else flagged
            }
            "Tornado Watch", "Severe Thunderstorm Watch" -> if ("PARTICULARLY DANGEROUS SITUATION" in upper) 2 to "Particularly dangerous situation" else 0 to ""
            // a special weather statement is usually about a marginal storm (gusts near 50 mph, small hail): notable when it says so, and the note says what
            STATEMENT -> {
                val g = gustOf(text)
                val hail = Regex("""\b(pea|penny|nickel|quarter|half dollar|golf ball)[- ]?(?:size|sized)?\s*hail""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
                if ("THUNDERSTORM" in upper && ((g ?: 0) >= 50 || hail != null)) 1 to listOfNotNull(g?.let { "Gusts to $it mph" }, hail?.let { "${it.lowercase()}-size hail" }).joinToString(", ") else 0 to ""
            }
            "Extreme Wind Warning" -> 3 to "Extreme wind" + (gustOf(text)?.let { ": gusts to $it mph" } ?: "")
            "High Wind Warning", "High Wind Watch", "Wind Advisory" -> {
                val g = gustOf(text)
                val base = if (event == "High Wind Warning") 1 else 0
                val tier = when { g != null && g >= 58 -> 2; g != null && g >= 50 -> maxOf(base, 1); else -> base }
                tier to (g?.let { "Gusts to $it mph" } ?: "")
            }
            "Blizzard Warning", "Ice Storm Warning" -> 2 to ""
            "Winter Storm Warning", "Red Flag Warning", "Excessive Heat Warning", "Extreme Cold Warning" -> 1 to ""
            else -> 0 to ""
        }
    }

    /** The active alerts of the API's GeoJSON reply, expired ones dropped; damaged text gives an empty list. Most dangerous first, then soonest to expire. */
    fun parse(text: String, now: Long, wanted: List<String> = events): List<DangerAlert> {
        val features = try { json.parseToJsonElement(text).jsonObject["features"]?.jsonArray } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<DangerAlert>()
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val p = obj["properties"]?.jsonObject ?: continue
                val event = p["event"]?.jsonPrimitive?.contentOrNull ?: continue
                if (event !in wanted) continue
                if (p["status"]?.jsonPrimitive?.contentOrNull?.let { it != "Actual" } == true) continue
                val expires = (p["ends"]?.jsonPrimitive?.contentOrNull ?: p["expires"]?.jsonPrimitive?.contentOrNull)?.let(::parseIsoWithOffset)
                if (expires != null && expires < now) continue
                val issued = (p["sent"]?.jsonPrimitive?.contentOrNull)?.let(::parseIsoWithOffset)
                val onset = (p["onset"]?.jsonPrimitive?.contentOrNull ?: p["effective"]?.jsonPrimitive?.contentOrNull)?.let(::parseIsoWithOffset)
                val headline = p["headline"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val description = p["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val (tier, note) = tierOf(event, p["parameters"] as? JsonObject, "$headline\n$description")
                out += DangerAlert(event, p["areaDesc"]?.jsonPrimitive?.contentOrNull.orEmpty(), issued, expires, tier, note, headline, description, ringsOf(obj["geometry"] as? JsonObject),
                    onset, gustOf("$headline\n$description"), p["id"]?.jsonPrimitive?.contentOrNull.orEmpty())
            } catch (e: Exception) { /* one damaged alert does not hide the others */ }
        }
        return out.sortedWith(compareByDescending<DangerAlert> { it.tier }.thenBy { it.expires ?: Long.MAX_VALUE })
    }

    /**
     * How dangerous an alert is, as one number to sort by (higher first): a tornado (emergency, confirmed or considerable, any warning), then a destructive wind (an extreme wind
     * warning, any gust of 60 mph or more), flooding that threatens lives (a flash flood emergency, then a considerable threat), the tornado watch, the flash flood warning, gusts of 50 mph or more,
     * other severe thunderstorm warnings and watches, winter storms, fire weather, heat and cold, the flood and other watches, advisories, fog, and last the special weather statement.
     */
    fun rank(a: DangerAlert): Int {
        val gust = a.gustMph ?: noteGust.find(a.note)?.groupValues?.get(1)?.toIntOrNull()
        return when (a.event) {
            "Tornado Warning" -> when { a.tier >= 3 -> 100; a.tier == 2 -> 95; else -> 90 }
            "Extreme Wind Warning" -> 88
            "Flash Flood Warning" -> when { a.tier >= 3 -> 86; a.tier == 2 -> 78; else -> 66 }
            "Tornado Watch" -> if (a.tier >= 2) 75 else 70
            "Severe Thunderstorm Warning" -> when { (gust ?: 0) >= 60 || a.tier >= 2 -> 80; (gust ?: 0) >= 50 -> 60; else -> 58 }
            "Severe Thunderstorm Watch" -> if (a.tier >= 2) 62 else 55
            "High Wind Warning", "High Wind Watch", "Wind Advisory" -> when {
                (gust ?: 0) >= 60 -> 80
                (gust ?: 0) >= 50 -> 60
                a.event == "High Wind Warning" -> 52
                a.event == "High Wind Watch" -> 40
                else -> 25
            }
            "Blizzard Warning" -> 57
            "Ice Storm Warning" -> 56
            "Winter Storm Warning" -> 50
            "Lake Effect Snow Warning" -> 48
            "Red Flag Warning" -> 47
            "Excessive Heat Warning" -> 46
            "Extreme Cold Warning" -> 45
            "Flash Flood Watch" -> 45
            "Wind Chill Warning" -> 44
            "Flood Watch" -> 40
            "Winter Storm Watch" -> 38
            "Excessive Heat Watch", "Extreme Cold Watch" -> 37
            "Fire Weather Watch" -> 36
            "Heat Advisory" -> 30
            "Winter Weather Advisory" -> 28
            "Wind Chill Advisory" -> 27
            "Dense Fog Advisory" -> 20
            STATEMENT -> if (a.tier >= 1) (if ((gust ?: 0) >= 58) 70 else 57) else 5       // a marginal storm (50 mph, small hail): above the watches, just under a severe thunderstorm warning
            else -> 10
        }
    }

    /** The counts of the overview: how many of each event, and how many of them are emergencies or dangerous ones. */
    class Count(val event: String, val total: Int, val emergencies: Int, val dangerous: Int)

    fun counts(alerts: List<DangerAlert>): List<Count> = events.map { e ->
        val of = alerts.filter { it.event == e }
        Count(e, of.size, of.count { it.tier >= 3 }, of.count { it.tier == 2 })
    }
}
