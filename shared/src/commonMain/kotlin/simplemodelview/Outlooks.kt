package simplemodelview

import kotlin.time.Clock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What an SPC outlook map shows: the categorical risk, or the chance of one hazard (days 1 and 2), or the total severe chance (day 3 and days 4-8). */
enum class OutlookType(val label: String) {
    Categorical("Categorical risk"), Tornado("Tornado"), Wind("Damaging wind"), Hail("Hail"), Probability("Severe chance"),
    /** The Weather Prediction Center's Excessive Rainfall Outlook (flash flooding), Days 1 to 5: Marginal, Slight, Moderate, High. */
    Rainfall("Excessive rain"),
    /** The Weather Prediction Center's Winter Storm Severity Index (impact of snow, ice and blowing snow on the ground), Days 1 to 3: winter weather area, minor, moderate, major, extreme impacts. */
    WinterStorm("Winter storm severity"),
    /** SPC's experimental machine-learning chance of severe weather from GEFS (the NOMADS `gefs_mlp` files, see [SpcPostMl]), Days 4 to 8 (and 3 when the 12Z run is out), as shaded levels from 1%. */
    MlSevere("GEFS ML probability"),
    /** SPC's chance of a thunderstorm in 24 hours from GEFS (the NOMADS `gefsct` files, JPEG 2000 packed, on a Lambert grid), Days 2 to 8, as shaded levels every 10% from 10%. */
    MlThunder("GEFS thunder probability"),
    /** The Climate Prediction Center's 6-10 day and 8-14 day temperature outlooks (see [Cpc]); the choice's day is the period's first day (6 or 8). */
    CpcTemp("Temperature outlook"),
    /** The same for precipitation. */
    CpcPrecip("Precipitation outlook"),
    /** SPC's Fire Weather Outlook (see [FireOutlook]): Days 1 and 2 as Elevated, Critical and Extremely critical areas, Days 3 to 8 as the chance of critical conditions; with the dry thunderstorm areas. Read by the Overview only. */
    FireWeather("Fire weather"),
    /** The Climate Prediction Center's hazards outlook, days 3 to 7 (see [CpcHazards]); read by the Overview only. */
    CpcHazards("CPC hazards"),
}

/** One outlook of the Storm Prediction Center that can be drawn over a map: a [day] (1-8) and what it shows. */
data class OutlookChoice(val day: Int, val type: OutlookType, val archive: List<ArchivedOutlook> = emptyList()) {
    /** The name of the file in SPC's public GIS data (`https://www.spc.noaa.gov/products/outlook/<name>.lyr.geojson`). */
    val fileName: String
        get() = when {
            day >= 4 -> "day${day}otlk_prob"       // (the older "dayNprob" files, under exper/day4-8, stopped being updated)
            type == OutlookType.Probability -> "day${day}otlk_prob"
            else -> "day${day}otlk_" + when (type) {
                OutlookType.Categorical -> "cat"; OutlookType.Tornado -> "torn"; OutlookType.Wind -> "wind"; else -> "hail"
            }
        }

    /** The file to read: SPC's current file, or for an [archive] choice the first archived outlook (see [OutlookArchive]). */
    val url: String get() = archive.firstOrNull()?.let { OutlookArchive.url(it) } ?: when (type) {
        OutlookType.Rainfall -> "$WPC_ERO/Day${day}_Latest.geojson"
        OutlookType.WinterStorm -> Wssi.url(day)
        OutlookType.MlSevere, OutlookType.MlThunder -> SpcPostMl.directory("")      // (read by the repository: the files are found in the day's listing)
        OutlookType.CpcTemp, OutlookType.CpcPrecip -> Cpc.url(day, type)
        else -> "$BASE/$fileName.lyr.geojson"
    }

    /** The key it is saved under (an archived outlook by its date and cycle). */
    val id: String get() = "$day:${type.name}" + (archive.firstOrNull()?.let { "@${it.validDate}/${it.cycle}" } ?: "")

    /** "Day 1 tornado" (an archived one says when it was issued) */
    val label: String get() = if (type == OutlookType.CpcTemp || type == OutlookType.CpcPrecip) "${Cpc.period(day)} " + (if (type == OutlookType.CpcTemp) "temperature" else "precipitation") + " outlook" else if (type == OutlookType.Rainfall) "Day $day excessive rainfall" else if (type == OutlookType.WinterStorm) "Day $day winter storm severity" else if (type == OutlookType.MlSevere) "Day $day GEFS ML probability" else if (type == OutlookType.MlThunder) "Day $day GEFS thunder probability" else (if (day >= 4) "Day $day severe chance" else "Day $day ${type.label.replaceFirstChar { it.lowercase() }}") +
        (archive.firstOrNull()?.let { " (issued ${formatUtc(it.issued)})" } ?: "")

    companion object {
        const val BASE = "https://www.spc.noaa.gov/products/outlook"
        /** The WPC's Excessive Rainfall Outlook files (GeoJSON, Days 1 to 5). */
        const val WPC_ERO = "https://www.wpc.ncep.noaa.gov/exper/eromap/geojson"

        /** Every outlook the app offers, in menu order. */
        val all: List<OutlookChoice> = buildList {
            for (day in 1..2) for (t in listOf(OutlookType.Categorical, OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail)) add(OutlookChoice(day, t))
            add(OutlookChoice(3, OutlookType.Categorical))
            add(OutlookChoice(3, OutlookType.Probability))
            for (day in 4..8) add(OutlookChoice(day, OutlookType.Probability))
            for (day in 1..5) add(OutlookChoice(day, OutlookType.Rainfall))
            for (day in 1..3) add(OutlookChoice(day, OutlookType.WinterStorm))
            for (day in 3..8) add(OutlookChoice(day, OutlookType.MlSevere))
            for (day in 2..8) add(OutlookChoice(day, OutlookType.MlThunder))
            for (t in listOf(OutlookType.CpcTemp, OutlookType.CpcPrecip)) for (day in listOf(6, 8)) add(OutlookChoice(day, t))
        }

        fun byId(id: String?): OutlookChoice? = all.firstOrNull { it.id == id }
    }
}

/** One area of an outlook: a risk level or a probability, as polygons (each: the outer ring, then its holes; every ring lat0, lon0, lat1, lon1, ...). */
class OutlookShape(
    val title: String,
    val rank: Int,                       // higher = more severe; the more severe areas are drawn (and win a tap) on top
    val color: Int,                      // 0xRRGGBB
    val polygons: List<List<DoubleArray>>,
    val hatched: Boolean = false,        // the "significant severe" / intensity area: drawn dashed, in black hatching instead of a color
    val intensity: Int = 1,    // hatched areas: 1 "/" , 2 "\\" , 3 both (SPC's tornado intensity groups CIG1 to CIG3)
    val fill: Int? = null,                // the color SPC fills it with, where the file gives one ([color] is its outline)
    val shaded: Boolean = false,          // drawn with a faint fill as well as the outline (the winter storm severity areas: many small pieces)
)

/** A loaded outlook: its areas and times (epoch seconds, any may be unknown). */
class OutlookData(val shapes: List<OutlookShape>, val issued: Long?, val valid: Long?, val expires: Long?,
    /** SPC's words where it draws no area on Days 4-8: "Predictability Too Low", "Potential Too Low". */
    val note: String? = null)

/**
 * The 12Z that starts the convective day containing [epoch] (the most recent 12Z at or before it). SPC's outlooks cover convective days, 12Z to 12Z: Day 1 is the
 * one that contains "now", Day 2 the next, and so on to Day 8.
 */
fun convectiveDayStart(epoch: Long): Long = floorDiv(epoch - 12 * 3600L, 86400L) * 86400L + 12 * 3600L

/**
 * The outlook that covers a frame valid at [valid] when [now] is the current time, for the kind of map the user chose ([type]): the day is the convective day
 * of [valid] counted from today's, and the file is the kind's own where SPC issues one. The hazard maps (tornado, wind, hail) exist for Days 1 and 2 only, and
 * the categorical map for Days 1 to 3; every later day, and the hazards on Day 3, show the total severe chance. Null when no outlook covers the time (earlier
 * than today's convective day, or past Day 8).
 *
 * SPC issues the next day's set from about 06Z, hours before that day starts at 12Z, so its file numbers run one ahead of the clock's until then. [validOf] gives the
 * start time written in a file already read (null: not read), which settles the number; until one is read the hour decides.
 */
fun outlookChoiceFor(type: OutlookType, valid: Long, now: Long, validOf: (OutlookChoice) -> Long? = { null }): OutlookChoice? {
    val day = ((convectiveDayStart(valid) - convectiveDayStart(now)) / 86400L).toInt() + 1
    if (type == OutlookType.Rainfall) return if (day in 1..5) OutlookChoice(day, OutlookType.Rainfall) else null      // the WPC's outlook covers Days 1 to 5
    if (type == OutlookType.WinterStorm) return if (day in 1..3) OutlookChoice(day, OutlookType.WinterStorm) else null      // and its winter storm severity Days 1 to 3
    if (type == OutlookType.CpcTemp || type == OutlookType.CpcPrecip) {
        val lead = (floorDiv(valid, 86400L) - floorDiv(now, 86400L)).toInt()
        return Cpc.periodFor(lead)?.let { OutlookChoice(it, type) }      // the Climate Prediction Center's periods start on day 6
    }
    if (type == OutlookType.MlSevere) return if (day in 3..8) OutlookChoice(day, OutlookType.MlSevere) else null
    if (type == OutlookType.MlThunder) return if (day in 2..8) OutlookChoice(day, OutlookType.MlThunder) else null      // the thunder chance: Days 2 to 8      // the machine-learning probabilities: Days 4 to 8 (3 with the 12Z run)
    val rolled = now - convectiveDayStart(now) >= 18 * 3600L
    val guess = spcChoice(type, if (rolled) day - 1 else day)
    val other = spcChoice(type, if (rolled) day else day - 1)
    val target = convectiveDayStart(valid)
    fun holds(c: OutlookChoice) = validOf(c)?.let { convectiveDayStart(it) } == target
    listOfNotNull(guess, other).firstOrNull(::holds)?.let { return it }
    if (guess == null) return null
    return if (validOf(guess) == null) guess else other?.takeIf { validOf(it) == null }
}

/** The files a frame valid at [valid] may be in: both numbers, so the one with the right dates is at hand (see [outlookChoiceFor]). */
fun outlookCandidates(type: OutlookType, valid: Long, now: Long): List<OutlookChoice> {
    if (type !in SPC_TYPES) return listOfNotNull(outlookChoiceFor(type, valid, now))
    val day = ((convectiveDayStart(valid) - convectiveDayStart(now)) / 86400L).toInt() + 1
    return listOfNotNull(spcChoice(type, day), spcChoice(type, day - 1))
}

private val SPC_TYPES = setOf(OutlookType.Categorical, OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail, OutlookType.Probability)

private fun spcChoice(type: OutlookType, day: Int): OutlookChoice? {
    if (day !in 1..8) return null
    val actual = when {
        day >= 4 -> OutlookType.Probability
        day == 3 -> if (type == OutlookType.Categorical) OutlookType.Categorical else OutlookType.Probability
        type == OutlookType.Probability -> OutlookType.Categorical
        else -> type
    }
    return OutlookChoice(day, actual)
}

object OutlookColors {
    private val categories = listOf("TSTM", "MRGL", "SLGT", "ENH", "MDT", "HIGH")

    /** The categorical risk names, lowest first. */
    fun categoryRank(label: String): Int = categories.indexOf(label.uppercase()).let { if (it < 0) -1 else it + 1 }

    /** The colors of wxqt's day 1 map (and SPC's line colors): general thunder is left to the data's own color. */
    val category = mapOf("MRGL" to 0x006400, "SLGT" to 0xFFFF00, "ENH" to 0xFF8C00, "MDT" to 0xFF0000, "HIGH" to 0xFF00FF, "TSTM" to 0x55BB55)

    /** A color for a probability level (percent) when the data gives none: SPC's probability line colors, light green to purple. */
    fun probability(percent: Int): Int = when {
        percent < 5 -> 0x008B00
        percent < 10 -> 0x8B4726
        percent < 15 -> 0xFFC800
        percent < 30 -> 0xFF0000
        percent < 45 -> 0xFF00FF
        percent < 60 -> 0x912CEE
        else -> 0x104E8B
    }
}

private val outlookJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** "202610301200" (yyyyMMddHHmm, UTC) -> epoch seconds, or null. */
internal fun outlookTime(text: String?): Long? {
    if (text == null || text.length != 12 || !text.all { it.isDigit() }) return null
    return epochOf(text.substring(0, 4).toInt(), text.substring(4, 6).toInt(), text.substring(6, 8).toInt(), text.substring(8, 10).toInt(), text.substring(10, 12).toInt(), 0)
}

/** "#FF8C00" -> 0xFF8C00, or null. */
internal fun hexColor(text: String?): Int? = text?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16)

internal fun polygonsOf(geometry: JsonObject?): List<List<DoubleArray>> {
    if (geometry == null) return emptyList()
    val polygons: List<JsonArray> = when (geometry["type"]?.jsonPrimitive?.contentOrNull) {
        "Polygon" -> listOf(geometry["coordinates"]?.jsonArray ?: return emptyList())
        "MultiPolygon" -> (geometry["coordinates"]?.jsonArray ?: return emptyList()).map { it.jsonArray }
        else -> return emptyList()
    }
    val out = ArrayList<List<DoubleArray>>()
    for (polygon in polygons) {
        val rings = ArrayList<DoubleArray>()
        for (ring in polygon) {
            val points = ring.jsonArray
            val values = DoubleArray(points.size * 2)
            var ok = points.size >= 3
            points.forEachIndexed { i, p ->
                val pair = p.jsonArray
                val lon = pair[0].jsonPrimitive.doubleOrNull; val lat = pair[1].jsonPrimitive.doubleOrNull
                if (lon == null || lat == null) ok = false else { values[2 * i] = lat; values[2 * i + 1] = lon }
            }
            if (ok) rings += values
        }
        if (rings.isNotEmpty()) out += rings
    }
    return out
}

/**
 * The areas of an SPC outlook GeoJSON file (`dayNotlk_cat.lyr.geojson` and its relatives): one feature per risk level or probability, with DN, LABEL,
 * LABEL2, VALID / EXPIRE / ISSUE (yyyyMMddHHmm) and the stroke color SPC draws it in. Features that are not polygons (label points) are skipped; an answer that is
 * no map file is an error. Shapes come back lowest level first.
 */
fun parseOutlookGeoJson(text: String): OutlookData {
    val features = mapFeatures(text)
    val shapes = ArrayList<OutlookShape>()
    var issued: Long? = null; var valid: Long? = null; var expires: Long? = null; var note: String? = null
    for (feature in features) {
        try {
            val obj = feature.jsonObject
            val props = obj["properties"]?.jsonObject ?: continue
            fun str(key: String) = (props[key] ?: props[key.lowercase()])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            // the times are read first: a Days 4-8 file with no area still says which day it is for
            issued = issued ?: outlookTime(str("ISSUE")); valid = valid ?: outlookTime(str("VALID")); expires = expires ?: outlookTime(str("EXPIRE"))
            val polygons = polygonsOf(obj["geometry"] as? JsonObject)
            if (polygons.isEmpty()) { str("LABEL")?.takeIf { it.endsWith("Too Low", ignoreCase = true) }?.let { note = it }; continue }
            val label = str("LABEL") ?: ""
            val label2 = str("LABEL2")
            val dn = str("DN")?.toDoubleOrNull()?.toInt()
            val hatched = label.equals("SIGN", ignoreCase = true) || label.startsWith("CIG", ignoreCase = true)   // significant severe / conditional intensity group
            val intensity = if (label.startsWith("CIG", ignoreCase = true)) label.last().digitToIntOrNull()?.coerceIn(1, 3) ?: 1 else 1
            val catRank = OutlookColors.categoryRank(label)
            // probabilities are given as a fraction ("0.05") or a percent; DN is the percent in SPC's files
            val percent = dn ?: label.removeSuffix("%").toDoubleOrNull()?.let { if (it <= 1.0) it * 100 else it }?.toInt()
            val rank = when {
                hatched -> 1000 + intensity
                catRank > 0 -> catRank
                percent != null -> percent
                else -> 0
            }
            val title = label2 ?: when {
                catRank > 0 -> label
                percent != null -> "$percent%"
                else -> label.ifEmpty { "Outlook area" }
            }
            val color = hexColor(str("stroke")) ?: OutlookColors.category[label.uppercase()] ?: if (percent != null) OutlookColors.probability(percent) else 0x808080
            shapes += OutlookShape(title, rank, if (hatched) 0x000000 else color, polygons, hatched, intensity, fill = if (hatched) null else hexColor(str("fill")))
        } catch (e: Exception) { /* one damaged feature does not hide the others */ }
    }
    return OutlookData(shapes.sortedBy { it.rank }, issued, valid, expires, note)
}

/** The most severe area of [shapes] that contains the point (outer ring in, no hole around it), or null. The hatched significant area is not a level and is passed over. */
fun outlookAt(shapes: List<OutlookShape>, lat: Double, lon: Double): OutlookShape? =
    shapes.filter { !it.hatched && it.polygons.any { rings -> pointInRing(lat, lon, rings[0]) && rings.drop(1).none { hole -> pointInRing(lat, lon, hole) } } }
        .maxByOrNull { it.rank }

/** "Slight Risk" -> "Day 1 categorical risk: Slight Risk", for the tap read-out; with [covered] false (see [Coverage]) an empty map is not a "no". */
fun outlookReadout(choice: OutlookChoice, shape: OutlookShape?, covered: Boolean = true): String =
    (if (choice.type == OutlookType.Rainfall || choice.type == OutlookType.WinterStorm) "WPC" else if (choice.type == OutlookType.CpcTemp || choice.type == OutlookType.CpcPrecip) "CPC" else "SPC") + " ${choice.label}: " +
        (shape?.title ?: if (!covered) "does not cover this place" else when (choice.type) { OutlookType.WinterStorm -> "no impact area here"; OutlookType.MlSevere -> "under 1% here"; OutlookType.MlThunder -> "under 10% here"; OutlookType.CpcTemp, OutlookType.CpcPrecip -> "equal chances here"; else -> if (choice.day >= 4 && (choice.type == OutlookType.Categorical || choice.type == OutlookType.Probability)) "no 15% area here" else "no risk area here" })

/** Loads the outlooks over [http]: SPC's and WPC's from the National Weather Service's map server (see [NwsOutlooks]) or the centers' own files. */
class OutlookRepository(private val http: Http, private val core: Core? = null) {
    /**
     * The outlook of [choice] as of [now]. A file that cannot be had throws: it is never taken to mean "no area". Days 4 to 8 are picked by the date each file is
     * valid for, not by its number: SPC issues them twice a day (about 10Z, with a new window of days, and about 21Z, an update of the same window), so after 12Z of the next day (or when an issue is late) "day 5" in the files is today's Day 4.
     */
    suspend fun load(choice: OutlookChoice, now: Long = nowSeconds()): OutlookData {
        if (choice.archive.isNotEmpty()) return loadArchived(choice)
        if (choice.type == OutlookType.WinterStorm) return loadWinter(choice)
        if (choice.type == OutlookType.CpcTemp || choice.type == OutlookType.CpcPrecip) return loadCpc(choice)
        if (choice.type == OutlookType.MlSevere || choice.type == OutlookType.MlThunder) return loadMl(choice, now)
        if (choice.day < 4 || choice.type == OutlookType.Rainfall) {
            // the National Weather Service's map server first; the center's own file when that one is behind, does not say, or does not answer
            val nws = NwsOutlooks(http).load(choice, now)
            if (nws?.current == true) return nws.data
            return try { read(choice, choice.url) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { nws?.data ?: throw e }
        }
        val target = convectiveDayStart(now) + (choice.day - 1) * 86400L
        var failure: Exception? = null
        // the file of the same number first, then its neighbors, nearest first
        for (n in (4..8).sortedBy { kotlin.math.abs(it - choice.day) * 2 - if (it > choice.day) 1 else 0 }) {
            try {
                val data = read(choice, OutlookChoice(n, OutlookType.Probability).url)
                if (data.valid == target) return data
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
        }
        if (failure != null) NwsOutlooks(http).later(target)?.let { return it }
        throw failure ?: RefsException("SPC has not issued an outlook for Day ${choice.day} yet")
    }

    /** The machine-learning chance of severe weather (or the thunder chance) for a day: the newest run's file whose 24 hours are the day's (12Z to 12Z), decoded and drawn as levels. */
    private suspend fun loadMl(choice: OutlookChoice, now: Long): OutlookData {
        val decoder = core ?: throw RefsException("the SPC probabilities need the GRIB decoder")
        val product = if (choice.type == OutlookType.MlThunder) SpcPostMl.THUNDER else "severe_std"
        val (file, field) = readMl(mlFiles(product, now), product, choice.day, now, decoder)
        return SpcPostMl.outlookAt(product, field.values, field.grid.columns, field.grid.rows, file.run, file.end) { x, y -> decoder.gridToLatLon(field.grid, x, y) }
    }

    /** The files of [product] in the listings of today and yesterday. */
    private suspend fun mlFiles(product: String, now: Long): List<SpcPostFile> {
        val files = ArrayList<SpcPostFile>()
        for (back in 0..1) {
            val c = civilFromEpoch(now - back * 86400L)
            val date = c[0].toString().padStart(4, '0') + c[1].toString().padStart(2, '0') + c[2].toString().padStart(2, '0')
            val listing = http.get(SpcPostMl.directory(date, product))
            if (listing.status == 200) files += SpcPostMl.parse(listing.body.decodeToString(), date, product)
        }
        return files
    }

    /** The newest of [files] for the outlook day [day], read and decoded. */
    private suspend fun readMl(files: List<SpcPostFile>, product: String, day: Int, now: Long, decoder: Core): Pair<SpcPostFile, GridField> {
        val what = if (product == SpcPostMl.THUNDER) "thunder probabilities" else "machine-learning probabilities"
        val file = SpcPostMl.pick(files, convectiveDayStart(now) + day * 86400L) ?: throw RefsException("SPC's $what do not reach Day $day yet")
        val got = http.get(file.url)
        if (got.status != 200 || got.body.isEmpty()) throw RefsException("the $what could not be read (HTTP ${got.status})")
        val field = try { decoder.decodeGrib(got.body) } catch (e: Exception) { throw RefsException("the $what could not be decoded: ${e.message}") }
        return file to field
    }

    /**
     * The machine-learning severe chance (percent) at a place on each of [days], for the days on which SPC's own outlook only says "under 15%". A day that could not be read, or a
     * place off the grid, is null: never taken as zero.
     */
    suspend fun mlSevereAt(days: IntRange, lat: Double, lon: Double, now: Long = nowSeconds()): List<Double?> {
        val decoder = core ?: return days.map { null }
        val product = "severe_std"
        val files = try { mlFiles(product, now) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return days.map { null } }
        return days.map { day ->
            try {
                val field = readMl(files, product, day, now, decoder).second
                val g = decoder.latLonToGrid(field.grid, lat, lon)
                val x = kotlin.math.round(g[0]).toInt(); val y = kotlin.math.round(g[1]).toInt()
                if (x !in 0 until field.grid.columns || y !in 0 until field.grid.rows) null
                else field.values[y * field.grid.columns + x].takeIf { it in 0f..100f }?.toDouble()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        }
    }

    /** The Climate Prediction Center's latest 6-10 day or 8-14 day outlook of temperature or precipitation. */
    private suspend fun loadCpc(choice: OutlookChoice): OutlookData {
        var result = http.get(choice.url)
        if (result.status >= 500) { kotlinx.coroutines.delay(2000); result = http.get(choice.url) }      // (the map service answers 504 now and then: once more)
        if (result.status != 200) throw RefsException("the CPC outlook could not be read (HTTP ${result.status})")
        val data = reading { Cpc.parse(result.body.decodeToString(), choice.type) }
        if (data.shapes.isEmpty() && data.issued == null) throw RefsException("the CPC outlook could not be read")
        return data
    }

    /** The Winter Storm Severity Index of a day: the service answers 2000 areas at most, so the pages of 2000 are read until one is short. */
    private suspend fun loadWinter(choice: OutlookChoice): OutlookData {
        val parts = ArrayList<OutlookData>()
        var offset = 0
        while (offset < Wssi.MAX_AREAS) {
            val result = http.get(choice.url + "&resultOffset=$offset&resultRecordCount=${Wssi.PAGE}")
            if (result.status != 200) throw RefsException("the winter storm severity index could not be read (HTTP ${result.status})")
            val (part, count) = reading { val text = result.body.decodeToString(); Wssi.parse(text) to Wssi.featureCount(text) }
            parts += part
            if (count < Wssi.PAGE) break
            offset += Wssi.PAGE
        }
        return reading { Wssi.merge(parts) }
    }

    private suspend fun read(choice: OutlookChoice, url: String): OutlookData {
        val result = http.get(url)
        when (result.status) {
            200 -> {}
            404 -> throw RefsException("${choice.label} has not been issued")
            else -> throw RefsException("the SPC outlook could not be read (HTTP ${result.status})")
        }
        return reading { if (choice.type == OutlookType.Rainfall) parseEroGeoJson(result.body.decodeToString()) else parseOutlookGeoJson(result.body.decodeToString()) }
    }

    /** An archived outlook: the first of the choice's candidates the archive holds (a few at a time, so a loop does not open dozens of connections). */
    private suspend fun loadArchived(choice: OutlookChoice): OutlookData = archiveGate.withPermit {
        var failure: Exception? = null
        for (a in choice.archive) {
            try {
                val result = http.get(OutlookArchive.url(a))
                if (result.status != 200) { failure = RefsException("the archived outlook could not be read (HTTP ${result.status})"); continue }
                reading { parseArchivedOutlook(result.body.decodeToString(), a.type) }?.let { return@withPermit it }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
        }
        throw failure ?: RefsException("no outlook was archived for that time")
    }
}


/** An outlook kept in the Iowa Environmental Mesonet's archive of SPC outlooks: the convective day it is valid for (its first calendar date), the issuance cycle (UTC hour), and what it is. */
data class ArchivedOutlook(val validDate: String, val cycle: Int, val day: Int, val type: OutlookType, val issued: Long)

/**
 * Which archived outlook was in place at a time. The archive (`https://mesonet.agron.iastate.edu/api/1/nws/spc_outlook.geojson?day=&valid=&cycle=`) has every
 * outlook back to the 2010s, one file per day, date and cycle holding every map of it (categorical, tornado, wind, hail, the total severe chance).
 */
object OutlookArchive {
    const val BASE = "https://mesonet.agron.iastate.edu/api/1/nws/spc_outlook.geojson"

    /** The cycles (UTC hours, as the archive labels them) of the issuances of each day's outlook. Day 1 is also updated at 01Z, which already belongs to the next calendar date. Days 4 to 8 have come out twice a day since early December 2026 (about 10Z and 21Z). */
    private val cycles: Map<Int, List<Int>> = mapOf(1 to listOf(1, 6, 13, 16, 20), 2 to listOf(7, 17), 3 to listOf(8, 20)) + (4..8).associateWith { listOf(10, 21) }

    /** The archive is not limited here: a date it does not hold simply has no outlook. */
    fun url(a: ArchivedOutlook) = "$BASE?day=${a.day}&valid=${a.validDate}&cycle=${a.cycle}"

    /** When the outlook of [day] for the convective day starting at [dayStart] (a 12Z) was issued at [cycle] (the hour), in epoch seconds. */
    fun issueTime(day: Int, dayStart: Long, cycle: Int): Long {
        val midnight = dayStart - 12 * 3600L            // 00Z of the date the convective day starts on
        val date = when {
            day == 1 -> if (cycle < 6) midnight + 86400L else midnight       // the 01Z update comes after midnight
            else -> midnight - (day - 1) * 86400L                              // a later day's outlook is issued the days before
        }
        return date + cycle * 3600L
    }

    private fun dateOf(dayStart: Long): String {
        val c = civilFromEpoch(dayStart)
        return "${c[0]}-${c[1].toString().padStart(2, '0')}-${c[2].toString().padStart(2, '0')}"
    }

    /**
     * The outlooks for the convective day of [valid] that existed at [asOf], the newest issuance first (at most [limit]; the first is the one that was in place,
     * the others are what to try when the archive lacks it). The map shown for each follows the same rules as [outlookChoiceFor].
     */
    fun candidates(type: OutlookType, valid: Long, asOf: Long, limit: Int = 4): List<ArchivedOutlook> {
        if (type == OutlookType.Rainfall) return emptyList()
        val dayStart = convectiveDayStart(valid)
        val date = dateOf(dayStart)
        val out = ArrayList<ArchivedOutlook>()
        for (day in 1..8) for (cycle in cycles.getValue(day)) {
            val issued = issueTime(day, dayStart, cycle)
            if (issued > asOf) continue
            val actual = when {
                day >= 4 -> OutlookType.Probability
                day == 3 -> if (type == OutlookType.Categorical) OutlookType.Categorical else OutlookType.Probability
                type == OutlookType.Probability -> OutlookType.Categorical
                else -> type
            }
            out += ArchivedOutlook(date, cycle, day, actual, issued)
        }
        return out.sortedByDescending { it.issued }.take(limit)
    }
}

/** The outlook of [type] for a frame valid at [valid] as it stood at [asOf] (the run's start, or the frame's own time), from the archive; null when none had been issued. */
fun outlookArchiveFor(type: OutlookType, valid: Long, asOf: Long): OutlookChoice? {
    if (type == OutlookType.Rainfall || type == OutlookType.MlSevere || type == OutlookType.MlThunder || type == OutlookType.CpcTemp || type == OutlookType.CpcPrecip) return null          // the Mesonet's archive holds SPC's outlooks only (none of the machine-learning files)
    val list = OutlookArchive.candidates(type, valid, asOf)
    val first = list.firstOrNull() ?: return null
    return OutlookChoice(first.day, first.type, list)
}

private fun archiveTitle(threshold: String): String = when (threshold.uppercase()) {
    "TSTM" -> "General Thunderstorms"; "MRGL" -> "Marginal Risk"; "SLGT" -> "Slight Risk"; "ENH" -> "Enhanced Risk"; "MDT" -> "Moderate Risk"; "HIGH" -> "High Risk"
    else -> threshold
}

/**
 * The areas of one map ([type]) of an archived outlook file: the features of its category, the categorical risks or the probabilities (given as fractions, "0.05"),
 * and the hatched "SIGN" / "CIG1 to 3" areas. Null when the text is not an outlook file or holds no features at all (the archive has nothing for that date and cycle);
 * an outlook that has no area of [type] gives an empty list of shapes.
 */
fun parseArchivedOutlook(text: String, type: OutlookType): OutlookData? {
    val features = try { outlookJson.parseToJsonElement(text).jsonObject["features"]?.jsonArray } catch (e: Exception) { null } ?: return null
    if (features.isEmpty()) return null
    val wanted = when (type) {
        OutlookType.Categorical -> "CATEGORICAL"; OutlookType.Tornado -> "TORNADO"; OutlookType.Wind -> "WIND"; OutlookType.Hail -> "HAIL"; OutlookType.Probability -> "ANY SEVERE"
        OutlookType.Rainfall, OutlookType.WinterStorm, OutlookType.MlSevere, OutlookType.MlThunder, OutlookType.CpcTemp, OutlookType.CpcPrecip, OutlookType.FireWeather, OutlookType.CpcHazards -> return null
    }
    val shapes = ArrayList<OutlookShape>()
    var issued: Long? = null; var expires: Long? = null
    for (feature in features) {
        try {
            val obj = feature.jsonObject
            val props = obj["properties"]?.jsonObject ?: continue
            fun str(key: String) = props[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            issued = issued ?: str("product_issue")?.let { isoToEpoch(it) }; expires = expires ?: str("expire")?.let { isoToEpoch(it) }
            if (!str("category").equals(wanted, ignoreCase = true)) continue
            val polygons = polygonsOf(obj["geometry"] as? JsonObject)
            if (polygons.isEmpty()) continue
            val threshold = str("threshold") ?: continue
            val hatched = threshold.equals("SIGN", ignoreCase = true) || threshold.startsWith("CIG", ignoreCase = true)
            val intensity = if (threshold.startsWith("CIG", ignoreCase = true)) threshold.last().digitToIntOrNull()?.coerceIn(1, 3) ?: 1 else 1
            val catRank = OutlookColors.categoryRank(threshold)
            val percent = threshold.toDoubleOrNull()?.let { if (it <= 1.0) (it * 100 + 0.5).toInt() else it.toInt() }
            val rank = when { hatched -> 1000 + intensity; catRank > 0 -> catRank; percent != null -> percent; else -> 0 }
            val title = when {
                hatched -> "Significant severe"
                catRank > 0 -> archiveTitle(threshold)
                percent != null -> "$percent%"
                else -> threshold
            }
            val color = OutlookColors.category[threshold.uppercase()] ?: if (percent != null) OutlookColors.probability(percent) else 0x808080
            shapes += OutlookShape(title, rank, if (hatched) 0x000000 else color, polygons, hatched, intensity)
        } catch (e: Exception) { /* one damaged feature does not hide the others */ }
    }
    return OutlookData(shapes.sortedBy { it.rank }, issued, null, expires)
}

private val archiveGate = Semaphore(4)

@OptIn(kotlin.time.ExperimentalTime::class)
private fun nowSeconds(): Long = Clock.System.now().epochSeconds


/** The WPC's categories of the Excessive Rainfall Outlook, lowest first: the name, the chance of exceeding flash-flood guidance within 25 miles, and a line color. */
object EroColors {
    val names = listOf("Marginal", "Slight", "Moderate", "High")
    val chance = listOf(5, 15, 40, 70)
    val color = listOf(0x66BB6A, 0xFFEB3B, 0xE53935, 0xD500F9)
}

private fun eroTime(text: String?): Long? {
    val t = text?.trim() ?: return null
    return isoToEpoch(t.replace(' ', 'T') + "+00:00")
}

/**
 * The areas of a WPC Excessive Rainfall Outlook file (`DayN_Latest.geojson`): one feature per category (`dn` 1 Marginal ... 4 High, `OUTLOOK` the name and its chance), with ISSUE_TIME
 * and the valid span (START_TIME / END_TIME, or VALID_TIME "12Z 11/29/26 - 12Z 11/30/26"), UTC. A day with no area is a single point feature ("None Expected"): no shapes. An answer that
 * is no map file is an error. Shapes come back lowest level first, titled "Moderate rainfall risk".
 */
fun parseEroGeoJson(text: String): OutlookData {
    val features = mapFeatures(text)
    val shapes = ArrayList<OutlookShape>()
    var issued: Long? = null; var valid: Long? = null; var expires: Long? = null
    for (feature in features) {
        try {
            val obj = feature.jsonObject
            val props = obj["properties"]?.jsonObject ?: continue
            fun str(key: String) = (props[key] ?: props[key.lowercase()])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            issued = issued ?: eroTime(str("ISSUE_TIME"))
            valid = valid ?: eroTime(str("START_TIME"))
            expires = expires ?: eroTime(str("END_TIME"))
            if (valid == null || expires == null) Regex("""(\d\d)Z (\d\d)/(\d\d)/(\d\d)\s*-\s*(\d\d)Z (\d\d)/(\d\d)/(\d\d)""").find(str("VALID_TIME").orEmpty())?.groupValues?.let { g ->
                valid = valid ?: isoToEpoch("20${g[4]}-${g[2]}-${g[3]}T${g[1]}:00:00+00:00")
                expires = expires ?: isoToEpoch("20${g[8]}-${g[6]}-${g[7]}T${g[5]}:00:00+00:00")
            }
            val polygons = polygonsOf(obj["geometry"] as? JsonObject)
            if (polygons.isEmpty()) continue
            val dn = props["dn"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toInt()
                ?: EroColors.names.indexOfFirst { str("OUTLOOK")?.startsWith(it, ignoreCase = true) == true }.let { if (it < 0) null else it + 1 }
            if (dn == null || dn !in 1..4) continue
            shapes += OutlookShape("${EroColors.names[dn - 1]} rainfall risk", dn, EroColors.color[dn - 1], polygons)
        } catch (e: Exception) { /* one damaged feature does not hide the others */ }
    }
    return OutlookData(shapes.sortedBy { it.rank }, issued, valid, expires)
}


/**
 * SPC's Fire Weather Outlook as the NWS map service (`fire_weather/SPC_firewx`) serves it: Days 1 and 2, each a categorical layer (Elevated, Critical, Extremely Critical: DN 5, 8, 10) and a dry
 * thunderstorm layer (Isolated, Scattered: DN 2, 3). A day with no area is one feature without geometry (DN 0): no shapes.
 */
object FireOutlook {
    private const val SERVICE = "https://mapservices.weather.noaa.gov/vector/rest/services/fire_weather/SPC_firewx/MapServer"

    /** The service layers of [day] (1 or 2): the categorical one and the dry thunderstorm one; none for other days. */
    fun layers(day: Int): List<Int> = when (day) { 1 -> listOf(1, 2); 2 -> listOf(4, 5); else -> emptyList() }

    fun isDryThunder(layer: Int) = layer == 2 || layer == 5

    fun url(layer: Int) = "$SERVICE/$layer/query?where=${urlEncode("1=1")}&outFields=*&outSR=4326&f=geojson"

    private val categories = mapOf(5 to ("Elevated fire weather" to 0xF4A460), 8 to ("Critical fire weather" to 0xFF0000), 10 to ("Extremely critical fire weather" to 0xFF00FF))
    private val dryThunder = mapOf(2 to ("Isolated dry thunderstorms" to 0x8B4513), 3 to ("Scattered dry thunderstorms" to 0xD2691E))

    /** The areas of one layer's GeoJSON reply; an answer that is no map file is an error. */
    fun parse(text: String, layer: Int): OutlookData {
        val features = mapFeatures(text)
        val names = if (isDryThunder(layer)) dryThunder else categories
        val shapes = ArrayList<OutlookShape>()
        var valid: Long? = null; var expires: Long? = null
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                fun str(key: String) = props[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                valid = valid ?: outlookTime(str("valid")); expires = expires ?: outlookTime(str("expire"))
                val dn = str("dn")?.toDoubleOrNull()?.toInt() ?: continue
                val (title, color) = names[dn] ?: continue
                val polygons = polygonsOf(obj["geometry"] as? JsonObject)
                if (polygons.isEmpty()) continue
                shapes += OutlookShape(title, dn, color, polygons)
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return OutlookData(shapes.sortedBy { it.rank }, null, valid, expires)
    }

    /** The areas of several layers together (the categorical, then the dry thunderstorm ones), lowest first within a layer. */
    fun merge(parts: List<OutlookData>): OutlookData = OutlookData(parts.flatMap { it.shapes }, parts.firstNotNullOfOrNull { it.issued }, parts.firstNotNullOfOrNull { it.valid }, parts.firstNotNullOfOrNull { it.expires },
        parts.firstNotNullOfOrNull { it.note }.takeIf { parts.all { p -> p.shapes.isEmpty() } })

    // ---- Days 3 to 8 ----
    // SPC's Day 3-8 outlook is a chance, not a category: winds with low humidity at 40% and 70% (70% is the Critical area), dry thunderstorms at 10% and 40%. The service has three layers a
    // day from Day 3: a group (6, 9, ... 21: no features), the dry thunderstorm layer (3n-2) and the winds and low humidity layer (3n-1). The day number counts from the issue, which is in
    // the afternoon (about 2155Z): before it the "Day 3" files are a day behind the Overview's Day 3, so the caller tries [candidates] and keeps the one whose valid time fits.

    /** The layers of SPC's Day [n] (3 to 8): winds with low humidity, then dry thunderstorms; none for other days. */
    fun extendedLayers(n: Int): List<Int> = if (n in 3..8) listOf(3 * n - 1, 3 * n - 2) else emptyList()

    /** The SPC day numbers that may hold the Overview's Day [day] (3 to 8): its own number, or the next one (until the afternoon issue the files are a day behind). */
    fun candidates(day: Int): List<Int> = if (day in 3..8) listOf(day, day + 1).filter { it <= 8 } else emptyList()

    private fun isExtendedDryThunder(layer: Int) = layer >= 7 && layer % 3 == 1

    private val windChances = mapOf(40 to ("40% chance of critical fire weather" to 5), 70 to ("70% chance of critical fire weather" to 8))
    private val dryChances = mapOf(10 to ("10% chance of dry thunderstorms" to 2), 40 to ("40% chance of dry thunderstorms" to 3))
    private val windColors = mapOf(40 to 0xF4A460, 70 to 0xFF0000)
    private val dryColors = mapOf(10 to 0x8B4513, 40 to 0xD2691E)

    /** The areas of one Day 3-8 layer's GeoJSON reply (`dn` 40 or 70 for winds, 10 or 40 for dry thunderstorms; `dn` 0 is a day with no area, its `label` the words, "Probability Too Low"). An answer that is no map file is an error. */
    fun parseExtended(text: String, layer: Int): OutlookData {
        val features = mapFeatures(text)
        val dry = isExtendedDryThunder(layer)
        val names = if (dry) dryChances else windChances
        val colors = if (dry) dryColors else windColors
        val shapes = ArrayList<OutlookShape>()
        var issued: Long? = null; var valid: Long? = null; var expires: Long? = null; var note: String? = null
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                fun str(key: String) = props[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                issued = issued ?: outlookTime(str("issue")); valid = valid ?: outlookTime(str("valid")); expires = expires ?: outlookTime(str("expire"))
                val dn = str("dn")?.toDoubleOrNull()?.toInt() ?: continue
                if (dn == 0) { note = note ?: str("label"); continue }
                val (title, rank) = names[dn] ?: continue
                val polygons = polygonsOf(obj["geometry"] as? JsonObject)
                if (polygons.isEmpty()) continue
                val color = hexColor(str("stroke")) ?: colors.getValue(dn)
                shapes += OutlookShape(title, rank, color, polygons, fill = hexColor(str("fill")))
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        return OutlookData(shapes.sortedBy { it.rank }, issued, valid, expires, note)
    }
}

/**
 * The Weather Prediction Center's Winter Storm Severity Index as the NWS map service (`outlooks/wpc_wssi`) serves it: one layer a day (1 to 3) of the overall impact,
 * the areas (the grid cells of the index joined into pieces) each with an `impact` (WINTER WEATHER AREA, MINOR, MODERATE, MAJOR, EXTREME) and the times of the day
 * ("12Z 2026/12/14"). The service gives at most [PAGE] areas a request, and a day can have more than one page.
 */
object Wssi {
    private const val SERVICE = "https://mapservices.weather.noaa.gov/vector/rest/services/outlooks/wpc_wssi/MapServer"
    const val PAGE = 2000
    const val MAX_AREAS = 12000

    /** The query of [day] (1 to 3, the layer of that overall impact day; a page is asked for by adding `&resultOffset=`). */
    fun url(day: Int) = "$SERVICE/${day.coerceIn(1, 3)}/query?where=${urlEncode("1=1")}&outFields=impact,issue_time,start_time,end_time&outSR=4326&f=geojson&geometryPrecision=2&maxAllowableOffset=0.02"

    private val impacts = mapOf(
        "WINTER WEATHER AREA" to Triple(1, "Winter weather area", 0x7C98B3), "MINOR" to Triple(2, "Minor impacts", 0xE0C800), "MODERATE" to Triple(3, "Moderate impacts", 0xF7962F),
        "MAJOR" to Triple(4, "Major impacts", 0xE61F26), "EXTREME" to Triple(5, "Extreme impacts", 0x7853A1),
    )

    /** "12Z 2026/12/14" -> epoch seconds, or null. */
    internal fun time(text: String?): Long? {
        val g = Regex("""(\d\d)Z (\d{4})/(\d\d)/(\d\d)""").find(text.orEmpty())?.groupValues ?: return null
        return epochOf(g[2].toInt(), g[3].toInt(), g[4].toInt(), g[1].toInt(), 0, 0)
    }

    /** How many areas a reply holds (the page is full when it holds [PAGE]). */
    fun featureCount(text: String): Int = try { outlookJson.parseToJsonElement(text).jsonObject["features"]?.jsonArray?.size ?: 0 } catch (e: Exception) { 0 }

    /** The areas of one reply, joined by level (one shape of all its pieces) and shaded; an answer that is no map file is an error. Lowest level first. */
    fun parse(text: String): OutlookData {
        val features = mapFeatures(text)
        val byLevel = HashMap<Int, ArrayList<List<DoubleArray>>>()
        var issued: Long? = null; var valid: Long? = null; var expires: Long? = null
        for (feature in features) {
            try {
                val obj = feature.jsonObject
                val props = obj["properties"]?.jsonObject ?: continue
                fun str(key: String) = props[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                issued = issued ?: time(str("issue_time")); valid = valid ?: time(str("start_time")); expires = expires ?: time(str("end_time"))
                val (rank, _, _) = impacts[str("impact")?.uppercase()] ?: continue
                val polygons = polygonsOf(obj["geometry"] as? JsonObject)
                if (polygons.isNotEmpty()) byLevel.getOrPut(rank) { ArrayList() } += polygons
            } catch (e: Exception) { /* one damaged feature does not hide the others */ }
        }
        val shapes = byLevel.entries.sortedBy { it.key }.map { (rank, polygons) ->
            val (_, title, color) = impacts.values.first { it.first == rank }
            OutlookShape(title, rank, color, polygons, shaded = true)
        }
        return OutlookData(shapes, issued, valid, expires)
    }

    /** The pages of a day together: the pieces of each level joined. */
    fun merge(parts: List<OutlookData>): OutlookData {
        val levels = parts.flatMap { it.shapes }.groupBy { it.rank }
        val shapes = levels.entries.sortedBy { it.key }.map { (_, list) -> OutlookShape(list.first().title, list.first().rank, list.first().color, list.flatMap { it.polygons }, shaded = true) }
        return OutlookData(shapes, parts.firstNotNullOfOrNull { it.issued }, parts.firstNotNullOfOrNull { it.valid }, parts.firstNotNullOfOrNull { it.expires })
    }
}

/**
 * The regional view that fits [shapes] (outline polygons: lat0, lon0, lat1, lon1, ...) best: the smallest region that holds all of their box, else the region that holds the most of it. Null when no region
 * touches it, or the first of [sectors] (the whole country) is the only fit.
 */
fun regionFor(shapes: List<DoubleArray>, sectors: List<Sector>): Sector? {
    var s = 90.0; var n = -90.0; var w = 180.0; var e = -180.0
    var any = false
    for (r in shapes) for (i in 0 until r.size / 2) { any = true; s = minOf(s, r[2 * i]); n = maxOf(n, r[2 * i]); w = minOf(w, r[2 * i + 1]); e = maxOf(e, r[2 * i + 1]) }
    if (!any) return null
    val regions = sectors.drop(1)
    regions.filter { it.south <= s && it.north >= n && it.west <= w && it.east >= e }.minByOrNull { (it.north - it.south) * (it.east - it.west) }?.let { return it }
    // scattered areas (no region holds them all): fit the largest single outline instead
    fun box(ring: DoubleArray): DoubleArray {
        var rs = 90.0; var rn = -90.0; var rw = 180.0; var re = -180.0
        for (i in 0 until ring.size / 2) { rs = minOf(rs, ring[2 * i]); rn = maxOf(rn, ring[2 * i]); rw = minOf(rw, ring[2 * i + 1]); re = maxOf(re, ring[2 * i + 1]) }
        return doubleArrayOf(rs, rn, rw, re)
    }
    val big = shapes.filter { it.size >= 2 }.map { box(it) }.maxByOrNull { (it[1] - it[0]) * (it[3] - it[2]) } ?: return null
    regions.filter { it.south <= big[0] && it.north >= big[1] && it.west <= big[2] && it.east >= big[3] }.minByOrNull { (it.north - it.south) * (it.east - it.west) }?.let { return it }
    fun overlap(r: Sector) = maxOf(0.0, minOf(big[1], r.north) - maxOf(big[0], r.south)) * maxOf(0.0, minOf(big[3], r.east) - maxOf(big[2], r.west))
    return regions.maxByOrNull { overlap(it) }?.takeIf { overlap(it) > 0.0 }
}
