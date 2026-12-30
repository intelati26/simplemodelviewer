package simplemodelview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The three kinds of alert layers a map can show. */
enum class AlertKind(val label: String) { Warning("Warnings"), Watch("Watches"), Discussion("Discussions") }

/**
 * One outline to draw and tap: a warning, a watch or a discussion area. [rings] are closed outlines, each as lat0, lon0, lat1, lon1, ... (west-negative
 * longitudes). [text] is the full text when it is already known (a discussion); for a warning it is fetched from [detailUrl] when asked for.
 */
class AlertShape(
    val kind: AlertKind,
    val title: String,
    val color: Int,                 // 0xRRGGBB
    val rings: List<DoubleArray>,
    val issued: Long?,              // epoch seconds
    val expires: Long?,
    val summary: String,
    val detailUrl: String? = null,
    val text: String? = null,
    val dashed: Boolean = false,
    val imageUrl: String? = null,       // a discussion's graphic (the area map SPC / WPC publish with it)
    val onset: Long? = null,            // a forecast hazard (high wind, winter storm ...): when it begins; [issued] / [expires] stay the product's own times
    val tag: String? = null,            // a warning's damage or tornado flag, see [SvrTag]
    val confirmed: Boolean = false,     // a tornado warning whose tornado was seen (by spotters or on radar), not only rotation
)

/** The flags of a warning, short. A severe thunderstorm warning's also have the color of the dashes that mark its outline; tornado and flash flood ones are words only. */
object SvrTag {
    const val DESTRUCTIVE = "SVR-DES"
    const val TORNADO = "SVR-TOR"
    const val CONSIDERABLE = "SVR-CON"
    const val TORNADO_CONSIDERABLE = "TOR-C"
    const val TORNADO_EMERGENCY = "TOR-E"
    const val FLOOD_CONSIDERABLE = "FFlood-C"
    const val FLOOD_EMERGENCY = "FFlood-E"
    val colors = mapOf(DESTRUCTIVE to 0xFF00FF, TORNADO to 0xFF0000, CONSIDERABLE to 0x8B4513)

    /** The warnings that can carry a flag. */
    val events = setOf("Severe Thunderstorm Warning", "Tornado Warning", "Flash Flood Warning")

    fun of(a: DangerAlert): String? = when (a.event) {
        "Severe Thunderstorm Warning" -> when (AlertGroups.flag(a)) { 3 -> DESTRUCTIVE; 2 -> TORNADO; 1 -> CONSIDERABLE; else -> null }
        // (tier 2 is also a confirmed tornado with no raised damage threat: the note tells the two apart)
        "Tornado Warning" -> when { a.tier >= 3 -> TORNADO_EMERGENCY; "onsiderable" in a.note -> TORNADO_CONSIDERABLE; else -> null }
        "Flash Flood Warning" -> when (a.tier) { 3 -> FLOOD_EMERGENCY; 2 -> FLOOD_CONSIDERABLE; else -> null }
        else -> null
    }

    /** [shapes] with the flags of [alerts] on them, matched by the alert's id (the map service's outlines carry no flags). */
    fun apply(shapes: List<AlertShape>, alerts: List<DangerAlert>): List<AlertShape> = shapes.map { s ->
        val alert = alerts.firstOrNull { it.id.isNotEmpty() && s.detailUrl?.endsWith(it.id) == true } ?: return@map s
        val tag = of(alert); val confirmed = confirmed(alert)
        if (tag == null && !confirmed) return@map s
        AlertShape(s.kind, s.title, s.color, s.rings, s.issued, s.expires, s.summary, s.detailUrl, s.text, s.dashed, s.imageUrl, s.onset, tag, confirmed)
    }

    /** A tornado warning whose tornado is confirmed (it has no short name of its own). */
    fun confirmed(a: DangerAlert): Boolean = a.event == "Tornado Warning" && "onfirmed tornado" in a.note
}

/**
 * How the radar map draws a warning: the line's color is the type of warning, the dashes over it say how bad it is, and the ones to see first are twice as wide. A tornado
 * warning is always among those, so that no severe thunderstorm's outline is heavier. A "considerable" thunderstorm is common: it has its dashes and the usual width.
 */
object WarningLook {
    /** An emergency's line, and the dashes of a confirmed or considerable tornado. */
    const val PINK = 0xFF00FF

    /** Up to this many km across the screen the wide outlines are drawn wide: on a whole region (1,200 km) or the country they fill a tornado warning's small box in. */
    const val WIDE_KM = 700.0

    private fun tornado(s: AlertShape) = s.kind == AlertKind.Warning && s.title == "Tornado Warning"

    fun line(s: AlertShape): Int = if (tornado(s) && s.tag == SvrTag.TORNADO_EMERGENCY) PINK else s.color

    fun dash(s: AlertShape): Int? = when {
        tornado(s) -> if (s.tag == SvrTag.TORNADO_EMERGENCY) null else if (s.confirmed || s.tag == SvrTag.TORNADO_CONSIDERABLE) PINK else null
        else -> s.tag?.let { SvrTag.colors[it] }
    }

    fun wide(s: AlertShape): Boolean = tornado(s) || s.kind == AlertKind.Warning && s.tag in wideTags
    private val wideTags = setOf(SvrTag.DESTRUCTIVE, SvrTag.TORNADO, SvrTag.FLOOD_CONSIDERABLE, SvrTag.FLOOD_EMERGENCY)

    /** The warning's name in a list: its flag, its title, and that a tornado is confirmed, which the dashes show. */
    fun words(s: AlertShape): String = listOfNotNull(s.tag, s.title + if (s.confirmed) " (confirmed)" else "").joinToString(" · ")
}

/** The products drawn from the National Weather Service's watch / warning service, with the colors the NWS map uses. */
object AlertTypes {
    val warnings = mapOf(
        "Tornado Warning" to 0xFF0000, "Severe Thunderstorm Warning" to 0xFFA500, "Flash Flood Warning" to 0x8B0000,
        "Extreme Wind Warning" to 0xFF8C00, "Special Marine Warning" to 0xFFA500, "Snow Squall Warning" to 0xC71585,
        "Special Weather Statement" to 0xC8A000,      // the lowest priority: listed (and drawn) under the real warnings
        // dust (storm based, the desert Southwest) and floods (areal and river: they last hours to days), in the NWS map's colors
        "Dust Storm Warning" to 0xFFE4C4, "Blowing Dust Advisory" to 0xBDB76B, "Dust Advisory" to 0xBDB76B,
        "Flood Warning" to 0x00FF00, "Flood Advisory" to 0x00FF7F,
    )
    val watches = mapOf("Tornado Watch" to 0xE02020, "Severe Thunderstorm Watch" to 0xFFD000, "Flash Flood Watch" to 0x2E8B57)   // red / yellow, as RadarScope draws them
    const val SPC_DISCUSSION = 0x00A850
    const val WPC_DISCUSSION = 0x1E90FF

    /** The filter's chips (MRMS > Alerts > Warnings): a short name and the types it stands for. */
    val filterChips: List<Pair<String, List<String>>> = listOf(
        "Tornado" to listOf("Tornado Warning"), "Severe thunderstorm" to listOf("Severe Thunderstorm Warning"), "Flash flood" to listOf("Flash Flood Warning"),
        "Extreme wind" to listOf("Extreme Wind Warning"), "Snow squall" to listOf("Snow Squall Warning"),
        "Dust" to listOf("Dust Storm Warning", "Blowing Dust Advisory", "Dust Advisory"), "Flood" to listOf("Flood Warning", "Flood Advisory"),
        "Special marine" to listOf("Special Marine Warning"), "Special weather statement" to listOf("Special Weather Statement"),
    )

    /** Left out until chosen: flood warnings and advisories last for days and cover much of a map after heavy rain. */
    val hiddenByDefault: Set<String> = setOf("Flood Warning", "Flood Advisory")

    /** Whether an outline is drawn with the warning types in [hidden] left out (watches and discussions always are). */
    fun shown(shape: AlertShape, hidden: Set<String>): Boolean = shape.title !in hidden || shape.kind == AlertKind.Discussion

    /** Whether a listed alert (by its event name) is kept with the types in [hidden] left out. */
    fun shown(event: String, hidden: Set<String>): Boolean = event !in hidden

    fun kindOf(productType: String): AlertKind? = when (productType) { in warnings -> AlertKind.Warning; in watches -> AlertKind.Watch; else -> null }
    /** Lowest priority first: a special weather statement is drawn under the warnings, so a warning in the same place stays on top. */
    fun drawOrder(shapes: List<AlertShape>): List<AlertShape> = shapes.sortedBy { if (it.title in underneath) 0 else 1 }
    private val underneath = setOf("Special Weather Statement", "Flood Warning", "Flood Advisory", "Blowing Dust Advisory", "Dust Advisory")
    fun colorOf(productType: String): Int = warnings[productType] ?: watches[productType] ?: 0x808080
}

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

/** "2026-10-02T20:17:00-04:00" (any UTC offset, or Z) -> epoch seconds, or null. */
fun parseIsoWithOffset(text: String): Long? {
    if (text.length < 19) return null
    return try {
        val local = epochOf(text.substring(0, 4).toInt(), text.substring(5, 7).toInt(), text.substring(8, 10).toInt(),
            text.substring(11, 13).toInt(), text.substring(14, 16).toInt(), text.substring(17, 19).toInt())
        val tail = text.substring(19).substringAfter('.', "").dropWhile { it.isDigit() }.ifEmpty { text.substring(19).dropWhile { it == '.' || it.isDigit() } }
        val offset = if (tail.length >= 6 && (tail[0] == '+' || tail[0] == '-')) {
            val sign = if (tail[0] == '-') -1 else 1
            sign * (tail.substring(1, 3).toInt() * 3600 + tail.substring(4, 6).toInt() * 60)
        } else 0
        local - offset
    } catch (e: NumberFormatException) { null }
}

/** The part of a GeoJSON geometry that is outline: every ring of a Polygon / MultiPolygon, as lat, lon pairs. */
internal fun ringsOf(geometry: JsonObject?): List<DoubleArray> {
    if (geometry == null) return emptyList()
    val type = geometry["type"]?.jsonPrimitive?.contentOrNull
    val polygons: List<JsonArray> = when (type) {
        "Polygon" -> listOf(geometry["coordinates"]?.jsonArray ?: return emptyList())
        "MultiPolygon" -> (geometry["coordinates"]?.jsonArray ?: return emptyList()).map { it.jsonArray }
        else -> return emptyList()
    }
    val rings = ArrayList<DoubleArray>()
    for (polygon in polygons) for (ring in polygon) {
        val points = ring.jsonArray
        val out = DoubleArray(points.size * 2)
        var ok = true
        points.forEachIndexed { i, p ->
            val pair = p.jsonArray
            val lon = pair[0].jsonPrimitive.doubleOrNull; val lat = pair[1].jsonPrimitive.doubleOrNull
            if (lon == null || lat == null) ok = false else { out[2 * i] = lat; out[2 * i + 1] = lon }
        }
        if (ok && points.size >= 3) rings += out
    }
    return rings
}

/**
 * The warnings and watches of the NWS service's GeoJSON reply (one feature per polygon, with prod_type, issuance, expiration and url). Products that are
 * not drawn (advisories, statements, ...) and expired ones are dropped. An answer that is no map file is an error (see [mapFeatures]).
 */
fun parseWatchWarnGeoJson(text: String, nowEpochSeconds: Long): List<AlertShape> {
    val features = mapFeatures(text)
    val shapes = ArrayList<AlertShape>()
    for (feature in features) {
        try {
            val obj = feature.jsonObject
            val props = obj["properties"]?.jsonObject ?: continue
            val type = props["prod_type"]?.jsonPrimitive?.contentOrNull ?: continue
            val kind = AlertTypes.kindOf(type) ?: continue
            val expires = props["expiration"]?.jsonPrimitive?.contentOrNull?.let(::parseIsoWithOffset)
            if (expires != null && expires < nowEpochSeconds) continue
            val rings = ringsOf(obj["geometry"] as? JsonObject)
            if (rings.isEmpty()) continue
            val issued = props["issuance"]?.jsonPrimitive?.contentOrNull?.let(::parseIsoWithOffset)
            shapes += AlertShape(
                kind, type, AlertTypes.colorOf(type), rings, issued, expires,
                summary = alertTimes(issued, expires, nowEpochSeconds),
                detailUrl = props["url"]?.jsonPrimitive?.contentOrNull,
            )
        } catch (e: Exception) { /* one damaged feature does not hide the others */ }
    }
    return shapes
}

/** "issued 20:17Z, until 21:00Z" */
private fun alertTimes(issued: Long?, expires: Long?, now: Long): String =
    listOfNotNull(issued?.let { "issued ${formatClock(it, now)}" }, expires?.let { "until ${formatClock(it, now)}" }).joinToString(", ")

/**
 * The forecast hazards (high wind, winter storm, red flag ...) of the NWS service's GeoJSON reply, as outlines with their onset: warnings are outlined (heavy), watches and advisories shaded.
 * Expired ones are dropped; an answer that is no map file is an error.
 */
fun parseHazardGeoJson(text: String, nowEpochSeconds: Long): List<AlertShape> {
    val features = mapFeatures(text)
    val shapes = ArrayList<AlertShape>()
    for (feature in features) {
        try {
            val obj = feature.jsonObject
            val props = obj["properties"]?.jsonObject ?: continue
            val type = props["prod_type"]?.jsonPrimitive?.contentOrNull ?: continue
            val color = Danger.forecastColors[type] ?: continue
            val expires = (props["ends"]?.jsonPrimitive?.contentOrNull ?: props["expiration"]?.jsonPrimitive?.contentOrNull)?.let(::parseIsoWithOffset)
            if (expires != null && expires < nowEpochSeconds) continue
            val rings = ringsOf(obj["geometry"] as? JsonObject)
            if (rings.isEmpty()) continue
            val onset = props["onset"]?.jsonPrimitive?.contentOrNull?.let(::parseIsoWithOffset)
            val issued = props["issuance"]?.jsonPrimitive?.contentOrNull?.let(::parseIsoWithOffset)
            shapes += AlertShape(
                if (type.endsWith("Warning")) AlertKind.Warning else AlertKind.Watch, type, color, rings, issued, expires, summary = type,
                detailUrl = props["url"]?.jsonPrimitive?.contentOrNull, onset = onset,
            )
        } catch (e: Exception) { /* one damaged feature does not hide the others */ }
    }
    return shapes
}

/** The headline, description and instruction of an NWS alert (its JSON as the alerts API returns it); null when there is none. */
fun parseAlertDetail(text: String): String? = try {
    val props = json.parseToJsonElement(text).jsonObject["properties"]?.jsonObject
    listOfNotNull("headline", "description", "instruction").mapNotNull { props?.get(it)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
        .joinToString("\n\n").ifEmpty { null }
} catch (e: Exception) { null }

// ---- SPC mesoscale discussions and WPC mesoscale precipitation discussions: text pages ----

/** The text of the first <pre> block of a page, with the HTML entities undone. */
fun preText(html: String): String? {
    val m = Regex("<pre[^>]*>(.*?)</pre>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html) ?: return null
    return m.groupValues[1].replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace(Regex("<[^>]+>"), "").trim()
}

/**
 * The outline in a discussion's "LAT...LON" block: pairs of four-digit numbers (hundredths of a degree of latitude, then of west longitude, with 100 added
 * back to a longitude under 50 so 0194 is 101.94 W). The ring is closed by the caller's drawing. Empty when there is no block.
 */
fun parseLatLon(text: String): List<DoubleArray> {
    val at = text.indexOf("LAT...LON")
    if (at < 0) return emptyList()
    val values = ArrayList<Double>()
    for (token in Regex("""\S+""").findAll(text.substring(at + 9))) {
        val t = token.value
        if (t.length != 8 || !t.all { it.isDigit() }) break
        val lon = t.substring(4).toInt() / 100.0
        values += t.substring(0, 4).toInt() / 100.0
        values += -(if (lon < 50.0) lon + 100.0 else lon)
    }
    return if (values.size >= 6) listOf(values.toDoubleArray()) else emptyList()
}

/**
 * "Valid 021900Z - 030100Z" (day, hour, minute) as epoch seconds, resolved against [now]: the month is the one that puts the start closest to now.
 * Returns null when the text has no validity.
 */
fun parseValidRange(text: String, nowEpochSeconds: Long): Pair<Long, Long>? {
    val m = Regex("""Valid\s+(\d{6})Z\s*-\s*(\d{6})Z""").find(text) ?: return null
    val now = civilFromEpoch(nowEpochSeconds)
    fun at(token: String, year: Int, month: Int): Long? {
        val day = token.substring(0, 2).toInt()
        if (day < 1 || day > Cycle.daysIn(year, month)) return null
        return epochOf(year, month, day, token.substring(2, 4).toInt(), token.substring(4, 6).toInt(), 0)
    }
    val candidates = listOf(-1, 0, 1).mapNotNull { shift ->
        var month = now[1] + shift; var year = now[0]
        if (month < 1) { month = 12; year -= 1 }
        if (month > 12) { month = 1; year += 1 }
        at(m.groupValues[1], year, month)
    }
    val start = candidates.minByOrNull { kotlin.math.abs(it - nowEpochSeconds) } ?: return null
    val startCivil = civilFromEpoch(start)
    val endCandidates = listOf(0, 1).mapNotNull { shift ->
        var month = startCivil[1] + shift; var year = startCivil[0]
        if (month > 12) { month = 1; year += 1 }
        at(m.groupValues[2], year, month)
    }.filter { it >= start }
    val end = endCandidates.minOrNull() ?: return null
    return start to end
}

/** The graphic that goes with a discussion: SPC's `mcdNNNN.png`, WPC's `mcdNNNN.gif`. */
fun discussionImageUrl(number: String, spc: Boolean): String {
    val n = number.padStart(4, '0')
    return if (spc) "https://www.spc.noaa.gov/products/md/mcd$n.png" else "https://www.wpc.ncep.noaa.gov/metwatch/images/mcd$n.gif"
}

/** One discussion page as an outline. [spc]: an SPC mesoscale discussion, otherwise a WPC precipitation discussion. Null without an outline or a validity. */
fun parseDiscussionPage(html: String, number: String, spc: Boolean, nowEpochSeconds: Long): AlertShape? =
    preText(html)?.let { discussionShape(it, number, spc, nowEpochSeconds) }

private val discussionNumber = Regex("""^Mesoscale (?:Precipitation )?Discussion (\d+)""", RegexOption.MULTILINE)

/** One discussion as the NWS sends it out, as an outline; the same as [parseDiscussionPage] makes of the center's own page. */
fun parseDiscussionProduct(product: String, spc: Boolean, nowEpochSeconds: Long): AlertShape? {
    val text = product.replace("\r", "").trim()
    val found = discussionNumber.find(text) ?: return null
    // (without the lines of codes above the title; the pages number SPC's with four digits and WPC's without zeros in front)
    val number = found.groupValues[1].let { if (spc) it.padStart(4, '0') else it.trimStart('0') }
    return discussionShape(text.substring(found.range.first), number, spc, nowEpochSeconds)
}

private fun discussionShape(text: String, number: String, spc: Boolean, nowEpochSeconds: Long): AlertShape? {
    val (start, end) = parseValidRange(text, nowEpochSeconds) ?: return null
    val rings = parseLatLon(text)
    if (rings.isEmpty()) return null
    val areas = Regex("""Areas affected\.\.\.(.*?)\n\s*\n""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    val concerning = Regex("""Concerning\.\.\.([^\n]*)""").find(text)?.groupValues?.get(1)?.trim().orEmpty()
    return AlertShape(
        AlertKind.Discussion, (if (spc) "SPC MD " else "WPC MPD ") + number, if (spc) AlertTypes.SPC_DISCUSSION else AlertTypes.WPC_DISCUSSION, rings, start, end,
        summary = listOf(concerning, areas).filter { it.isNotEmpty() }.joinToString(": "), text = text, dashed = true,
        imageUrl = discussionImageUrl(number, spc),
    )
}

/** The numbers of the SPC discussions an index page links ("md2345.html"), newest first. */
fun spcDiscussionNumbers(indexHtml: String): List<String> = Regex("""md(\d{4})\.html""").findAll(indexHtml).map { it.groupValues[1] }.toSet().sortedDescending()

/** The (number, year) of the WPC discussions its index page links ("metwatch_mpd_multi.php?md=1429&yr=2026"), newest first. */
fun wpcDiscussionLinks(indexHtml: String): List<Pair<String, String>> =
    Regex("""metwatch_mpd_multi\.php\?md=(\d+)&(?:amp;)?yr=(\d+)""").findAll(indexHtml).map { it.groupValues[1] to it.groupValues[2] }.toSet().sortedByDescending { it.first.toIntOrNull() ?: 0 }

// ---- hit testing ----

/** True when the point is inside the ring (lat0, lon0, lat1, lon1, ...), by the even-odd rule on a flat latitude / longitude plane (fine at these sizes). */
fun pointInRing(lat: Double, lon: Double, ring: DoubleArray): Boolean {
    var inside = false
    val n = ring.size / 2
    var j = n - 1
    for (i in 0 until n) {
        val yi = ring[2 * i]; val xi = ring[2 * i + 1]; val yj = ring[2 * j]; val xj = ring[2 * j + 1]
        if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

/** The shapes whose outline contains the point, warnings first, then watches, then discussions (smaller areas first within a kind is left to the caller). */
fun shapesAt(shapes: List<AlertShape>, lat: Double, lon: Double): List<AlertShape> =
    shapes.filter { s -> s.rings.any { pointInRing(lat, lon, it) } }.sortedBy { it.kind.ordinal }

/** Percent-encodes a query-string component (UTF-8). */
fun urlEncode(text: String): String = buildString {
    for (b in text.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if ((c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code) || (c in '0'.code..'9'.code) || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code) append(c.toChar())
        else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
    }
}

/**
 * Warnings and watches of the past, from the Iowa Environmental Mesonet's archive: the storm based warnings issued in the hours before a time (kept when the time
 * falls between their issue and expiry) and the SPC watch outlines in force at it. What the NWS service the app reads for the present does not keep.
 */
object AlertArchive {
    const val BASE = "https://mesonet.agron.iastate.edu/api/1"

    /** The longest a storm based warning lasts, with room: a flash flood warning runs for hours. */
    private const val LOOKBACK = 8 * 3600L

    private val warningTitles = mapOf(
        "TO.W" to "Tornado Warning", "SV.W" to "Severe Thunderstorm Warning", "FF.W" to "Flash Flood Warning",
        "EW.W" to "Extreme Wind Warning", "MA.W" to "Special Marine Warning", "SQ.W" to "Snow Squall Warning",
        "DS.W" to "Dust Storm Warning", "DU.Y" to "Blowing Dust Advisory", "FA.W" to "Flood Warning", "FL.W" to "Flood Warning", "FA.Y" to "Flood Advisory",
    )

    private fun iso(epoch: Long): String {
        val c = civilFromEpoch(epoch)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "${c[0]}-${two(c[1])}-${two(c[2])}T${two(c[3])}:${two(c[4])}:00Z"
    }

    /** Every warning of the hours before [valid]: the service takes at most two types per request, so none is named and [parseWarnings] keeps the ones drawn. */
    fun warningsUrl(valid: Long) = "$BASE/vtec/sbw_interval.geojson?begints=${iso(valid - LOOKBACK)}&endts=${iso(valid + 60)}&only_new=true"

    /** The warnings in force at [valid] as they stood then: with their flags and the outline as last updated, which [warningsUrl] does not have (but no place names). */
    fun inForceUrl(valid: Long) = "https://mesonet.agron.iastate.edu/geojson/sbw.geojson?ts=${iso(valid)}"

    /** The warnings of an [inForceUrl] answer. [places] are the same time's warnings of [parseWarningPlaces], for the names of the places. */
    fun parseInForce(text: String, valid: Long, places: Map<String, String> = emptyMap()): List<AlertShape> {
        val out = ArrayList<AlertShape>()
        for (feature in mapFeatures(text)) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                fun word(key: String) = props[key]?.jsonPrimitive?.contentOrNull
                val title = warningTitles["${word("phenomena")}.${word("significance")}"] ?: continue
                val issued = time(props, "issue"); val expires = time(props, "expire_utc") ?: time(props, "expire")
                if (issued == null || expires == null || issued > valid || expires <= valid) continue
                val rings = ringsOf(obj["geometry"] as? JsonObject)
                if (rings.isEmpty()) continue
                val alert = flagsOf(title, word("damagetag"), word("tornadotag"), word("floodtag_damage"), word("is_emergency") == "true")
                out += AlertShape(
                    AlertKind.Warning, title, AlertTypes.colorOf(title), rings, issued, expires, places[eventKey(props)].orEmpty(), detailUrl = word("product_id")?.let { "$BASE/nwstext/$it" },
                    tag = SvrTag.of(alert), confirmed = SvrTag.confirmed(alert),
                )
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return out
    }

    /** The archive's flags read by the rule of the present's ([Danger.tierOf]), so a warning looks the same in a loop's past frames as on its newest. */
    private fun flagsOf(title: String, damage: String?, tornado: String?, flood: String?, emergency: Boolean): DangerAlert {
        fun list(value: String?) = JsonArray(listOfNotNull(value).map { kotlinx.serialization.json.JsonPrimitive(it) })
        val parameters = JsonObject(
            mapOf(
                "tornadoDamageThreat" to list(if (emergency) "CATASTROPHIC" else damage), "flashFloodDamageThreat" to list(if (emergency) "CATASTROPHIC" else flood),
                "thunderstormDamageThreat" to list(damage), "tornadoDetection" to list(tornado),
            ),
        )
        val (tier, note) = Danger.tierOf(title, parameters, "")
        return DangerAlert(title, "", null, null, tier, note, "", "", emptyList())
    }

    private fun eventKey(props: JsonObject): String = listOf("wfo", "phenomena", "significance", "eventid").joinToString("|") { props[it]?.jsonPrimitive?.contentOrNull.orEmpty() }

    /** The places each warning of a [warningsUrl] answer names, by office and number. */
    fun parseWarningPlaces(text: String): Map<String, String> = mapFeatures(text).mapNotNull { f ->
        val props = (f as? JsonObject)?.get("properties") as? JsonObject ?: return@mapNotNull null
        (props["locations"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()?.let { eventKey(props) to it }
    }.toMap()

    fun watchesUrl(valid: Long) = "$BASE/spc_watch_outline.geojson?valid=${iso(valid)}"

    private fun time(props: JsonObject, key: String): Long? = props[key]?.jsonPrimitive?.contentOrNull?.let { parseIsoWithOffset(it) }

    /** The warnings of a [warningsUrl] answer that were in force at [valid] (issued at or before it, not expired yet), as shapes to draw and tap. */
    fun parseWarnings(text: String, valid: Long): List<AlertShape> {
        val out = ArrayList<AlertShape>()
        for (feature in mapFeatures(text)) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                val title = warningTitles[props["ph_sig"]?.jsonPrimitive?.contentOrNull] ?: continue
                val issued = time(props, "utc_issue"); val expires = time(props, "utc_expire")
                if (issued == null || expires == null || issued > valid || expires <= valid) continue
                val rings = ringsOf(obj["geometry"] as? JsonObject)
                if (rings.isEmpty()) continue
                val where = props["locations"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val product = props["product_id"]?.jsonPrimitive?.contentOrNull
                out += AlertShape(AlertKind.Warning, title, AlertTypes.colorOf(title), rings, issued, expires, where, detailUrl = product?.let { "$BASE/nwstext/$it" })
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return out
    }

    /** The SPC tornado and severe thunderstorm watches of a [watchesUrl] answer (the four-sided outlines) that were in force at [valid]. */
    fun parseWatches(text: String, valid: Long): List<AlertShape> {
        val out = ArrayList<AlertShape>()
        for (feature in mapFeatures(text)) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                val name = when (props["type"]?.jsonPrimitive?.contentOrNull) { "TOR" -> "Tornado Watch"; "SVR" -> "Severe Thunderstorm Watch"; else -> continue }
                val issued = time(props, "utc_issued"); val expires = time(props, "utc_expired")
                if (issued == null || expires == null || issued > valid || expires <= valid) continue
                val rings = ringsOf(obj["geometry"] as? JsonObject)
                if (rings.isEmpty()) continue
                val number = props["num"]?.jsonPrimitive?.contentOrNull
                out += AlertShape(AlertKind.Watch, if (number != null) "$name $number" else name, AlertTypes.colorOf(name), rings, issued, expires, "SPC watch" + (number?.let { " $it" } ?: ""))
            } catch (e: Exception) { }
        }
        return out
    }
}

/** Reads the watches, warnings and discussions from NOAA's public services over [http]. Never holds state. */
/**
 * The last lists the watch and warning service gave. It now and then answers 200 with no features at all for a stretch, though warnings
 * are in force; every page shares this, so what one of them read stands in for the next.
 */
class LastAlerts {
    class Read(val at: Long, val shapes: List<AlertShape>)
    var warnings: Read? = null
    var hazards: Read? = null
    companion object {
        val shared = LastAlerts()
        /** How long a list may stand in for an empty answer. */
        const val KEEP_SECONDS = 15 * 60L
    }
}

/**
 * Whether what is in force now belongs on a radar frame of the time [valid]: on the last one of the newest scans, but of a span of the past ([history]) only when that
 * reaches to now. The last frame of an old date has its own day's warnings.
 */
fun showsCurrentAlerts(last: Boolean, history: Boolean, valid: Long, now: Long): Boolean = last && (!history || now - valid <= 3600L)

/** Of the outlines read before, those of [kinds] still in force at [now]: what stays on the map when a new reading fails, so that a warning is not taken down by a lost connection. */
fun stillInForce(before: List<AlertShape>, kinds: Set<AlertKind>, now: Long): List<AlertShape> = before.filter { it.kind in kinds && (it.expires ?: Long.MAX_VALUE) > now }

class AlertsRepository(private val http: Http, private val last: LastAlerts = LastAlerts.shared) {
    /** An answer with nothing in it: with these types asked for across the whole country, the service failing rather than a quiet day. */
    private fun emptyAnswer(body: ByteArray) = body.size < 200 && "\"features\":[]" in body.decodeToString().filterNot { it.isWhitespace() }

    /** What [read] still holds in force at [now], when it is recent enough to stand in for an empty answer; an error otherwise, so that nothing is taken to mean "no warnings". */
    private fun standIn(read: LastAlerts.Read?, now: Long, what: String): List<AlertShape> {
        if (read == null || now - read.at > LastAlerts.KEEP_SECONDS) throw RefsException("could not read the $what (the service answered with nothing)")
        return read.shapes.filter { (it.expires ?: Long.MAX_VALUE) > now }
    }

    /** The warnings and SPC watches (of the kinds asked for) that were in force at [valid], from the archive. A part that cannot be read is skipped; all parts failing is an error. */
    suspend fun archived(valid: Long, kinds: Set<AlertKind>): List<AlertShape> {
        val out = ArrayList<AlertShape>()
        var failure: Exception? = null
        var answered = 0
        var tried = 0
        if (AlertKind.Warning in kinds) {
            tried += 1
            coroutineScope {
                // two lists: the warnings as they stood at the time, with their flags, and as issued, with the places; either does alone (but nothing from the first alone is no answer)
                val stood = async { try { http.get(AlertArchive.inForceUrl(valid)).takeIf { it.status == 200 }?.body?.decodeToString() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } }
                val issued = async { try { http.get(AlertArchive.warningsUrl(valid)).let { r -> if (r.status == 200) r.body.decodeToString() else { failure = RefsException("the archived warnings could not be read (HTTP ${r.status})"); null } } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e; null } }
                val a = stood.await(); val b = issued.await()
                val flagged = if (a == null) emptyList() else try { reading { AlertArchive.parseInForce(a, valid, b?.let { AlertArchive.parseWarningPlaces(it) }.orEmpty()) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
                if (flagged.isNotEmpty()) { out += flagged; answered += 1 }
                else if (b != null) try { out += reading { AlertArchive.parseWarnings(b, valid) }; answered += 1 } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        }
        if (AlertKind.Watch in kinds) {
            tried += 1
            try {
                val r = http.get(AlertArchive.watchesUrl(valid))
                if (r.status == 200) { out += reading { AlertArchive.parseWatches(r.body.decodeToString(), valid) }; answered += 1 } else failure = RefsException("the archived watches could not be read (HTTP ${r.status})")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
        }
        if (tried > 0 && answered == 0 && failure != null) throw failure       // every part failed: a note, not "nothing was in force"
        return out
    }

    /**
     * Tornado / severe thunderstorm / flash flood / ... warnings and the convective and flash flood watches in force at [nowEpochSeconds]: from the NWS map service, or,
     * when that cannot be read or answers with nothing, from the NWS alerts list (then the last ones read, for a while). The list has no outlines for what is issued by county or zone; the events in force left without one are
     * named to [missing], so that they are not taken for "none".
     */
    suspend fun warningsAndWatches(nowEpochSeconds: Long, missing: (String) -> Unit = {}): List<AlertShape> {
        val types = (AlertTypes.warnings.keys + AlertTypes.watches.keys).joinToString(",") { "'$it'" }
        val url = "$SERVICE/1/query?where=${urlEncode("prod_type IN ($types)")}&outFields=${urlEncode("prod_type,issuance,expiration,url")}&outSR=4326&f=geojson" +
            // thinned by the server to about 100 m: statements and watches drawn by zone follow every island (Puget Sound's were 80 thousand points, 3 MB); a warning's own
            // polygon has a dozen corners or so and comes as it is
            "&maxAllowableOffset=0.001&geometryPrecision=4"
        val result = try { http.get(url) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return fromAlertsList(nowEpochSeconds, missing) ?: throw e }
        if (result.status != 200) return fromAlertsList(nowEpochSeconds, missing) ?: throw RefsException("could not read the watches and warnings (HTTP ${result.status})")
        if (emptyAnswer(result.body)) return fromAlertsList(nowEpochSeconds, missing) ?: standIn(last.warnings, nowEpochSeconds, "watches and warnings")
        val shapes = withContext(Dispatchers.Default) { parseWatchWarnGeoJson(result.body.decodeToString(), nowEpochSeconds) }
        if (shapes.none { it.title in SvrTag.events }) return shapes.also { last.warnings = LastAlerts.Read(nowEpochSeconds, it) }
        // the flags are only in the NWS alerts API; when it cannot be read the outlines are drawn without them
        val flagged = try {
            http.get(Danger.url).takeIf { it.status == 200 }?.let { reading { Danger.parse(it.body.decodeToString(), nowEpochSeconds) } }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return (if (flagged == null) shapes else SvrTag.apply(shapes, flagged)).also { last.warnings = LastAlerts.Read(nowEpochSeconds, it) }
    }

    /** The warnings of the NWS alerts list, flags and all, and the SPC watches of the archive if the list has any in force. Null when the list cannot be read (or is empty, which across the country it never is). */
    private suspend fun fromAlertsList(now: Long, missing: (String) -> Unit): List<AlertShape>? {
        val kinds = (AlertTypes.warnings.keys + AlertTypes.watches.keys).toList()
        val alerts = try {
            http.get("https://api.weather.gov/alerts/active?status=actual&event=" + urlEncode(kinds.joinToString(","))).takeIf { it.status == 200 }
                ?.let { r -> withContext(Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now, kinds) } }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        if (alerts.isNullOrEmpty()) return null
        val (outlined, bare) = alerts.partition { it.rings.isNotEmpty() }
        val shapes = outlined.mapNotNull { a ->
            AlertTypes.kindOf(a.event)?.let { AlertShape(it, a.event, AlertTypes.colorOf(a.event), a.rings, a.issued, a.expires, alertTimes(a.issued, a.expires, now), "https://api.weather.gov/alerts/${a.id}", tag = SvrTag.of(a), confirmed = SvrTag.confirmed(a)) }
        }
        val without = bare.mapTo(LinkedHashSet()) { it.event }
        val spc = without.filter { it == "Tornado Watch" || it == "Severe Thunderstorm Watch" }
        val watches = if (spc.isEmpty()) emptyList() else try { archived(now, setOf(AlertKind.Watch)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        for (event in without) if (watches.none { it.title.startsWith(event) }) missing(event)
        return shapes + watches
    }

    /** The forecast hazards in force or coming (high wind, winter storm, red flag ...) as outlines, from the same service as [warningsAndWatches]. */
    suspend fun hazards(nowEpochSeconds: Long): List<AlertShape> {
        val types = Danger.forecastEvents.joinToString(",") { "'$it'" }
        val url = "$SERVICE/1/query?where=${urlEncode("prod_type IN ($types)")}&outFields=${urlEncode("prod_type,issuance,expiration,onset,ends,url")}&outSR=4326&f=geojson" +
            // thinned by the server to about 1 km: these outlines cover counties by the thousand (42 MB and a million points on a winter day, which ran the
            // phone out of memory), and the national map cannot show finer
            "&maxAllowableOffset=0.01&geometryPrecision=3"
        val result = http.get(url)
        if (result.status != 200) throw RefsException("could not read the forecast hazards (HTTP ${result.status})")
        if (emptyAnswer(result.body)) return standIn(last.hazards, nowEpochSeconds, "forecast hazards")
        return withContext(Dispatchers.Default) { parseHazardGeoJson(result.body.decodeToString(), nowEpochSeconds) }.also { last.hazards = LastAlerts.Read(nowEpochSeconds, it) }
    }

    /**
     * The active SPC mesoscale discussions and WPC mesoscale precipitation discussions: the texts the NWS sends out, or, where those cannot be read, the center's own
     * pages. A center that cannot be read either way is named to [missing] ("SPC", "WPC") and the other still shows; neither answering is an error, not "none".
     */
    suspend fun discussions(nowEpochSeconds: Long, known: ProductTexts = ProductTexts.shared, missing: (String) -> Unit = {}): List<AlertShape> = coroutineScope {
        val read = DiscussionFeed.entries.map { feed -> feed to async { fromNws(feed, nowEpochSeconds, known) ?: fromPages(feed, nowEpochSeconds) } }.map { (feed, job) -> feed to job.await() }
        if (read.all { it.second == null }) throw RefsException("could not read the discussions")
        read.flatMap { (feed, found) ->
            if (found == null || !found.whole) missing(feed.center)
            found?.shapes.orEmpty().filter { active(it, nowEpochSeconds) }
        }
    }

    private class Found(val shapes: List<AlertShape>, val whole: Boolean)

    private suspend fun fromNws(feed: DiscussionFeed, now: Long, known: ProductTexts): Found? {
        val shapes = feed.texts(http, now, known)?.map { parseDiscussionProduct(it, feed == DiscussionFeed.Spc, now) } ?: return null
        // (one that makes no outline is looked up on the center's own page instead)
        return if (shapes.any { it == null }) null else Found(shapes.filterNotNull().distinctBy { it.title }, whole = true)
    }

    /** The center's index page names the recent ones; each is read. Null when the index does not answer. */
    private suspend fun fromPages(feed: DiscussionFeed, now: Long): Found? {
        suspend fun page(url: String): String? =
            try { http.get(url).takeIf { it.status == 200 }?.body?.decodeToString() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val spc = feed == DiscussionFeed.Spc
        val index = page(if (spc) "https://www.spc.noaa.gov/products/md/" else "https://www.wpc.ncep.noaa.gov/metwatch/metwatch_mpd.php") ?: return null
        val pages = if (spc) spcDiscussionNumbers(index).map { it to "https://www.spc.noaa.gov/products/md/md$it.html" }
            else wpcDiscussionLinks(index).map { (number, year) -> number to "https://www.wpc.ncep.noaa.gov/metwatch/metwatch_mpd_multi.php?md=$number&yr=$year" }
        var whole = true
        val shapes = pages.take(6).mapNotNull { (number, url) ->
            val html = page(url)
            if (html == null) whole = false
            html?.let { parseDiscussionPage(it, number, spc, now) }
        }
        return Found(shapes, whole)
    }

    private fun active(shape: AlertShape, now: Long) = (shape.expires ?: Long.MAX_VALUE) >= now - 300 && (shape.issued ?: 0L) <= now + 3600

    /** The full text of a shape: a discussion's own text, or a warning's headline / description / instruction fetched from the alerts API. Null when there is none. */
    suspend fun text(shape: AlertShape): String? {
        shape.text?.let { return it }
        val url = shape.detailUrl ?: return null
        val result = try { http.get(url) } catch (e: Exception) { return null }
        if (result.status != 200) return null
        // the archive gives the product's own text; the NWS service gives JSON
        return if (url.startsWith(AlertArchive.BASE)) result.body.decodeToString().trim().takeIf { it.isNotEmpty() } else parseAlertDetail(result.body.decodeToString())
    }

    /** The bytes of a discussion's graphic (PNG / GIF), or null when it has none or it cannot be read. */
    suspend fun image(shape: AlertShape): ByteArray? {
        val url = shape.imageUrl ?: return null
        val result = try { http.get(url) } catch (e: Exception) { return null }
        return if (result.status == 200 && result.body.isNotEmpty()) result.body else null
    }

    private companion object {
        const val SERVICE = "https://mapservices.weather.noaa.gov/eventdriven/rest/services/WWA/watch_warn_adv/MapServer"
    }
}

/**
 * What the outlines on an exported picture mean, for its key: each kind of warning, watch and discussion among [shapes] once (warnings first), then the flags of
 * severe thunderstorm warnings with their dashes. [box] (west, south, east, north) leaves out what is not on the picture; null keeps everything. Colors are 0xRRGGBB.
 */
object AlertKeys {
    private val flags = listOf(
        SvrTag.DESTRUCTIVE to "destructive severe thunderstorm", SvrTag.TORNADO to "severe thunderstorm, tornado possible", SvrTag.CONSIDERABLE to "considerable severe thunderstorm",
    )

    private fun name(a: AlertShape): String = when {
        a.kind == AlertKind.Discussion -> if (a.color == AlertTypes.SPC_DISCUSSION) "SPC mesoscale discussion" else "WPC precipitation discussion"
        a.kind == AlertKind.Watch -> a.title.trimEnd { it.isDigit() || it == ' ' }
        a.title == "Tornado Warning" && a.tag == SvrTag.TORNADO_EMERGENCY -> "Tornado emergency"
        else -> a.title
    }

    private fun within(a: AlertShape, box: DoubleArray): Boolean = a.rings.any { r ->
        var s = 90.0; var n = -90.0; var w = 360.0; var e = -360.0
        for (i in 0 until r.size / 2) { s = minOf(s, r[2 * i]); n = maxOf(n, r[2 * i]); w = minOf(w, r[2 * i + 1]); e = maxOf(e, r[2 * i + 1]) }
        r.size >= 4 && s <= box[3] && n >= box[1] && w <= box[2] && e >= box[0]
    }

    fun entries(shapes: List<AlertShape>, box: DoubleArray? = null): List<LineEntry> {
        val on = if (box == null) shapes else shapes.filter { within(it, box) }
        val order = AlertTypes.warnings.keys.toList()
        val kinds = on.sortedWith(compareBy<AlertShape>({ it.kind.ordinal }, { order.indexOf(it.title) }, { name(it) })).distinctBy { name(it) }
            .map { LineEntry(listOf(WarningLook.line(it)), name(it)) }
        val base = AlertTypes.warnings.getValue("Severe Thunderstorm Warning")
        val flagged = flags.filter { (tag, _) -> on.any { it.tag == tag } }.map { (tag, words) -> LineEntry(listOf(base), "$tag: $words", SvrTag.colors.getValue(tag)) }
        val tornado = on.firstOrNull { it.title == "Tornado Warning" && WarningLook.dash(it) != null }
            ?.let { LineEntry(listOf(it.color), "tornado confirmed, or considerable damage threat", WarningLook.PINK) }
        return kinds + listOfNotNull(tornado) + flagged
    }
}
