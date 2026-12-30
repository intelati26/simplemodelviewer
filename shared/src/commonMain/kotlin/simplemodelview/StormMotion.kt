package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * One storm object: its middle and how it moves, in meters a second toward the east and toward the north; ProbSevere's tornado chance ([probTor], %), its
 * strongest 0-2 km and 98th-percentile 3-6 km MRMS azimuthal shear (s^-1), the radar beam's mean height over it (km) and its outline (lat, lon, lat, lon, ...).
 */
class StormTrack(
    val lat: Double, val lon: Double, val east: Double, val north: Double,
    val probTor: Int? = null, val lowShear: Double? = null, val midShear: Double? = null, val beamKm: Double? = null, val outline: DoubleArray = DoubleArray(0),
    /** ProbSevere's other chances (%), its largest expected hail (MESH, inches) and its strongest reflectivity (dBZ). */
    val probSevere: Int? = null, val probHail: Int? = null, val probWind: Int? = null, val meshInches: Double? = null, val maxDbz: Double? = null,
) {
    /** The tap is inside the storm's outline (lat, lon pairs). */
    fun contains(lat: Double, lon: Double): Boolean {
        val n = outline.size / 2
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val yi = outline[2 * i]; val xi = outline[2 * i + 1]; val yj = outline[2 * j]; val xj = outline[2 * j + 1]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Fast enough for a motion arrow (a slower one would be a stub). */
    val moving: Boolean get() = speed >= STORM_SLOWEST

    val speed: Double get() = hypot(east, north)

    /** Where it would be after [minutes] at this motion, as latitude and longitude. */
    fun after(minutes: Int): DoubleArray {
        val seconds = minutes * 60.0
        return doubleArrayOf(lat + north * seconds / METERS_A_DEGREE, lon + east * seconds / (METERS_A_DEGREE * cos(lat * PI / 180.0)))
    }
}

private const val METERS_A_DEGREE = 111_320.0

/** The arrows reach this far ahead, with a mark every [STORM_TICK_MINUTES]. */
const val STORM_MINUTES = 60
const val STORM_TICK_MINUTES = 15

/** Slower than this (m/s) a storm gets no arrow: it would be a stub. */
const val STORM_SLOWEST = 2.0

/**
 * The storm objects of one of NOAA's MRMS ProbSevere JSON files: each outline's middle, with MOTION_EAST and MOTION_SOUTH (meters a second; south is
 * positive southward). Damaged text gives fewer storms, never an exception.
 */
fun parseStormTracks(text: String): List<StormTrack> = try {
    Json.parseToJsonElement(text).jsonObject["features"]?.jsonArray.orEmpty().mapNotNull { feature ->
        try {
            val f = feature.jsonObject
            val p = f["properties"] as JsonObject
            fun number(name: String) = (p[name] as? JsonPrimitive)?.content?.toDoubleOrNull()
            // (the chances of the older files in the archive are in a part of their own, one model each)
            fun chance(name: String) = number(name)?.toInt()
                ?: (((f["models"] as? JsonObject)?.get(name.lowercase()) as? JsonObject)?.get("PROB") as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()
            val ring = f["geometry"]!!.jsonObject["coordinates"]!!.jsonArray[0].jsonArray.map { it.jsonArray }
            val points = if (ring.size > 1 && ring.first() == ring.last()) ring.dropLast(1) else ring        // (the closing point would count twice)
            val lon = points.sumOf { (it[0] as JsonPrimitive).content.toDouble() } / points.size
            val lat = points.sumOf { (it[1] as JsonPrimitive).content.toDouble() } / points.size
            val east = number("MOTION_EAST") ?: 0.0
            val south = number("MOTION_SOUTH") ?: 0.0
            val outline = DoubleArray(points.size * 2) { i -> (points[i / 2][1 - i % 2] as JsonPrimitive).content.toDouble() }
            // every storm is kept (a slow one can still rotate); the arrows skip the slow ones
            StormTrack(lat, lon, east, -south, chance("ProbTor"), number("MAXLLAZ"), number("P98MLAZ"), number("AVG_BEAM_HGT"), outline,
                chance("ProbSevere"), chance("ProbHail"), chance("ProbWind"), number("MESH"), number("COMPREF")).takeIf { points.isNotEmpty() }
        } catch (_: Exception) { null }
    }
} catch (_: Exception) { emptyList() }

private val STORM_FILE = Regex("MRMS_PROBSEVERE_(\\d{8})_(\\d{6})\\.json")

/** The files of a directory listing, by their valid time (epoch seconds). */
fun stormFiles(listing: String): Map<Long, String> = STORM_FILE.findAll(listing).mapNotNull { m ->
    val (d, t) = m.destructured
    isoToEpoch("${d.take(4)}-${d.substring(4, 6)}-${d.substring(6)}T${t.take(2)}:${t.substring(2, 4)}:${t.substring(4)}Z")?.let { it to m.value }
}.toMap()

/** The file time nearest [at] and no more than [tolerance] seconds from it. */
fun nearestStormTime(times: Collection<Long>, at: Long, tolerance: Long = 360): Long? =
    times.minByOrNull { abs(it - at) }?.takeIf { abs(it - at) <= tolerance }

/** Reads NOAA's ProbSevere JSON over [http]: from the MRMS bucket on AWS (every scan since 2020), and from NOAA's own server (the last day) when that does not answer. */
class StormMotionRepository(private val http: Http) {
    /** The files after [after] (epoch seconds), oldest first and at most [count]. */
    suspend fun list(after: Long, count: Int): Map<Long, String> {
        val name = fileName(after)
        read("$AWS/?list-type=2&max-keys=$count&prefix=ProbSevere/&start-after=ProbSevere/${dayOf(name)}/$name")?.let { return stormFiles(it).filterKeys { t -> t > after } }
        val refused = failure()
        val recent = stormFiles(read(NOAA) ?: throw failure())
        // (it keeps a day: for an older time its list says nothing, which must not pass for "no storms")
        if (recent.isEmpty() || recent.keys.min() > after + 3600) throw refused
        return recent.filterKeys { it > after }
    }

    suspend fun load(name: String): List<StormTrack> =
        parseStormTracks(read("$AWS/ProbSevere/${dayOf(name)}/$name") ?: read(NOAA + name) ?: throw failure())

    private var last = 0
    private fun failure() = RefsException("storm motion could not be read (HTTP $last)")

    private suspend fun read(url: String): String? {
        val result = try { http.get(url) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { last = 0; return null }
        last = result.status
        return if (result.status == 200) result.body.decodeToString() else null
    }

    companion object {
        const val AWS = MrmsCatalog.BUCKET
        const val NOAA = "https://mrms.ncep.noaa.gov/ProbSevere/PROBSEVERE/"

        private fun dayOf(name: String) = name.removePrefix("MRMS_PROBSEVERE_").take(8)

        internal fun fileName(time: Long): String {
            val c = civilFromEpoch(time)
            fun two(n: Int) = n.toString().padStart(2, '0')
            return "MRMS_PROBSEVERE_${c[0]}${two(c[1])}${two(c[2])}_${two(c[3])}${two(c[4])}${two(c[5])}.json"
        }
    }
}

/**
 * The storm files known so far, listed a UTC day at a time as frames of that day are asked for; of the day still going, only what is new is listed again.
 * [find] is for one caller at a time; the others may be asked from any thread.
 */
class StormFileList(private val repo: StormMotionRepository) {
    @Volatile private var files: Map<Long, String> = emptyMap()
    @Volatile private var listed: Map<Long, Long> = emptyMap()          // the days listed, and when

    private fun dayOf(at: Long) = at - floorMod(at, DAY)

    /** The time of the file for a radar frame of [at], of those known. */
    fun nearest(at: Long): Long? = nearestStormTime(files.keys, at)

    /** Whether the day of [at] has been listed: with no [nearest], nothing is posted for it. */
    fun looked(at: Long): Boolean = dayOf(at) in listed

    fun name(time: Long): String = files.getValue(time)

    /** [nearest], after listing what may be missing at [now]. */
    suspend fun find(at: Long, now: Long): Long? {
        val day = dayOf(at)
        val before = listed[day]
        if (before == null) {
            // (from a little before midnight, for the first frames of the day; a day is about 720 files)
            val found = repo.list(day - 360, 800)
            if (listed.size >= 8) { files = emptyMap(); listed = emptyMap() }
            files = files + found; listed = listed + (day to now)
        } else if (day + DAY + 900 > now) {
            val newest = files.keys.filter { it < day + DAY }.maxOrNull()
            if ((newest == null || at > newest + 60) && now - before > (if (nearest(at) == null) 300 else 60)) {
                files = files + repo.list(newest ?: (day - 360), 800); listed = listed + (day to now)
            }
        }
        return nearest(at)
    }

    private companion object { const val DAY = 86_400L }
}

/** The storm a tap is on: the one whose outline holds it, or else the nearest middle within [km]. */
fun stormAt(storms: List<StormTrack>, lat: Double, lon: Double, km: Double = 8.0): StormTrack? =
    storms.firstOrNull { it.contains(lat, lon) } ?: storms.minByOrNull { distanceKm(lat, lon, it.lat, it.lon) }?.takeIf { distanceKm(lat, lon, it.lat, it.lon) <= km }

/** How the two lines of [stormReadout] begin (its summary, [shortReadout], knows them by it). */
internal const val STORM = "ProbSevere storm: "
internal const val STORM_SHEAR = "shear 0-2 km "

/**
 * A storm's ProbSevere numbers as the tap read-out shows them: the four chances, then the shear (x10^-3 /s, as the rotation products show it), hail size and
 * strongest echo, and the closest working radar ([site], [km]) to look at its velocity.
 */
fun stormReadout(s: StormTrack, site: RadarSite?, km: Double?): String {
    fun pct(v: Int?) = v?.let { "$it%" } ?: "?"
    fun shear(v: Double?) = v?.let { ((it * 1000 * 10).toLong() / 10.0).toString() } ?: "?"
    val first = "${STORM}Tor ${pct(s.probTor)} · Hail ${pct(s.probHail)} · Wind ${pct(s.probWind)} · any ${pct(s.probSevere)}"
    val second = listOfNotNull(
        "$STORM_SHEAR${shear(s.lowShear)}, 3-6 km ${shear(s.midShear)} (x10⁻³ /s)",
        s.meshInches?.takeIf { it > 0.0 }?.let { "hail ${((it * 100).toLong() / 100.0)} in" },
        s.maxDbz?.let { "${it.toInt()} dBZ" },
        site?.let { "open ${it.id}" + (km?.let { k -> " (${k.toInt()} km)" } ?: "") },
    ).joinToString(" · ")
    return "$first\n$second"
}
