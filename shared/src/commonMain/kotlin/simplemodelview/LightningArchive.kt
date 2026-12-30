package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * LightningCast of past dates, from the map server of CIMSS, the only place that keeps them: the outlines of every 5-minute GOES-East scan of about the last 100 days.
 * The placefile ([LightningCast]) has the last hour only.
 */
object LightningArchive {
    private const val BASE = "https://re-lcast.ssec.wisc.edu/api"
    private const val PRODUCT = "PLTGGOESEastRadC"

    /** A scan older than this against the map's time is not that time's. */
    const val REACH = 15 * 60L

    /** The times of the scans it has. */
    const val TIMES_URL = "$BASE/times?products=$PRODUCT"

    /** "20261225_180117", as the server names a scan of [start]. */
    fun stamp(start: Long): String {
        val c = civilFromEpoch(start)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "${c[0]}${two(c[1])}${two(c[2])}_${two(c[3])}${two(c[4])}${two((start % 60).toInt())}"
    }

    /** The outlines of the scan of [start]. (With a dot for the underline the server gives the newest scan whatever the date, so [parse] checks what came.) */
    fun shapesUrl(start: Long) = "$BASE/shapes?products=${PRODUCT}_${stamp(start)}"

    /** The scan times of a [TIMES_URL] answer ("20260921.101617"), oldest first. */
    fun parseTimes(text: String): List<Long> =
        (Json.parseToJsonElement(text).jsonObject[PRODUCT] as? JsonArray).orEmpty().mapNotNull { e ->
            val t = e.jsonPrimitive.contentOrNull?.filter { it.isDigit() } ?: return@mapNotNull null
            if (t.length != 14) return@mapNotNull null
            fun n(from: Int, to: Int) = t.substring(from, to).toInt()
            epochOf(n(0, 4), n(4, 6), n(6, 8), n(8, 10), n(10, 12), n(12, 14))
        }.sorted()

    /** The scan that belongs to a map of the time [at]: the newest that had begun, when it is recent enough; null in a gap and before the first. */
    fun scanFor(times: List<Long>, at: Long): Long? {
        val i = times.binarySearch(at).let { if (it >= 0) it else -it - 2 }
        return times.getOrNull(i)?.takeIf { at - it <= REACH }
    }

    /** The placefile's colors, for when it has not been read ([parse] takes its own when it has). */
    val colors = mapOf(10 to 0x50C986, 30 to 0xFFFF51, 50 to 0xFFA500, 70 to 0xFF5050, 90 to 0xFF00FF)

    /** The scan of [start] from a [shapesUrl] answer; an error when the answer is another scan's. */
    fun parse(text: String, start: Long, colors: Map<Int, Int> = this.colors): LightningFrame {
        val asked = stamp(start)
        val contours = ArrayList<LightningContour>()
        for (f in Json.parseToJsonElement(text).jsonObject["features"]?.jsonArray.orEmpty()) {
            val props = f.jsonObject["properties"]?.jsonObject ?: continue
            fun word(key: String) = props[key]?.jsonPrimitive?.contentOrNull
            if ("${word("RE_PRODUCT_DATE")}_${word("RE_PRODUCT_TIME")}" != asked) throw RefsException("the LightningCast archive answered with another time")
            val percent = word("PROBABILITY")?.toIntOrNull() ?: continue
            val shape = f.jsonObject["geometry"] as? JsonObject ?: continue
            for (line in lines(shape["coordinates"] as? JsonArray ?: continue)) {
                if (line.size >= 4) contours += LightningContour(percent, colors[percent] ?: this.colors[percent] ?: 0xFFFFFF, line)
            }
        }
        return LightningFrame(start, contours)
    }

    /** Every line of a geometry, however deep (a line, the rings of a polygon, several of either), as lat0, lon0, lat1, lon1, ... */
    private fun lines(a: JsonArray): List<DoubleArray> {
        val first = (a.firstOrNull() as? JsonArray) ?: return emptyList()
        if (first.firstOrNull() is JsonArray) return a.flatMap { lines(it.jsonArray) }
        val out = DoubleArray(a.size * 2)
        for ((i, p) in a.withIndex()) {
            out[2 * i] = p.jsonArray[1].jsonPrimitive.doubleOrNull ?: return emptyList()
            out[2 * i + 1] = p.jsonArray[0].jsonPrimitive.doubleOrNull ?: return emptyList()
        }
        return listOf(out)
    }
}

/** Reads [LightningArchive] over [http]. */
class LightningArchiveRepository(private val http: Http) {
    suspend fun times(): List<Long> {
        val r = http.get(LightningArchive.TIMES_URL)
        if (r.status != 200) throw RefsException("the LightningCast archive could not be read (HTTP ${r.status})")
        return reading { LightningArchive.parseTimes(r.body.decodeToString()) }.also { if (it.isEmpty()) throw RefsException("the LightningCast archive lists no scans") }
    }

    suspend fun scan(start: Long, colors: Map<Int, Int>): LightningFrame {
        val r = http.get(LightningArchive.shapesUrl(start))
        if (r.status != 200) throw RefsException("the LightningCast archive could not be read (HTTP ${r.status})")
        return reading { LightningArchive.parse(r.body.decodeToString(), start, colors) }
    }
}
