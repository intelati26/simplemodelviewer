package simplemodelview

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The AIFS fields the GFS page offers. The names start as the contour rules expect (z500, z850, pmsl), so lines are drawn as for the other models. */
object AifsCatalog {
    private fun height(level: Int, low: Double, high: Double) = GfsProduct("z${level}_aifs", "$level mb Height (AIFS)", GfsCatalog.SURFACE,
        Style(Kind.Blended, Palettes.rainbow(low, high), units = "m", digits = 0), FloatMap { it }, GfsMessage("geopotential_height_${level}hpa", ""))

    private fun temperature(id: String, title: String, variable: String, style: Style, convert: FloatMap = FloatMap { it }) =
        GfsProduct(id, title, GfsCatalog.SURFACE, style, convert, GfsMessage(variable, ""))

    private val celsius = Style(Kind.Blended, Palettes.temperature(false), units = "C", digits = 0)
    private val toF = FloatMap { it * 1.8f + 32f }

    /** The GFS page's own style for the same field, so the two models read alike. */
    private fun likeGfs(id: String) = GfsCatalog.surface.first { it.id == id }.style

    /** A rate in mm/s, averaged over the six hours before the hour, as inches. */
    private val inchesIn6h = FloatMap { it * 21600f / 25.4f }

    /** [GfsMessage.variable] is the store's array name; a level of [TOTAL] adds up every step from the run's start. */
    val products: List<GfsProduct> = listOf(
        height(500, 4920.0, 5940.0),
        height(850, 1100.0, 1650.0),
        height(925, 450.0, 950.0),
        temperature("t850_aifs", "850 mb Temperature (AIFS)", "temperature_850hpa", celsius),
        temperature("t925_aifs", "925 mb Temperature (AIFS)", "temperature_925hpa", celsius),
        GfsProduct("pmsl_aifs", "Mean Sea-Level Pressure (AIFS)", GfsCatalog.SURFACE, Style(Kind.Blended, Palettes.rainbow(985.0, 1035.0), units = "hPa", digits = 0), FloatMap { it / 100f }, GfsMessage("pressure_reduced_to_mean_sea_level", "")),
        temperature("t2m_aifs", "2-m Temperature (AIFS)", "temperature_2m", likeGfs("t2m_gfs"), toF),
        temperature("td2m_aifs", "2-m Dewpoint (AIFS)", "dew_point_temperature_2m", likeGfs("td2m_gfs"), toF),
        GfsProduct("apcp6_aifs", "Precipitation, last 6 h (AIFS)", GfsCatalog.SURFACE, likeGfs("apcp6_gfs"), inchesIn6h, GfsMessage("precipitation_surface", "")),
        GfsProduct("apcptot_aifs", "Precipitation, total since the run began (AIFS)", GfsCatalog.SURFACE, likeGfs("apcptot_gfs"), inchesIn6h, GfsMessage("precipitation_surface", TOTAL)),
    )

    const val TOTAL = "total"

    /** The sum of the steps of [planes] up to and including [upTo]; the first (hour 0) has no rain before it. A hole in any later step leaves the cell empty. */
    fun total(planes: List<FloatArray>, upTo: Int): FloatArray {
        val sum = FloatArray(planes[0].size)
        for (t in 1..upTo) for (i in sum.indices) sum[i] += planes[t][i]
        return sum
    }

    const val DEFAULT = "z500_aifs"
    const val CREDIT = "ECMWF AIFS via dynamical.org (CC BY 4.0)"
    const val CREDIT_OPEN = "ECMWF AIFS open data (CC BY 4.0)"
}

/**
 * The fields above the surface, which dynamical's copy does not have, from ECMWF's own open data (CC BY 4.0): one GRIB2 file a forecast hour, on the GFS's 0.25 degree
 * grid, with a `.index` of JSON lines that gives each message's bytes. Asked for by the GFS page's names, so its heights-and-winds drawing takes them as they are.
 */
object AifsOpenData {
    /** The same files at three places: Google's copy (every day since 2023), Amazon's (its bucket turns everyone away when it is busy), then ECMWF's own portal. */
    val bases = listOf("https://storage.googleapis.com/ecmwf-open-data", "https://ecmwf-forecasts.s3.eu-central-1.amazonaws.com", "https://data.ecmwf.int/forecasts")

    fun path(runEpoch: Long, lead: Int): String {
        val c = civilFromEpoch(runEpoch)
        fun two(n: Int) = n.toString().padStart(2, '0')
        val day = c[0].toString() + two(c[1]) + two(c[2])
        return "$day/${two(c[3])}z/aifs-single/0p25/oper/$day${two(c[3])}0000-${lead}h-oper-fc"
    }

    /** The store's name (parameter, level) of a GFS message, or null when AIFS has no such field. */
    fun name(message: GfsMessage): Pair<String, String?>? {
        if (message.level == "2 m above ground") return when (message.variable) { "TMP" -> "2t" to null; "DPT" -> "2d" to null; else -> null }
        val level = message.level.removeSuffix(" mb").takeIf { message.level.endsWith(" mb") } ?: return null
        val param = when (message.variable) { "HGT" -> "gh"; "UGRD" -> "u"; "VGRD" -> "v"; "TMP" -> "t"; else -> return null }
        return if (level.toInt() in levels) param to level else null
    }

    val levels = setOf(50, 100, 150, 200, 250, 300, 400, 500, 600, 700, 850, 925, 1000)

    /** Whether the heights and winds of [level] (or the three-level stack) with [colorKey] in color can be made from what AIFS has. */
    fun has(level: Int, colorKey: String): Boolean =
        (level == WindProducts.STACK || level in levels) && (colorKey == "speed" || colorKey == "t2m" || colorKey == "tlev" || colorKey == "td2m")

    /** (first byte, length) of [message] in the file whose index is [index]. */
    fun find(index: String, message: GfsMessage): Pair<Long, Long>? {
        val (param, level) = name(message) ?: return null
        fun field(line: String, key: String) = Regex("\"$key\": ?\"?([^\",}]+)").find(line)?.groupValues?.get(1)
        val line = index.lineSequence().firstOrNull { field(it, "param") == param && field(it, "levelist") == level } ?: return null
        return (field(line, "_offset")?.toLongOrNull() ?: return null) to (field(line, "_length")?.toLongOrNull() ?: return null)
    }
}

/** AIFS runs and fields in the shapes the GFS page uses. */
class AifsSource(
    private val http: Http, private val core: Core, private val kept: GribStore = MemoryGribStore(),
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val indexes = SyncCache<String, String>(16, accessOrder = true)
    private val downloads = Semaphore(4)
    private val failedAt = SyncCache<String, TimeMark>(8)       // the servers that did not answer, and when

    /** The servers to ask, those that failed in the last [REST] after the others: each field would otherwise wait for the same refusals again. */
    private suspend fun servers(): List<String> {
        val (resting, ready) = AifsOpenData.bases.partition { base -> failedAt.get(base)?.let { it.elapsedNow() < REST } == true }
        return ready + resting
    }

    private suspend fun answered(base: String, status: Int) { if (SharedHttp.mayPass(status)) failedAt.put(base, clock.markNow()) }

    /** The fields of [wanted] at the time of [file], whole, on the model's global grid and in GRIB's own units (K, m/s, m): keys "VARIABLE:level". */
    suspend fun messages(file: NbmFile, wanted: List<GfsMessage>, status: (String) -> Unit = {}): Map<String, GridField> {
        val path = AifsOpenData.path(file.run, file.leadHours)
        val out = HashMap<String, GridField>()
        val messages = HashMap<GfsMessage, ByteArray>()
        for (m in wanted) reading { kept.get("aifs:$path", m.key) }?.let { messages[m] = it }
        val missing = wanted.distinct().filter { it !in messages }
        // the first one brings the hour's index with it; the rest come a few at a time (a stack of winds is eight fields)
        suspend fun fetch(m: GfsMessage) = m to download(path, m, status)
        val got = listOfNotNull(missing.firstOrNull()?.let { fetch(it) }) + coroutineScope { missing.drop(1).map { m -> async { downloads.withPermit { fetch(m) } } }.awaitAll() }
        for ((m, bytes) in got) { messages[m] = bytes; reading { kept.put("aifs:$path", m.key, bytes) } }
        for (m in wanted) {
            val bytes = messages.getValue(m)
            out[m.key] = decoding { try { core.decodeGrib(bytes) } catch (e: Exception) { throw RefsException("could not decode the AIFS message: ${e.message}") } }
        }
        status("Source: " + AifsCatalog.CREDIT_OPEN)
        return out
    }

    private suspend fun download(path: String, message: GfsMessage, status: (String) -> Unit): ByteArray {
        if (AifsOpenData.name(message) == null) throw RefsException("AIFS has no ${message.variable} at ${message.level}")
        var last = "not there"
        for (base in servers()) {
            val index = indexes.get("$base/$path") ?: run {
                val r = http.get("$base/$path.index")
                answered(base, r.status)
                if (r.status != 200) { last = "HTTP ${r.status}"; null } else r.body.decodeToString().also { indexes.put("$base/$path", it) }
            } ?: continue
            val (first, length) = AifsOpenData.find(index, message) ?: throw RefsException("that hour has no ${message.variable} at ${message.level}")
            status("Downloading ${length / 1000} kB of ${message.variable}\u2026")
            val part = http.getRange("$base/$path.grib2", first, first + length - 1)
            if (part.status == 206 && part.body.size.toLong() == length) return part.body
            answered(base, part.status)
            last = "HTTP ${part.status}"
        }
        throw RefsException("AIFS's ${message.variable} could not be downloaded ($last)")
    }

    private val store = AifsZarr(http, core::inflate)
    private val gate = Mutex()
    private val boxes = LinkedHashMap<String, AifsZarr.Box>()          // the last two variables / areas read, with every lead

    suspend fun cycles(count: Int = 8): List<NbmCycle> = gate.withLock {
        store.refresh()
        store.wholeRuns(count).map { epoch ->
            val c = civilFromEpoch(epoch)
            NbmCycle(c[0], c[1], c[2], c[3], VERSION)
        }
    }

    suspend fun frames(cycle: NbmCycle, fieldId: String): List<NbmFile> = gate.withLock {
        store.leadHours().map { lead -> NbmFile("aifs/${cycle.epoch}/$lead", cycle.epoch, cycle.epoch + lead * 3600L, null, 0L, field = fieldId, bucketUrl = BUCKET) }
    }

    /** [product] at the time of [file] over [region] (west, south, east, north), in the units its style shows. */
    suspend fun field(file: NbmFile, product: GfsProduct, region: DoubleArray, status: (String) -> Unit = {}): GfsGlobal = gate.withLock {
        val variable = product.message?.variable ?: throw RefsException("not an AIFS field")
        val key = "$variable|${file.run}|${region.joinToString(",")}"
        val box = boxes.remove(key) ?: run {
            status("Downloading AIFS (every forecast hour of the area)\u2026")
            val index = store.runs().indexOfFirst { it == file.run }
            if (index < 0) throw RefsException("that AIFS run is no longer listed")
            while (boxes.size >= 2) boxes.remove(boxes.keys.first())
            store.box(variable, index, region[0], region[1], region[2], region[3])
        }
        boxes[key] = box
        status("Source: " + AifsCatalog.CREDIT)
        val lead = box.leadHours.indexOf(file.leadHours)
        if (lead < 0) throw RefsException("AIFS has no hour ${file.leadHours}")
        val plane = if (product.message?.level == AifsCatalog.TOTAL) AifsCatalog.total(box.planes, lead) else box.planes[lead]
        GfsGlobal(core.defineLatLonGrid(box.columns, box.rows, box.southLat, box.westLon, box.step, box.step), FloatArray(plane.size) { product.convert(plane[it]) })
    }

    companion object {
        const val VERSION = "aifs"
        const val BUCKET = "aifs:"
        /** How long a server that failed is asked last. */
        val REST = 5.minutes
        fun owns(file: NbmFile) = file.bucketUrl == BUCKET
    }
}
