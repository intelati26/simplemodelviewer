package simplemodelview

import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit

/**
 * NOAA's Global Forecast System as the public AWS bucket `noaa-gfs-bdp-pds` has it: a run every six hours, one GRIB2 file per forecast hour
 * (`gfs.<yyyyMMdd>/<HH>/atmos/gfs.t<HH>z.pgrb2.0p25.f<FFF>`, 0.25 degrees, about 500 MB each) with a text index of the messages' byte ranges, so only the
 * few fields wanted are downloaded (0.5 to 0.8 MB each). Hourly to 120 h, then every 3 h to 384 h (16 days). The page is about the upper air.
 */
object GfsBucket {
    const val URL = "https://noaa-gfs-bdp-pds.s3.amazonaws.com"

    /** The marker in [NbmCycle.version] of a GFS run (its frames are [NbmFile]s of the same kind, so the loop code is shared). */
    const val VERSION = "gfs"
}

/** The name of a message in the index: variable, level text and the field's own conversion into the units shown. */
class GfsMessage(
    val variable: String, val level: String,
    /** Tells apart messages of one variable and level that differ only in their time text ("18-24 hour acc fcst" and "0-1 day acc fcst"): part of [key]. */
    val tag: String = "",
    /** The index's time text for a file [lead] hours after the run, when it is not "N hour fcst" (an accumulation: "18-24 hour acc fcst"). */
    val time: ((Int) -> String)? = null,
) {
    /** The name the message is kept and looked up under. */
    val key: String get() = "$variable:$level" + if (tag.isEmpty()) "" else "|$tag"
}

/** What a GFS product needs and how it is drawn: the messages (in this order: first is the color, or for a wind product height, u, v then the color). */
/**
 * A conversion of one number to another (kelvin to Fahrenheit, m/s to knots). Not a `(Float) -> Float`: that is generic, so every call boxes its argument and its
 * result, and a million-cell field is converted a few million times a frame; this one takes and gives a plain float.
 */
fun interface FloatMap { operator fun invoke(v: Float): Float }

class GfsProduct(
    val id: String, val title: String, val group: String, val style: Style, val convert: FloatMap = FloatMap { it }, val message: GfsMessage?,
    /** A product made of several messages (the flags of the precipitation type): their planes on the grid asked for, in this order, are made into one by [combine]. */
    val messages: List<GfsMessage> = emptyList(), val combine: ((List<FloatArray>) -> FloatArray)? = null,
    /** The hourly models (HRRR, RRFS): the messages are in the run's pressure-level file, not the surface one. */
    val pressureFile: Boolean = false,
) {
    /** Every message the product needs. */
    val wanted: List<GfsMessage> get() = if (combine != null) messages else listOfNotNull(message)
}

/**
 * The precipitation type of the GFS: four yes / no flags (rain, freezing rain, ice pellets, snow) made into one field of codes 1 to 4 (0, none, is left out). Each flag is
 * reprojected on its own (a fraction between cells), and the code is the type with the most: rain and snow both about equal is a mix, drawn as sleet.
 */
object PrecipType {
    val style = Style(
        Kind.Categorical,
        listOf(Stop(1.0, 0x2E9E2E), Stop(2.0, 0xE91E8C), Stop(3.0, 0xFF9800), Stop(4.0, 0x2196F3)),
        labels = listOf("Rain", "Freezing rain", "Sleet / mix", "Snow"),
        digits = 0,
    )

    fun combine(planes: List<FloatArray>): FloatArray {
        val rain = planes[0]; val frzr = planes[1]; val sleet = planes[2]; val snow = planes[3]
        return FloatArray(rain.size) { i ->
            val r = rain[i]; val f = frzr[i]; val s = sleet[i]; val n = snow[i]
            if (r.isNaN() && f.isNaN() && s.isNaN() && n.isNaN()) return@FloatArray Float.NaN
            fun v(x: Float) = if (x.isNaN()) 0f else x
            val rr = v(r); val ff = v(f); val ss = v(s); val nn = v(n)
            val best = maxOf(rr, ff, ss, nn)
            when {
                best < 0.3f -> 0f
                ff >= 0.3f && ff >= best - 0.1f -> 2f
                ss >= 0.3f && ss >= best - 0.1f -> 3f
                rr >= 0.3f && nn >= 0.3f -> 3f          // rain and snow about alike: a mix
                nn >= rr -> 4f
                else -> 1f
            }
        }
    }
}

object GfsCatalog {
    const val HEIGHTS_AND_WINDS = "Heights and winds"
    const val SURFACE = "Surface"

    private fun kelvinToF(k: Float) = (k - 273.15f) * 1.8f + 32f
    private fun kelvinToC(k: Float) = k - 273.15f
    const val MS_TO_KNOTS = 1.9438445f

    /** The levels of the heights and winds: the stratosphere (10 to 50 mb, where the polar vortex is) and the troposphere, from the top down. */
    val levels = WindProducts.levels

    /** The message behind a color of a level ([WindProducts.colors]); null for the wind speed, which is made from the u and v messages. */
    fun colorMessage(level: Int, colorKey: String): GfsMessage? = when (colorKey) {
        "t2m" -> GfsMessage("TMP", "2 m above ground")
        "tlev" -> GfsMessage("TMP", "$level mb")
        "td2m" -> GfsMessage("DPT", "2 m above ground")
        "rh2m" -> GfsMessage("RH", "2 m above ground")
        "rhlev" -> GfsMessage("RH", "$level mb")
        "absv" -> GfsMessage("ABSV", "$level mb")
        else -> null
    }

    /** How a color's numbers become what the style shows (temperatures in F or C, humidity as it is). */
    fun colorConvert(colorKey: String): FloatMap = when (colorKey) {
        "t2m", "td2m" -> FloatMap { kelvinToF(it) }
        "tlev" -> FloatMap { kelvinToC(it) }
        "absv" -> FloatMap { it * 1e5f }          // 1/s to 10^-5 /s
        else -> FloatMap { it }
    }

    fun colorStyle(colorKey: String, level: Int? = null): Style = when (colorKey) {
        // the air up high is far colder than the palette of the lower levels covers: its own range
        "tlev" -> if (level != null && level <= 300) Style(Kind.Blended, Palettes.rainbow(-90.0, -20.0), units = "C", digits = 0) else Style(Kind.Blended, Palettes.temperature(false), units = "C", digits = 0)
        "t2m" -> siteStyle("t2m_mean", Style(Kind.Blended, Palettes.temperature(true), units = "F", digits = 0))
        "td2m" -> siteStyle("td2m_mean", Style(Kind.Blended, Palettes.temperature(true), units = "F", digits = 0))      // the dewpoint in the REFS viewer's own colors, so the two pages read alike
        "rh2m", "rhlev" -> Style(Kind.Banded, Palettes.relativeHumidity, units = "%", digits = 0)
        // the spin of the air: the strong values (a trough, a shortwave, a jet streak) in yellow through orange and red to magenta and purple, the rest left clear
        "absv" -> Style(Kind.Banded, listOf(Stop(14.0, 0xFFF176), Stop(18.0, 0xFFC107), Stop(22.0, 0xFF7043), Stop(26.0, 0xE53935), Stop(31.0, 0xD81B60), Stop(37.0, 0x8E24AA), Stop(45.0, 0x4A148C)), hideBelow = 14.0, units = "10-5 /s", digits = 0, top = 55.0)
        else -> Style(Kind.Banded, Palettes.upperWind, hideBelow = 10.0, units = "kt", digits = 0)
    }

    /** The virtual wind-product id of a level and color (the REFS page's [WindProducts] ids, so the same renderer draws them), or null for an unknown color. */
    fun windId(level: Int, colorKey: String): String? = WindProducts.colors.firstOrNull { it.key == colorKey }?.let { WindProducts.id(level, it) }

    /** The surface fields (single messages) with their conversions. */
    val surface: List<GfsProduct> = listOf(
        GfsProduct("t2m_gfs", "2-m Temperature", SURFACE, siteStyle("t2m_mean", Style(Kind.Blended, Palettes.temperature(true), units = "F", digits = 0)), FloatMap { kelvinToF(it) }, GfsMessage("TMP", "2 m above ground")),
        GfsProduct("td2m_gfs", "2-m Dewpoint", SURFACE, siteStyle("td2m_mean", Style(Kind.Blended, Palettes.temperature(true), units = "F", digits = 0)), FloatMap { kelvinToF(it) }, GfsMessage("DPT", "2 m above ground")),
        GfsProduct("pmsl_gfs", "Mean Sea-Level Pressure", SURFACE, Style(Kind.Blended, Palettes.rainbow(985.0, 1035.0), units = "hPa", digits = 0), { it / 100f }, GfsMessage("PRMSL", "mean sea level")),
        GfsProduct("pwat_gfs", "Precipitable Water", SURFACE, siteStyle("pwat_mean", Style(Kind.Banded, Palettes.precipitableWater, hideBelow = 0.0, units = "in", digits = 2)), { it / 25.4f }, GfsMessage("PWAT", "entire atmosphere (considered as a single layer)")),
        // accumulations: a file holds the amount since the last 6-hour mark (1 to 6 hours) and the total since the run began, under their own time texts; the page's
        // "last 6 h" is worked out from them (GfsRepository.precipitationLast6)
        GfsProduct("apcp6_gfs", "Precipitation, last 6 h", SURFACE, Style(Kind.Banded, Palettes.qpf, hideBelow = 0.01, units = "in", digits = 2), { it / 25.4f },
            GfsMessage("APCP", "surface", "bucket") { lead -> "${lead - (if (lead % 6 == 0) 6 else lead % 6)}-$lead hour acc fcst" }),
        GfsProduct("apcptot_gfs", "Precipitation, total since the run began", SURFACE, Style(Kind.Banded, Palettes.qpf, hideBelow = 0.01, units = "in", digits = 2), { it / 25.4f },
            GfsMessage("APCP", "surface", "total") { lead -> if (lead > 0 && lead % 24 == 0) "0-${lead / 24} day acc fcst" else "0-$lead hour acc fcst" }),
        GfsProduct("snod_gfs", "Snow depth", SURFACE, snowSiteStyle("snow_12h_acc_mean", Style(Kind.Banded, Palettes.snow, hideBelow = 0.1, units = "in", digits = 1)), { it / 0.0254f }, GfsMessage("SNOD", "surface")),
        GfsProduct("weasd_gfs", "Snow water equivalent (of the snow on the ground)", SURFACE, Style(Kind.Banded, Palettes.qpf, hideBelow = 0.01, units = "in", digits = 2), { it / 25.4f }, GfsMessage("WEASD", "surface")),
        GfsProduct("cpofp_gfs", "Frozen share of the precipitation", SURFACE, Style(Kind.Banded, Palettes.probability, hideBelow = 10.0, units = "%", digits = 0), { it }, GfsMessage("CPOFP", "surface")),
        GfsProduct("cape_gfs", "Surface-Based CAPE", SURFACE, siteStyle("sbcape_mean", Style(Kind.Banded, Palettes.cape, hideBelow = 100.0, units = "J/kg", digits = 0)), { it }, GfsMessage("CAPE", "surface")),
        GfsProduct("mlcape_gfs", "Mixed-Layer CAPE (lowest 180 mb)", SURFACE, siteStyle("sbcape_mean", Style(Kind.Banded, Palettes.cape, hideBelow = 100.0, units = "J/kg", digits = 0)), { it }, GfsMessage("CAPE", "180-0 mb above ground")),
        GfsProduct("mucape_gfs", "Most-Unstable CAPE (lowest 255 mb)", SURFACE, siteStyle("mucape_mean", Style(Kind.Banded, Palettes.cape, hideBelow = 100.0, units = "J/kg", digits = 0)), { it }, GfsMessage("CAPE", "255-0 mb above ground")),
        // CIN is stored negative (the energy that has to be overcome): shown as the amount, the stronger the darker
        GfsProduct("cin_gfs", "Surface-Based CIN", SURFACE, Style(Kind.Banded, Palettes.cin, hideBelow = 25.0, units = "J/kg", digits = 0), FloatMap { -it }, GfsMessage("CIN", "surface")),
        GfsProduct("mlcin_gfs", "Mixed-Layer CIN (lowest 180 mb)", SURFACE, Style(Kind.Banded, Palettes.cin, hideBelow = 25.0, units = "J/kg", digits = 0), FloatMap { -it }, GfsMessage("CIN", "180-0 mb above ground")),
        GfsProduct("mucin_gfs", "Most-Unstable CIN (lowest 255 mb)", SURFACE, Style(Kind.Banded, Palettes.cin, hideBelow = 25.0, units = "J/kg", digits = 0), FloatMap { -it }, GfsMessage("CIN", "255-0 mb above ground")),
        // the model's own radar picture: the reflectivity its rain and snow would give
        GfsProduct("refc_gfs", "Composite Reflectivity (simulated)", SURFACE, Style(Kind.Banded, Palettes.reflectivity, hideBelow = 10.0, units = "dBZ", digits = 0), { it }, GfsMessage("REFC", "entire atmosphere")),
        GfsProduct("refd1_gfs", "Reflectivity at 1 km (simulated)", SURFACE, Style(Kind.Banded, Palettes.reflectivity, hideBelow = 10.0, units = "dBZ", digits = 0), { it }, GfsMessage("REFD", "1000 m above ground")),
        GfsProduct("ptype_gfs", "Precipitation type", SURFACE, PrecipType.style, { it }, null,
            messages = listOf(GfsMessage("CRAIN", "surface"), GfsMessage("CFRZR", "surface"), GfsMessage("CICEP", "surface"), GfsMessage("CSNOW", "surface")), combine = PrecipType::combine),
    )

    fun surfaceById(id: String?) = surface.firstOrNull { it.id == id } ?: AifsCatalog.products.firstOrNull { it.id == id }
}

/** A run of the GFS: [NbmCycle] with the GFS marker (its folder is `gfs.<date>/<HH>/atmos/`). */
fun gfsCycle(year: Int, month: Int, day: Int, hour: Int) = NbmCycle(year, month, day, hour, GfsBucket.VERSION)

/** The frames of a run's listing (`...atmos/gfs.t12z.pgrb2.0p25.f` keys, indexes skipped), as [NbmFile]s of [fieldId]'s GRIB source, ordered by lead. */
fun parseGfsListing(xml: String, cycle: NbmCycle, fieldId: String): List<NbmFile> {
    val files = ArrayList<NbmFile>()
    var at = 0
    while (true) {
        val start = xml.indexOf("<Contents>", at)
        if (start < 0) break
        val end = xml.indexOf("</Contents>", start)
        if (end < 0) break
        val block = xml.substring(start, end)
        at = end
        val key = block.substringAfter("<Key>", "").substringBefore("</Key>")
        val name = key.substringAfterLast('/')
        if (!name.startsWith("gfs.t") || ".pgrb2.0p25.f" !in name || name.endsWith(".idx")) continue
        val lead = name.substringAfterLast(".f").toIntOrNull() ?: continue
        val uploaded = isoToEpoch(block.substringAfter("<LastModified>", "").substringBefore("</LastModified>"))
        val size = block.substringAfter("<Size>", "").substringBefore("</Size>").toLongOrNull() ?: 0L
        files += NbmFile(key, cycle.epoch, cycle.epoch + lead * 3600L, uploaded, size, grib = true, field = fieldId, bucketUrl = GfsBucket.URL)
    }
    return files.sortedBy { it.valid }
}

/** The byte range of a message by its names; the time text is "N hour fcst" ("anl" for the analysis, hour 0). */
fun findGfsMessage(index: List<GribIndexEntry>, message: GfsMessage, leadHours: Int): Pair<Long, Long?>? {
    val time = message.time?.invoke(leadHours) ?: if (leadHours == 0) "anl" else "$leadHours hour fcst"
    val at = index.indexOfFirst { it.variable == message.variable && it.level == message.level && it.time == time && it.extra.isEmpty() }
    if (at < 0) return null
    return index[at].offset to index.getOrNull(at + 1)?.offset?.let { it - 1 }
}

/**
 * East / north wind components turned into a Lambert grid's own axes (the barbs and the read-out of the wind products take them that way): at a cell on
 * [longitude] the grid's "up" is [WindProducts.CONVERGENCE] x (longitude + 97.5) degrees off north, for the REFS projection the sector grids are planned on.
 */
object GfsWinds {
    fun rotate(east: FloatArray, north: FloatArray, longitude: FloatArray): Pair<FloatArray, FloatArray> {
        val u = FloatArray(east.size)
        val v = FloatArray(east.size)
        for (i in east.indices) {
            val e = east[i]
            val n = north[i]
            if (e.isNaN() || n.isNaN()) { u[i] = Float.NaN; v[i] = Float.NaN; continue }
            val a = Math.toRadians(WindProducts.CONVERGENCE * (longitude[i] + 97.5))
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            u[i] = e * c - n * s
            v[i] = n * c + e * s
        }
        return u to v
    }
}

/** What the bucket's history allows. */
object GfsHistory {
    const val SINCE_ID = "apcpsince"   // the page's precipitation-since product (not a catalog entry: it is made of many fields)
    /** The first run with 0.25 degree files in the bucket's present layout (2021-03-23 00Z). */
    val FIRST_RUN: Long = epochOf(2021, 3, 23, 0, 0, 0)
    const val MAX_FRAMES = 200

    /** Hours between the runs that are used for a span of [spanSeconds]: every run (6 h) while it fits in [maxFrames], then 12 h, then whole days. */
    fun stepHours(spanSeconds: Long, maxFrames: Int = MAX_FRAMES): Int {
        val raw = ((spanSeconds / 3600L + maxFrames - 1) / maxFrames).toInt()
        return when { raw <= 6 -> 6; raw <= 12 -> 12; else -> (raw + 23) / 24 * 24 }
    }
}

const val MAX_PRECIPITATION_STEPS = 240   // 60 days of 6-hour runs

/** Loads GFS runs, frames and fields over [http] (messages by byte range, kept in [store]) and puts them on a sector's Lambert grid with [core]. */
class GfsRepository(private val http: Http, private val core: Core, private val store: GribStore = MemoryGribStore(24), private val time: kotlin.time.TimeSource = kotlin.time.TimeSource.Monotonic) {
    /** ECMWF's AIFS, offered on the same page; its "files" are told apart by their bucket and read here instead of as GRIB. */
    private val aifs = AifsSource(http, core, store)

    /** The runs within [hours] of now, newest first. */
    suspend fun listCycles(nowEpochSeconds: Long, hours: Int = 72, useAifs: Boolean = false): List<NbmCycle> {
        if (useAifs) return aifs.cycles()
        val found = ArrayList<NbmCycle>()
        val earliest = nowEpochSeconds - hours * 3600L
        var day = nowEpochSeconds - nowEpochSeconds % 86400L
        while (day + 86400L > earliest) {
            val c = civilFromEpoch(day)
            val prefix = "gfs.${c[0]}${c[1].toString().padStart(2, '0')}${c[2].toString().padStart(2, '0')}/"
            val result = http.get("${GfsBucket.URL}/?list-type=2&delimiter=/&prefix=$prefix")
            if (result.status == 200) {
                for (h in parseGribRunHours(result.body.decodeToString())) {
                    val cycle = gfsCycle(c[0], c[1], c[2], h)
                    if (cycle.epoch <= nowEpochSeconds + 300 && cycle.epoch >= earliest) found += cycle
                }
            } else if (result.status != 404) throw RefsException("could not list the GFS runs (HTTP ${result.status})")
            day -= 86400L
        }
        return found.sortedByDescending { it.epoch }
    }

    /** Every forecast hour of a run (a run still being written has fewer). The frames carry [fieldId] for the page's cache. */
    suspend fun listFrames(cycle: NbmCycle, fieldId: String): List<NbmFile> {
        if (cycle.version == AifsSource.VERSION) return aifs.frames(cycle, fieldId)
        val c = cycle
        val filePrefix = c.prefix + "gfs.t${c.hour.toString().padStart(2, '0')}z.pgrb2.0p25.f"
        val result = http.get("${GfsBucket.URL}/?list-type=2&max-keys=1000&prefix=$filePrefix")
        if (result.status != 200) throw RefsException("could not list the GFS files (HTTP ${result.status})")
        return parseGfsListing(result.body.decodeToString(), cycle, fieldId)
    }

    /**
     * The analysis (forecast hour 0) of the runs from [from] to [to] (epoch seconds), oldest first: what the atmosphere did, to play as a loop. The bucket holds
     * every run back to [GfsHistory.FIRST_RUN]. At most about [maxFrames] frames: a long span takes every second, third... run (see [GfsHistory.stepHours]).
     * One small listing per run (the f000 file only), a few at a time; a run that is not there (yet) is left out.
     */
    suspend fun listHistory(from: Long, to: Long, fieldId: String, maxFrames: Int = GfsHistory.MAX_FRAMES): List<NbmFile> {
        val step = GfsHistory.stepHours(to - from, maxFrames) * 3600L
        val times = ArrayList<Long>()
        var t = maxOf(from, GfsHistory.FIRST_RUN).let { (it + 6 * 3600L - 1) / (6 * 3600L) * (6 * 3600L) }
        while (t <= to) { times += t; t += step }
        val gate = kotlinx.coroutines.sync.Semaphore(8)
        return kotlinx.coroutines.coroutineScope {
            times.map { time ->
                async {
                    gate.withPermit {
                        val c = civilFromEpoch(time)
                        val cycle = gfsCycle(c[0], c[1], c[2], c[3])
                        val prefix = cycle.prefix + "gfs.t${cycle.hour.toString().padStart(2, '0')}z.pgrb2.0p25.f000"
                        val result = http.get("${GfsBucket.URL}/?list-type=2&max-keys=10&prefix=$prefix")
                        if (result.status == 404) null
                        else if (result.status != 200) throw RefsException("could not list the GFS files (HTTP ${result.status})")
                        else parseGfsListing(result.body.decodeToString(), cycle, fieldId).firstOrNull { it.leadHours == 0 }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** The file of a run (its start in epoch seconds) at forecast hour [lead], or null when the bucket has none. */
    suspend fun fileAt(runEpoch: Long, lead: Int, fieldId: String): NbmFile? {
        val c = civilFromEpoch(runEpoch)
        val cycle = gfsCycle(c[0], c[1], c[2], c[3])
        val prefix = cycle.prefix + "gfs.t${cycle.hour.toString().padStart(2, '0')}z.pgrb2.0p25.f${lead.toString().padStart(3, '0')}"
        val result = http.get("${GfsBucket.URL}/?list-type=2&max-keys=10&prefix=$prefix")
        if (result.status == 404) return null
        if (result.status != 200) throw RefsException("could not list the GFS files (HTTP ${result.status})")
        return parseGfsListing(result.body.decodeToString(), cycle, fieldId).firstOrNull { it.leadHours == lead }
    }

    /**
     * The precipitation of the 6 hours up to the time of [file], whatever its forecast hour. At a 6-hour mark the file's own amount is exactly that; between
     * marks it is the total since the run began less the total 6 hours earlier. In the run's first hours there are not 6 yet: the total so far. In the units
     * of the file (the product converts), on the grid [load] gives.
     */
    suspend fun precipitationLast6(file: NbmFile, fieldId: String, load: suspend (NbmFile, GfsProduct) -> FloatArray): FloatArray {
        val bucket = GfsCatalog.surfaceById("apcp6_gfs") ?: throw RefsException("no precipitation product")
        val total = GfsCatalog.surfaceById("apcptot_gfs") ?: throw RefsException("no precipitation product")
        val lead = file.leadHours
        if (lead >= 6 && lead % 6 == 0) return load(file, bucket)
        if (lead < 6) return load(file, total)
        val earlier = fileAt(file.run, lead - 6, fieldId) ?: throw RefsException("the run has no file 6 hours before this one")
        val now = load(file, total)
        val before = load(earlier, total)
        if (now.size != before.size) throw RefsException("the fields do not match")
        return FloatArray(now.size) { maxOf(0f, now[it] - before[it]) }          // (a missing value stays missing)
    }

    private var sinceCache: Triple<String, Long, FloatArray>? = null      // (key, up to, the 6-hour amounts added up to there)

    /**
     * The precipitation (inches) from [since] (epoch seconds, taken down to the run grid of 6 hours) to the time of [file]: the first six hours of every run
     * from [since] up to [file]'s run, added up (each run's start is the best guess of the weather to come, so they chain without a gap), and from that run's start
     * to [file]'s time the run's own total (or the difference of two totals when [since] is after the run began). [load] gives a field of a file on whatever
     * grid the page draws; [cacheKey] names that grid, so the next frame of a loop continues from the sum already made. At most [MAX_PRECIPITATION_STEPS] runs.
     */
    suspend fun precipitationSince(since: Long, file: NbmFile, fieldId: String, cacheKey: String, load: suspend (NbmFile, GfsProduct) -> FloatArray, progress: (Int, Int) -> Unit = { _, _ -> }): FloatArray {
        val bucket = GfsCatalog.surfaceById("apcp6_gfs") ?: throw RefsException("no precipitation product")
        val total = GfsCatalog.surfaceById("apcptot_gfs") ?: throw RefsException("no precipitation product")
        val sixHours = 6 * 3600L
        val start = maxOf(since, GfsHistory.FIRST_RUN) / sixHours * sixHours
        val run = file.run
        val end = file.valid
        if (end <= start) throw RefsException("choose a start before the time shown")
        var acc: FloatArray? = null
        fun add(values: FloatArray, sign: Float = 1f) {
            val a = acc ?: FloatArray(values.size).also { acc = it }
            if (a.size != values.size) throw RefsException("the fields do not match")
            for (i in a.indices) { val v = values[i]; if (!v.isNaN()) a[i] += sign * v }
        }
        if (start >= run) {
            if (file.leadHours > 0) add(load(file, total))
            if (start > run) {
                val first = fileAt(run, (start - run).toInt() / 3600, fieldId) ?: throw RefsException("the run has no file for the start time")
                add(load(first, total), -1f)
            }
            return acc?.let { a -> FloatArray(a.size) { maxOf(0f, a[it]) } } ?: throw RefsException("nothing falls between those times")
        }
        val steps = ((run - start) / sixHours).toInt()
        if (steps > MAX_PRECIPITATION_STEPS) throw RefsException("that is more than ${MAX_PRECIPITATION_STEPS / 4} days: choose a nearer start")
        var from = start
        sinceCache?.let { (key, upTo, sum) -> if (key == "$cacheKey|$start" && upTo in start..run && (upTo - start) % sixHours == 0L) { acc = sum.copyOf(); from = upTo } }
        val times = ArrayList<Long>()
        var t = from
        while (t < run) { times += t; t += sixHours }
        var done = ((from - start) / sixHours).toInt()
        for (chunk in times.chunked(3)) {
            val fields = kotlinx.coroutines.coroutineScope {
                chunk.map { time -> async { (fileAt(time, 6, fieldId))?.let { load(it, bucket) } } }.awaitAll()
            }
            reading { for (f in fields) if (f != null) add(f) }
            done += chunk.size
            progress(done, steps)
        }
        acc?.let { sinceCache = Triple("$cacheKey|$start", run, it.copyOf()) }
        if (end > run && file.leadHours > 0) add(load(file, total))
        return acc?.let { a -> FloatArray(a.size) { maxOf(0f, a[it]) } } ?: throw RefsException("no precipitation files for those times")
    }

    private val indexes = SyncCache<String, List<GribIndexEntry>>(8, accessOrder = true)

    private suspend fun index(file: NbmFile): List<GribIndexEntry> = indexes.get(file.url) ?: run {
        val result = http.get(file.url + ".idx")
        if (result.status != 200) throw RefsException("the GFS index could not be read (HTTP ${result.status})")
        reading { parseGribIndex(result.body.decodeToString()) }.also { indexes.put(file.url, it) }
    }

    /**
     * The messages of [wanted] in the file, by name: from the store, else downloaded (messages that touch are one request, see [coalesceRanges]) and kept.
     * Keys of the result are "VARIABLE:level".
     */
    private suspend fun messages(file: NbmFile, wanted: List<GfsMessage>, status: (String) -> Unit): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        val missing = ArrayList<Triple<String, Long, Long>>()
        val entries by lazy { kotlinx.coroutines.CompletableDeferred<List<GribIndexEntry>>() }
        var idx: List<GribIndexEntry>? = null
        for (m in wanted) {
            val name = m.key
            reading { store.get(file.url, name) }?.let { out[name] = it }
            if (name in out) continue
            if (idx == null) { status("Reading the GFS index…"); idx = index(file) }
            val (first, last) = findGfsMessage(idx, m, file.leadHours) ?: throw RefsException("that hour has no ${m.variable} at ${m.level}")
            missing += Triple(name, first, last ?: (file.size - 1))
        }
        if (missing.isEmpty()) return out
        val ranges = coalesceRanges(missing.map { it.second..it.third })
        status("Downloading ${ranges.sumOf { it.last - it.first + 1 } / 1000} kB\u2026")
        val parts = coroutineScope {
            ranges.map { range ->
                async {
                    val part = awsGate.withPermit { http.getRange(file.url, range.first, range.last) }
                    if (part.status != 200 && part.status != 206 || part.body.size.toLong() != range.last - range.first + 1) throw RefsException("the GFS data could not be downloaded (HTTP ${part.status})")
                    part.body
                }
            }.awaitAll()
        }
        reading {
            for ((range, body) in ranges.zip(parts)) for ((name, first, last) in missing) if (first >= range.first && last <= range.last) {
                val bytes = body.copyOfRange((first - range.first).toInt(), (last - range.first + 1).toInt())
                out[name] = bytes
                store.put(file.url, name, bytes)
            }
        }
        return out
    }

    /** The messages a wind product needs, in the order [loadWind] reads them: height, u, v, and the color field unless it is the speed. */
    fun windMessages(level: Int, colorKey: String): List<GfsMessage> =
        if (level == WindProducts.STACK) listOfNotNull(GfsMessage("HGT", "500 mb")) + WindProducts.stackLevels.flatMap { listOf(GfsMessage("UGRD", "$it mb"), GfsMessage("VGRD", "$it mb")) } + listOfNotNull(GfsCatalog.colorMessage(500, colorKey))
        else listOfNotNull(GfsMessage("HGT", "$level mb"), GfsMessage("UGRD", "$level mb"), GfsMessage("VGRD", "$level mb"), GfsCatalog.colorMessage(level, colorKey))

    private val SLOW_FAILURE = 2.seconds      // (a file that is not there is said at once: no reason to stop asking)
    private val NOMADS_REST = 2.minutes
    private val nomadsGate = kotlinx.coroutines.sync.Semaphore(2)     // NOMADS is asked politely: two requests at a time, a short rest after each

    /** While NOMADS is in trouble (its failures come after a wait) it is left alone, and the AWS copy is read at once: else every frame would wait it out first. */
    private var nomadsRestUntil: kotlin.time.TimeMark? = null

    /** The cropped file of [wanted] inside [region] (see [nomadsGfsUrl]): from the store, else asked of NOMADS and kept. Throws when NOMADS does not deliver. */
    private suspend fun cropDownload(file: NbmFile, wanted: List<GfsMessage>, region: DoubleArray, status: (String) -> Unit): ByteArray {
        val url = nomadsGfsUrl(file, wanted, region) ?: throw RefsException("the NOMADS filter does not know one of the fields")
        // the file as NOMADS sent it is kept as it is, with the other frames of the same run, box and fields in one subset file (a message per forecast hour)
        val run = civilFromEpoch(file.run)
        fun two(n: Int) = n.toString().padStart(2, '0')
        val source = "https://nomads.ncep.noaa.gov/gfs.${run[0]}${two(run[1])}${two(run[2])}/${two(run[3])}/atmos|box=${region.joinToString(",")}|" +
            wanted.joinToString(",") { "${it.variable}:${it.level}" }
        val name = file.key.substringAfterLast('/')
        reading { store.get(source, name) }?.let { return it }
        if (nomadsRestUntil?.hasPassedNow() == false) throw RefsException("not answering a moment ago")
        status("Asking NOMADS for the region\u2026")
        val result = nomadsGate.withPermit {
            val asked = time.markNow()
            http.get(url).also {
                if (it.status != 200 && asked.elapsedNow() > SLOW_FAILURE) nomadsRestUntil = time.markNow() + NOMADS_REST
                kotlinx.coroutines.delay(150)
            }
        }
        if (result.status != 200 || result.body.size < 100 || result.body[0] != 'G'.code.toByte()) throw RefsException("NOMADS did not return the data (HTTP ${result.status})")
        reading { store.put(source, name, result.body) }
        return result.body
    }

    /**
     * The decoded fields of [wanted] (keys "VARIABLE:level"), unconverted: cropped to [region] by NOMADS when a region is given, and from the AWS byte ranges when
     * that is not given or NOMADS does not deliver (the reason is passed to [status]).
     */
    private suspend fun fields(file: NbmFile, wanted: List<GfsMessage>, region: DoubleArray?, crop: Boolean, status: (String) -> Unit): Map<String, GridField> {
        if (AifsSource.owns(file)) return aifs.messages(file, wanted, status)
        if (region != null && crop) {
            try {
                val bytes = cropDownload(file, wanted, region, status)
                status("Source: NOMADS (cropped)")
                status("Decoding\u2026")
                val parts = splitGribMessages(bytes)
                val decoded = decodeAll(parts)
                return wanted.associate { m ->
                    val spec = gfsCropSpec(m)!!
                    val found = decoded.indices.filter { decoded[it].meta?.matches(spec) == true }
                    if (found.isEmpty()) throw RefsException("NOMADS sent no ${m.variable} at ${m.level}")
                    m.key to decoded[found[pickAccumulation(found.map { gribAccumulationHours(parts[it]) }, m.tag)]]
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                status("NOMADS: ${e.message}. Using AWS\u2026")
            }
        }
        // the second road: from AWS only the first part of each message, down to the sector's south edge (the grid is stored north to south)
        if (region != null) {
            try {
                val got = truncated(file, wanted, region, status)
                status(if (crop) "Source: AWS (to the sector's south edge; NOMADS did not answer)" else "Source: AWS (to the sector's south edge)")
                return got
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                status("AWS partial: ${e.message}. Whole fields\u2026")
            }
        }
        val bytes = messages(file, wanted, status)
        status(if (region != null) "Source: AWS (whole fields)" else "Source: AWS")
        status("Decoding\u2026")
        val decoded = decodeAll(wanted.map { bytes.getValue(it.key) })
        return wanted.mapIndexed { i, m -> m.key to decoded[i] }.toMap()
    }

    /** The messages decoded at the same time (the decoder is native and each message is its own job): a wind product of a level is three to eight of them. */
    private suspend fun decodeAll(messages: List<ByteArray>): List<GridField> =
        if (messages.size < 2) reading { messages.map { decodeRaw(it) } }
        else kotlinx.coroutines.coroutineScope { messages.map { m -> async(kotlinx.coroutines.Dispatchers.Default) { decodeRaw(m) } }.awaitAll() }

    private fun decodeRaw(bytes: ByteArray): GridField = try { core.decodeGrib(bytes) } catch (e: Exception) { throw RefsException("could not decode the GFS message: ${e.message}") }

    /** Downloads (and keeps) what a frame of a product needs, so a loop plays without waiting; a wind product when [product] is null. [cropOnly]: a small cropped file or nothing, never the larger AWS copy. */
    suspend fun prefetch(file: NbmFile, level: Int, colorKey: String, product: GfsProduct?, region: DoubleArray? = null, crop: Boolean = true, cropOnly: Boolean = false) {
        if (AifsSource.owns(file)) { if (product == null) aifs.messages(file, windMessages(level, colorKey)) else if (region != null) aifs.field(file, product, region) { }; return }
        val wanted = if (product != null) product.wanted else windMessages(level, colorKey)
        if (region != null && crop) {
            try { cropDownload(file, wanted, region) { }; return } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (cropOnly) return /* else AWS below */ }
        }
        if (region != null) {
            try { truncated(file, wanted, region) { }; return } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* whole fields below */ }
        }
        messages(file, wanted) { }
    }

    private val awsGate = kotlinx.coroutines.sync.Semaphore(6)     // small pieces: the wait for each is longer than its download

    /**
     * The fields of [wanted] from the first part of each AWS message only. The grid is stored north to south and the packing runs in that order, so the rows from
     * the pole down to the sector's south edge are the first bytes of the message: about 37 to 47 % of it for the sectors, not all. A first guess of how many bytes
     * is made from the message's size, checked by decoding (the core says how many values it got), and more is asked for until the rows are there; kept in the store.
     */
    private suspend fun truncated(file: NbmFile, wanted: List<GfsMessage>, region: DoubleArray, status: (String) -> Unit): Map<String, GridField> {
        val rows = GfsGrid.ROWS
        val rowsNeeded = minOf(rows, kotlin.math.ceil((90.0 - region[1]) / GfsGrid.DEGREES).toInt() + 2)
        val needValues = rowsNeeded * GfsGrid.COLUMNS
        val missing = ArrayList<GfsMessage>()
        val out = HashMap<String, GridField>()
        for (m in wanted) {
            val name = m.key
            // a whole message already kept is used as it is
            val had = reading {
                store.get(file.url, name)?.let { decodeRaw(it) }
                    ?: store.get(file.url, "$name|top")?.let { top -> try { core.decodeGribPrefix(top) } catch (e: Exception) { null } }?.takeIf { it.decodedValues >= needValues }
            }
            if (had != null) out[name] = had else missing += m
        }
        if (missing.isEmpty()) return out
        status("Reading the GFS index\u2026")
        val idx = index(file)
        status("Downloading ${missing.joinToString(", ") { it.variable }}\u2026")
        // every message is its own download and its own decoding, a few at a time
        val got = coroutineScope { missing.map { m -> async(kotlinx.coroutines.Dispatchers.Default) { firstRows(file, idx, m, rowsNeeded) } }.awaitAll() }
        reading {
            for ((m, part) in missing.zip(got)) {
                out[m.key] = part.field
                store.put(file.url, if (part.whole) m.key else "${m.key}|top", part.bytes)
            }
        }
        return out
    }

    private class FirstRows(val field: GridField, val bytes: ByteArray, val whole: Boolean)

    /** The first [rowsNeeded] rows of one message (see [truncated]). */
    private suspend fun firstRows(file: NbmFile, idx: List<GribIndexEntry>, m: GfsMessage, rowsNeeded: Int): FirstRows {
        val needValues = rowsNeeded * GfsGrid.COLUMNS
        val (first, last) = findGfsMessage(idx, m, file.leadHours) ?: throw RefsException("that hour has no ${m.variable} at ${m.level}")
        val total = (last ?: (file.size - 1)) - first + 1
        var length = minOf(total, (total * (rowsNeeded.toDouble() / GfsGrid.ROWS) * 1.2).toLong() + 8192)
        for (attempt in 0..3) {
            val part = awsGate.withPermit { http.getRange(file.url, first, first + length - 1) }
            if (part.status != 200 && part.status != 206 || part.body.isEmpty()) throw RefsException("the GFS data could not be downloaded (HTTP ${part.status})")
            val f = try { if (length >= total) core.decodeGrib(part.body) else core.decodeGribPrefix(part.body) } catch (e: Exception) { null }
            val got = f?.let { if (length >= total) GfsGrid.ROWS * GfsGrid.COLUMNS else it.decodedValues } ?: 0
            if (f != null && got >= needValues) return FirstRows(f, part.body, length >= total)
            if (length >= total) throw RefsException("could not decode the GFS message")
            // not enough rows yet (or not even the group tables): ask for more, in proportion to what was missing
            val grow = if (got > 0) ((needValues - got).toDouble() / got * length * 1.2).toLong() else length
            length = minOf(total, length + maxOf(total / 6, grow))
        }
        throw RefsException("not enough of the GFS message arrived")
    }

    /**
     * The values of [wanted] at one point of a GFS frame (keys "VARIABLE:level", unconverted; bilinear between the four nearest cells), from a NOMADS box of
     * about a degree around it (a few kilobytes). NOMADS only: a whole-field fallback for a hundred frames would be far too much to download.
     */
    suspend fun pointValues(file: NbmFile, wanted: List<GfsMessage>, lat: Double, lon: Double): Map<String, Float> {
        val box = doubleArrayOf(lon - 0.6, lat - 0.6, lon + 0.6, lat + 0.6)
        val got = fields(file, wanted, box, true) { }
        val out = HashMap<String, Float>()
        for ((name, f) in got) {
            val (c, r) = core.latLonToGrid(f.grid, lat, lon)
            val c0 = kotlin.math.floor(c).toInt().coerceIn(0, f.grid.columns - 2)
            val r0 = kotlin.math.floor(r).toInt().coerceIn(0, f.grid.rows - 2)
            val fc = (c - c0).coerceIn(0.0, 1.0).toFloat()
            val fr = (r - r0).coerceIn(0.0, 1.0).toFloat()
            fun at(cc: Int, rr: Int) = f.values[rr * f.grid.columns + cc]
            val v = (at(c0, r0) * (1 - fc) + at(c0 + 1, r0) * fc) * (1 - fr) + (at(c0, r0 + 1) * (1 - fc) + at(c0 + 1, r0 + 1) * fc) * fr
            if (!v.isNaN()) out[name] = v
        }
        return out
    }

    private fun plane(field: GridField, convert: FloatMap, target: Grid): FloatArray {
        val v = field.values
        for (i in v.indices) v[i] = convert(v[i])
        return core.reproject(v, field.grid, target)
    }

    /** A single field of [product] on [target] (a sector's Lambert grid); [region] crops the download (see [fields]). */
    suspend fun loadField(file: NbmFile, product: GfsProduct, target: Grid, status: (String) -> Unit = {}, region: DoubleArray? = null, crop: Boolean = true): FloatArray {
        if (AifsSource.owns(file)) {
            val field = aifs.field(file, product, region ?: throw RefsException("AIFS is read for an area"), status)
            return reading { core.reproject(field.values, field.grid, target) }
        }
        product.combine?.let { combine ->
            val got = fields(file, product.messages, region, crop, status)
            return reading { combine(product.messages.map { m -> plane(got.getValue(m.key), FloatMap { it }, target) }).also { for (i in it.indices) it[i] = product.convert(it[i]) } }
        }
        val message = product.message ?: throw RefsException("not a single field")
        val field = fields(file, listOf(message), region, crop, status).getValue(message.key)
        return reading { plane(field, product.convert, target) }
    }

    private fun converted(values: FloatArray, convert: FloatMap): FloatArray = FloatArray(values.size) { convert(values[it]) }

    /** A surface field for the globe: the message on GFS's own grid (nothing is reprojected): whole, or cropped to [region] (NOMADS) when one is given. */
    suspend fun loadFieldGlobal(file: NbmFile, product: GfsProduct, status: (String) -> Unit = {}, region: DoubleArray? = null): GfsGlobal {
        if (AifsSource.owns(file)) return aifs.field(file, product, region ?: throw RefsException("AIFS is read for an area"), status)
        product.combine?.let { combine ->
            val got = fields(file, product.messages, region, region != null, status)
            val first = got.getValue(product.messages[0].key)
            return reading { GfsGlobal(first.grid, converted(combine(product.messages.map { m -> got.getValue(m.key).values }), product.convert)) }
        }
        val message = product.message ?: throw RefsException("not a single field")
        val field = fields(file, listOf(message), region, region != null, status).getValue(message.key)
        return reading { GfsGlobal(field.grid, converted(field.values, product.convert)) }
    }

    /**
     * The planes of a wind product (see [WindProducts.pack], and [WindProducts.packStack] for the stack) for the globe: whole messages on GFS's own grid, the
     * winds as they are (east and north, in knots, so no turning onto a map's axes).
     */
    suspend fun loadWindGlobal(file: NbmFile, level: Int, colorKey: String, status: (String) -> Unit = {}, region: DoubleArray? = null): GfsGlobal {
        val wanted = windMessages(level, colorKey)
        val fields = fields(file, wanted, region, region != null, status)
        return reading {
            fun field(m: GfsMessage) = fields.getValue(m.key)
            val knots = FloatMap { it * GfsCatalog.MS_TO_KNOTS }
            val grid = field(wanted[0]).grid
            val height = field(wanted[0]).values.copyOf()
            if (level == WindProducts.STACK) {
                val winds = (1..6).map { converted(field(wanted[it]).values, knots) }
                val color = wanted.getOrNull(7)?.let { converted(field(it).values, GfsCatalog.colorConvert(colorKey)) }
                return@reading GfsGlobal(grid, WindProducts.packStack(grid.cells, height, winds, color))
            }
            val u = converted(field(wanted[1]).values, knots)
            val v = converted(field(wanted[2]).values, knots)
            val color = wanted.getOrNull(3)?.let { converted(field(it).values, GfsCatalog.colorConvert(colorKey)) }
            GfsGlobal(grid, WindProducts.pack(grid.cells, height, u, v, color))
        }
    }

    /**
     * The four planes of a wind product (see [WindProducts.pack]) for [level] over [colorKey], on [target]: the color field (the speed when the color is
     * "speed"), the height, and the wind turned onto the grid's axes, in knots.
     */
    suspend fun loadWind(file: NbmFile, level: Int, colorKey: String, target: Grid, status: (String) -> Unit = {}, region: DoubleArray? = null, crop: Boolean = true): FloatArray {
        val wanted = windMessages(level, colorKey)
        val fields = fields(file, wanted, region, crop, status)
        return reading {
            fun field(m: GfsMessage) = fields.getValue(m.key)
            val knots = FloatMap { it * GfsCatalog.MS_TO_KNOTS }
            val height = plane(field(wanted[0]), { it }, target)
            if (level == WindProducts.STACK) {
                val longitudes = core.gridLongitudes(target)
                val winds = ArrayList<FloatArray>()
                for (k in WindProducts.stackLevels.indices) {
                    val (su, sv) = GfsWinds.rotate(plane(field(wanted[1 + 2 * k]), knots, target), plane(field(wanted[2 + 2 * k]), knots, target), longitudes)
                    winds += su; winds += sv
                }
                val stackColor = wanted.getOrNull(7)?.let { plane(field(it), GfsCatalog.colorConvert(colorKey), target) }
                return@reading WindProducts.packStack(target.cells, height, winds, stackColor)
            }
            val east = plane(field(wanted[1]), knots, target)
            val north = plane(field(wanted[2]), knots, target)
            val (u, v) = GfsWinds.rotate(east, north, core.gridLongitudes(target))
            val colorPlane = wanted.getOrNull(3)?.let { plane(field(it), GfsCatalog.colorConvert(colorKey), target) }
            WindProducts.pack(target.cells, height, u, v, colorPlane)
        }
    }
}

/** A whole-globe field (or the planes of a wind product) on GFS's own latitude / longitude [grid], for the globe view. */
class GfsGlobal(val grid: Grid, val values: FloatArray)

/** The grid of the GFS 0.25 degree files: 1440 columns from -180 (as the core lays them out) and 721 rows from the north pole in the file. */
object GfsGrid {
    const val COLUMNS = 1440
    const val ROWS = 721
    const val DEGREES = 0.25
}
