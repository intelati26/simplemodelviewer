package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/** One storm object: its middle and how it moves, in meters a second toward the east and toward the north. */
class StormTrack(val lat: Double, val lon: Double, val east: Double, val north: Double) {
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
private const val STORM_SLOWEST = 2.0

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
            val ring = f["geometry"]!!.jsonObject["coordinates"]!!.jsonArray[0].jsonArray.map { it.jsonArray }
            val points = if (ring.size > 1 && ring.first() == ring.last()) ring.dropLast(1) else ring        // (the closing point would count twice)
            val lon = points.sumOf { (it[0] as JsonPrimitive).content.toDouble() } / points.size
            val lat = points.sumOf { (it[1] as JsonPrimitive).content.toDouble() } / points.size
            val east = number("MOTION_EAST") ?: return@mapNotNull null
            val south = number("MOTION_SOUTH") ?: return@mapNotNull null
            StormTrack(lat, lon, east, -south).takeIf { it.speed >= STORM_SLOWEST && points.isNotEmpty() }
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

/** Reads NOAA's ProbSevere JSON over [http]. */
class StormMotionRepository(private val http: Http) {
    private val base = "https://mrms.ncep.noaa.gov/ProbSevere/PROBSEVERE/"

    suspend fun list(): Map<Long, String> = stormFiles(read(base))

    suspend fun load(name: String): List<StormTrack> = parseStormTracks(read(base + name))

    private suspend fun read(url: String): String {
        val result = http.get(url)
        if (result.status != 200) throw RefsException("storm motion could not be read (HTTP ${result.status})")
        return result.body.decodeToString()
    }
}
