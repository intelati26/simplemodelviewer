package simplemodelview

import kotlin.math.ceil
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit

/**
 * An MRMS product as the public AWS bucket (`noaa-mrms-pds`) names it: one GRIB2 file per scan under `CONUS/<id>/<yyyymmdd>/`.
 * The files are PNG-packed GRIB2 on a regular latitude / longitude grid of [cellDegrees] (see core/src/mrms_decode.h).
 */
data class MrmsProduct(
    val id: String,                 // directory name, e.g. "MergedReflectivityQCComposite_00.50"
    val title: String,
    val pool: Pool,                 // how cells combine when a window is decimated
    val missingAtOrBelow: Double,   // stored values at or below this are "no coverage" / "no echo" codes
    val style: Style,
    val cadenceMinutes: Int,        // between files (2 for most, 30 / 60 for the long accumulations)
    val frames: Int,                // how many of the newest files the slider covers
    val cellDegrees: Double,        // the files' cell size
    val group: String,
    val quantity: Quantity = Quantity.None,   // what [style] measures, so its unit can be switched
    /** The 3D mosaic families have one server directory per height (km above sea level); [level] is the chosen index into this list. */
    val levels: List<Double> = emptyList(),
    val level: Int = 0,
    /** Not a server directory: a rainfall total of this many days up to now, added up from the multi-sensor totals (see [RainSince]); 0 for the ordinary products. */
    val rainDays: Int = 0,
    val despeckleAbove: Double = Double.NaN,   // not NaN: a cell at or above this that has fewer than 5 neighbours at or above it is noise (see [Core.decodeMrms])
    /** Not an MRMS field: this field of the surface analysis (an id of [AnalysisCatalog]), shown on the radar page like any product; null for the radar's own. */
    val analysisId: String? = null,
) {
    /** The server directory this product's files are in: [id], plus the chosen height ("MergedZdr_03.00") for the 3D mosaic families. */
    val directory: String get() = if (levels.isEmpty()) id else "${id}_${levelName(levels[level.coerceIn(0, levels.size - 1)])}"

    /** The height as shown: "3.0 km (9.8 kft)"; empty for products without levels. */
    val levelLabel: String
        get() {
            if (levels.isEmpty()) return ""
            val km = levels[level.coerceIn(0, levels.size - 1)]
            val tenths = kotlin.math.round(km * 100).toInt() % 10 == 0     // 3.0, 0.5, 10.0 read with one decimal; 0.75, 1.25 with two
            return "${fixed(km, if (tenths) 1 else 2)} km (${fixed(km * 3.28084, 1)} kft)"
        }

    /** The title with the chosen height: "3D Reflectivity, 3.0 km (9.8 kft)". */
    val displayTitle: String get() = if (levels.isEmpty()) title else "$title, $levelLabel"
}

/** A radar product's title cut down for a button or a row's end ("Comp. Refl."); the picker and the callout keep the full one. */
fun shortProductTitle(title: String): String = SHORT_TITLES.fold(title) { t, (long, short) -> t.replace(long, short) }.replace(Regex(" \\([0-9.]+ kft\\)"), "").trim()

private val SHORT_TITLES = listOf(
    "3D Differential Reflectivity, ZDR (by height)," to "ZDR", "3D Correlation Coefficient, RhoHV (by height)," to "CC", " (by height)," to "",
    "Composite Reflectivity" to "Comp. Refl.", "Reflectivity" to "Refl.", "(raw, no QC)" to "(raw)", " (lowest tilt)" to "", "Lowest Altitude" to "Lowest Alt.",
    "Rotation Track, " to "Rot. ", " (0-2 km)" to "", "Azimuthal Shear" to "Shear",
    "Hail Size (MESH)" to "MESH", "Hail Swath, " to "Hail ", "Vertically Integrated Liquid" to "VIL", "Vertically Integrated Ice" to "VII",
    "Cloud-to-Ground Lightning, " to "CG Ltg ", "Probability of" to "Prob.", "Rainfall" to "Rain", "Precipitation" to "Precip.",
    "(radar only)" to "(radar)", " (multi-sensor, best)" to "", "(multi-sensor, quicker)" to "(quick)", " (high resolution)" to " (hi-res)",
)

/** A level's directory suffix as the bucket spells it: 0.5 -> "00.50", 3.0 -> "03.00", 19.0 -> "19.00". */
fun levelName(km: Double): String {
    val hundredths = kotlin.math.round(km * 100).toInt()
    return (hundredths / 100).toString().padStart(2, '0') + "." + (hundredths % 100).toString().padStart(2, '0')
}

/** One file on the server: its key, the scan's valid time and when it was uploaded (the bucket's LastModified), epoch seconds. */
data class MrmsFile(val key: String, val validTime: Long, val uploaded: Long?, val size: Long) {
    val url: String get() = MrmsCatalog.BUCKET + "/" + key
}

/** A decoded frame of the shown sector. */
class MrmsFrame(val window: MrmsWindow, val file: MrmsFile, val source: String? = null)      // [source]: what an analysis was read from (RTMA-RU, RTMA, URMA)

/** Where a decoded window is put: as the file's own latitude / longitude cells, on a new Lambert grid planned for the box, or onto an existing grid (an overlay on its base). */
sealed interface FrameTarget {
    data object LatLon : FrameTarget
    data object Planned : FrameTarget
    class Onto(val grid: Grid) : FrameTarget
}

/** The latitude / longitude box (west, south, east, north; west-negative) that covers [grid], with a small margin: its outline walked in the projection. */
fun gridCoverBox(core: Core, grid: Grid, margin: Double = 0.05): DoubleArray {
    var south = 90.0; var north = -90.0; var west = 360.0; var east = -360.0
    for (k in 0..40) {
        val f = k / 40.0
        for ((c, r) in listOf(f * (grid.columns - 1) to 0.0, f * (grid.columns - 1) to grid.rows - 1.0, 0.0 to f * (grid.rows - 1), grid.columns - 1.0 to f * (grid.rows - 1))) {
            val ll = core.gridToLatLon(grid, c, r)
            south = minOf(south, ll[0]); north = maxOf(north, ll[0]); west = minOf(west, ll[1]); east = maxOf(east, ll[1])
        }
    }
    return doubleArrayOf(west - margin, south - margin, east + margin, north + margin)
}

/** Edge of a square Lambert cell that keeps every cell of a decoded window (a [cellDegrees] step) reachable: the smaller of its north-south and east-west size, a little less. */
fun lambertCellMeters(cellDegrees: Double, southLat: Double, northLat: Double): Double =
    cellDegrees * 111_000.0 * minOf(1.0, kotlin.math.cos((southLat + northLat) / 2 * kotlin.math.PI / 180)) * 0.95

private fun two(n: Int) = n.toString().padStart(2, '0')
private fun four(n: Int) = n.toString().padStart(4, '0')

/** Epoch seconds -> (year, month, day, hour, minute, second) in UTC. */
fun civilFromEpoch(epoch: Long): IntArray {
    val days = floorDiv(epoch, 86400L)
    val secs = floorMod(epoch, 86400L).toInt()
    val z = days + 719468
    val era = floorDiv(z, 146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val y = (yoe + era * 400 + (if (m <= 2) 1 else 0)).toInt()
    return intArrayOf(y, m, d, secs / 3600, secs % 3600 / 60, secs % 60)
}

internal fun epochOf(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
    daysFromCivil(year, month, day) * 86400L + hour * 3600L + minute * 60L + second

/** "20261002-130039" from a file name "MRMS_<id>_20261002-130039.grib2.gz" -> epoch seconds, or null. */
fun mrmsValidTime(key: String): Long? {
    val name = key.substringAfterLast('/').removeSuffix(".grib2.gz")
    val stamp = name.takeLast(15)
    if (stamp.length != 15 || stamp[8] != '-' || !stamp.filterIndexed { i, _ -> i != 8 }.all { it.isDigit() }) return null
    return epochOf(stamp.substring(0, 4).toInt(), stamp.substring(4, 6).toInt(), stamp.substring(6, 8).toInt(),
        stamp.substring(9, 11).toInt(), stamp.substring(11, 13).toInt(), stamp.substring(13, 15).toInt())
}

/** "2026-10-02T13:01:25.000Z" -> epoch seconds, or null. */
internal fun isoToEpoch(iso: String): Long? {
    if (iso.length < 19) return null
    return try {
        epochOf(iso.substring(0, 4).toInt(), iso.substring(5, 7).toInt(), iso.substring(8, 10).toInt(),
            iso.substring(11, 13).toInt(), iso.substring(14, 16).toInt(), iso.substring(17, 19).toInt())
    } catch (e: NumberFormatException) { null }
}

/** The files of an S3 `ListObjectsV2` reply for one product, oldest first. Anything that does not look like a scan file is skipped. */
fun parseMrmsListing(xml: String): List<MrmsFile> {
    val files = ArrayList<MrmsFile>()
    var at = 0
    while (true) {
        val start = xml.indexOf("<Contents>", at)
        if (start < 0) break
        val end = xml.indexOf("</Contents>", start)
        if (end < 0) break
        val block = xml.substring(start, end)
        at = end
        val key = block.substringAfter("<Key>", "").substringBefore("</Key>")
        if (!key.endsWith(".grib2.gz")) continue
        val valid = mrmsValidTime(key) ?: continue
        val uploaded = isoToEpoch(block.substringAfter("<LastModified>", "").substringBefore("</LastModified>"))
        val size = block.substringAfter("<Size>", "").substringBefore("</Size>").toLongOrNull() ?: 0L
        files += MrmsFile(key, valid, uploaded, size)
    }
    return files.sortedBy { it.validTime }
}

/** The file whose valid time is closest to [validTime], or null when none is within [toleranceSeconds] (an overlay matched to a radar frame). */
fun nearestFile(files: List<MrmsFile>, validTime: Long, toleranceSeconds: Long): MrmsFile? =
    files.minByOrNull { kotlin.math.abs(it.validTime - validTime) }?.takeIf { kotlin.math.abs(it.validTime - validTime) <= toleranceSeconds }

/** The cells to skip so a window of [west]..[east] is about [targetColumns] cells wide (1 = every cell: the files' full resolution). */
fun mrmsStep(cellDegrees: Double, west: Double, east: Double, targetColumns: Int): Int {
    val columns = (east - west) / cellDegrees
    return ceil(columns / targetColumns).toInt().coerceAtLeast(1)
}

private const val ANALYSIS_KEY = "analysis/"

/** The message of a frame whose analysis is not posted: the page then says the time has no file, instead of failing. */
const val NO_ANALYSIS = "that analysis is not on the server"

/** Lists and decodes MRMS files from the public AWS bucket over [http]. */
class MrmsRepository(private val http: Http, private val core: Core, private val analysis: AnalysisRepository? = null, private val clock: () -> Long = { 0L }) {
    /** The "files" of an analysis field: one a quarter hour, from [since] (at most a day back) to the newest analysis posted. They name a time, not a server file. */
    private suspend fun analysisFiles(product: MrmsProduct, nowEpochSeconds: Long, since: Long): List<MrmsFile> {
        val repo = analysis ?: return emptyList()
        val newest = repo.newestQuarterHour(nowEpochSeconds) ?: return emptyList()
        var t = maxOf(since, newest - 86400L).let { it - floorMod(it, 900L) }
        val out = ArrayList<MrmsFile>()
        while (t <= newest) { out += MrmsFile("$ANALYSIS_KEY${product.id}/$t", t, null, 0L); t += 900L }
        return out
    }

    /** Where the analysis of [valid] may be: an hour of the past from the analysis page's history sources (the later, fuller analysis first); a recent quarter hour from the rapid update. */
    private fun analysisSources(valid: Long, now: Long): List<AnalysisSource> {
        val onTheHour = floorMod(valid, 3600L) == 0L
        return if (onTheHour && now - valid > 6 * 3600L) AnalysisBuckets.hourlySources(valid, now) + AnalysisSource.RU
            else if (onTheHour) listOf(AnalysisSource.RU, AnalysisSource.RTMA) else listOf(AnalysisSource.RU)
    }

    /**
     * The time nearest [time] that has an analysis on the server (within [maxSteps] steps of a quarter hour, or an hour before the rapid update), the earlier one first
     * when two are as near; null when there is none. A picked time whose analysis is missing shows this one instead.
     */
    suspend fun closestAnalysis(time: Long, nowEpochSeconds: Long, maxSteps: Int = 8): Long? {
        val repo = analysis ?: return null
        val step = if (time < AnalysisBuckets.FIRST_RU) 3600L else 900L
        val base = time - floorMod(time, step)
        for (k in 0..maxSteps) for (t in listOf(base - k * step, base + k * step).distinct()) {
            if (t < AnalysisBuckets.FIRST_RTMA || t > nowEpochSeconds) continue
            if (repo.exists(AnalysisFrame(t, analysisSources(t, nowEpochSeconds)))) return t
        }
        return null
    }

    private suspend fun analysisFrame(product: MrmsProduct, file: MrmsFile, west: Double, south: Double, east: Double, north: Double, step: Int, target: FrameTarget, status: (String) -> Unit): MrmsFrame {
        val repo = analysis ?: throw RefsException("no surface analysis here")
        val field = AnalysisCatalog.byId(product.analysisId) ?: throw RefsException("unknown analysis field ${product.analysisId}")
        val read = repo.load(AnalysisFrame(file.validTime, analysisSources(file.validTime, clock())), field.needs, clock(), status) ?: throw RefsException(NO_ANALYSIS)
        // temperatures in C, as the radar's own temperature fields are (so the page's unit choice applies); everything else as the analysis shows it
        val values = if (product.quantity == Quantity.Temperature) read.fields[0].values.let { k -> FloatArray(k.size) { k[it] - 273.15f } } else field.make(read.fields.map { it.values })
        val source = read.fields[0].grid
        val window = MrmsWindow(source, values, file.validTime, product.cellDegrees)
        val planned = if (target == FrameTarget.Planned) core.planLambertBox(west, south, east, north, lambertCellMeters(product.cellDegrees * step, south, north)) else null
        return MrmsFrame(place(window, target, planned), file, read.source.label)
    }

    /**
     * The newest [MrmsProduct.frames] files at or before [nowEpochSeconds], oldest first. Lists only the keys after a point a little before the
     * window (S3 lists in key order, and the day folders sort by date), so the reply is a few dozen entries, not a day's worth.
     */
    /**
     * The file of [product] nearest [time] (within [tolerance] seconds), from one small listing around it; null when there is none. For history, where a
     * listing of the whole span would be thousands of scans. An analysis field has a file every quarter hour.
     */
    suspend fun fileNear(product: MrmsProduct, time: Long, tolerance: Long): MrmsFile? {
        if (product.analysisId != null) {
            val quarter = (time + 450L).let { it - floorMod(it, 900L) }
            return if (kotlin.math.abs(quarter - time) <= tolerance) MrmsFile("$ANALYSIS_KEY${product.id}/$quarter", quarter, null, 0L) else null
        }
        val c = civilFromEpoch(time - tolerance - 1)
        val prefix = "CONUS/${product.directory}/"
        val after = "$prefix${four(c[0])}${two(c[1])}${two(c[2])}/MRMS_${product.directory}_${four(c[0])}${two(c[1])}${two(c[2])}-${two(c[3])}${two(c[4])}${two(c[5])}.grib2.gz"
        val count = (2 * tolerance / (product.cadenceMinutes * 60L) + 3).coerceAtMost(100L)
        val result = http.get("${MrmsCatalog.BUCKET}/?list-type=2&max-keys=$count&prefix=$prefix&start-after=$after")
        if (result.status != 200) throw RefsException("could not list MRMS files (HTTP ${result.status})")
        return nearestFile(parseMrmsListing(result.body.decodeToString()), time, tolerance)
    }

    /**
     * Frames of the past from [start] to [end]: whole hours, thinned to at most [limit] (every n-th hour), as the analysis page does it; each radar frame is
     * the scan nearest its hour. Hours without a file are left out.
     */
    suspend fun listHistory(product: MrmsProduct, start: Long, end: Long, nowEpochSeconds: Long, limit: Int = 240): List<MrmsFile> {
        val times = AnalysisBuckets.historyFrames(start, end, nowEpochSeconds, limit).map { it.valid }
        if (product.analysisId != null) return times.map { MrmsFile("$ANALYSIS_KEY${product.id}/$it", it, null, 0L) }
        val tolerance = maxOf(600L, product.cadenceMinutes * 60L)
        val gate = kotlinx.coroutines.sync.Semaphore(8)
        return kotlinx.coroutines.coroutineScope {
            times.map { t -> async { gate.withPermit { fileNear(product, t, tolerance) } } }.awaitAll()
        }.filterNotNull().distinctBy { it.key }
    }

    /**
     * The scans of [product] at its own cadence from [start] to [end] (epoch seconds), oldest first: a window around a time picked on the time picker. An analysis
     * field has a file every quarter hour from the start of the rapid update (2017-12-13) and every hour before it, none later than the newest analysis posted.
     */
    suspend fun listWindow(product: MrmsProduct, start: Long, end: Long, nowEpochSeconds: Long): List<MrmsFile> {
        if (product.analysisId != null) {
            val repo = analysis ?: return emptyList()
            val last = if (end > nowEpochSeconds - 2 * 3600L) minOf(end, repo.newestQuarterHour(nowEpochSeconds) ?: return emptyList()) else end
            val out = ArrayList<MrmsFile>()
            var t = maxOf(start, AnalysisBuckets.FIRST_RTMA).let { it + floorMod(-it, 900L) }          // (the first quarter hour at or after the start)
            while (t <= last) {
                if (t >= AnalysisBuckets.FIRST_RU || floorMod(t, 3600L) == 0L) out += MrmsFile("$ANALYSIS_KEY${product.id}/$t", t, null, 0L)
                t += 900L
            }
            return out
        }
        return listFilesSince(product, start, minOf(end, nowEpochSeconds)).filter { it.validTime <= end }
    }

    suspend fun listFiles(product: MrmsProduct, nowEpochSeconds: Long): List<MrmsFile> {
        if (product.analysisId != null) return analysisFiles(product, nowEpochSeconds, nowEpochSeconds - (product.frames + 3L) * 900L).takeLast(product.frames)
        for (extraHours in listOf(0L, 24L)) {
            val from = nowEpochSeconds - (product.frames + 3L) * product.cadenceMinutes * 60 - extraHours * 3600
            val c = civilFromEpoch(from)
            val prefix = "CONUS/${product.directory}/"
            val after = "$prefix${four(c[0])}${two(c[1])}${two(c[2])}/MRMS_${product.directory}_${four(c[0])}${two(c[1])}${two(c[2])}-${two(c[3])}${two(c[4])}${two(c[5])}.grib2.gz"
            val result = http.get("${MrmsCatalog.BUCKET}/?list-type=2&max-keys=1000&prefix=$prefix&start-after=$after")
            if (result.status != 200) throw RefsException("could not list MRMS files (HTTP ${result.status})")
            val files = parseMrmsListing(result.body.decodeToString()).filter { it.validTime <= nowEpochSeconds + 300 }
            if (files.isNotEmpty()) return files.takeLast(product.frames)
        }
        return emptyList()
    }

    /** The scans of the last [hours] hours thinned to one a quarter hour (see [spacedFiles]), for a loop that follows the analysis times. */
    suspend fun listSpaced(product: MrmsProduct, nowEpochSeconds: Long, hours: Int = SPACED_HOURS): List<MrmsFile> {
        val since = nowEpochSeconds - hours * 3600L
        return spacedFiles(listFilesSince(product, since, nowEpochSeconds), since).ifEmpty { listFiles(product, nowEpochSeconds) }
    }

    /**
     * Every file of [product] with a valid time from [sinceEpochSeconds] to [nowEpochSeconds], oldest first (an overlay needs the files that fall in the
     * span of the radar frames being shown; its own newest-N window would not line up with them).
     */
    suspend fun listFilesSince(product: MrmsProduct, sinceEpochSeconds: Long, nowEpochSeconds: Long): List<MrmsFile> {
        if (product.analysisId != null) return analysisFiles(product, nowEpochSeconds, sinceEpochSeconds - 900L)
        val from = sinceEpochSeconds - 3L * product.cadenceMinutes * 60
        val c = civilFromEpoch(from)
        val prefix = "CONUS/${product.directory}/"
        val after = "$prefix${four(c[0])}${two(c[1])}${two(c[2])}/MRMS_${product.directory}_${four(c[0])}${two(c[1])}${two(c[2])}-${two(c[3])}${two(c[4])}${two(c[5])}.grib2.gz"
        val result = http.get("${MrmsCatalog.BUCKET}/?list-type=2&max-keys=1000&prefix=$prefix&start-after=$after")
        if (result.status != 200) throw RefsException("could not list MRMS files (HTTP ${result.status})")
        return parseMrmsListing(result.body.decodeToString()).filter { it.validTime >= sinceEpochSeconds - product.cadenceMinutes * 60 && it.validTime <= nowEpochSeconds + 300 }
    }

    /** Downloads the file (an HTTP cache keeps it) and decodes the [west]..[east] x [south]..[north] window, every [step]-th cell. */
    suspend fun loadFrame(
        product: MrmsProduct, file: MrmsFile, west: Double, south: Double, east: Double, north: Double, step: Int, target: FrameTarget = FrameTarget.LatLon,
        status: (String) -> Unit = {},
    ): MrmsFrame {
        if (product.analysisId != null) return analysisFrame(product, file, west, south, east, north, step, target, status)
        val bytes = download(file)
        return reading {
            // a planned grid is the box's bounding rectangle in the projection: decode the lat / lon box that covers all of it, so its corners have data
            val planned = if (target == FrameTarget.Planned) core.planLambertBox(west, south, east, north, lambertCellMeters(product.cellDegrees * step, south, north)) else null
            val cover = planned?.let { gridCoverBox(core, it) }
            val window = try {
                if (cover != null) core.decodeMrms(bytes, cover[0], cover[1], cover[2], cover[3], step, product.pool, product.missingAtOrBelow, product.despeckleAbove)
                else core.decodeMrms(bytes, west, south, east, north, step, product.pool, product.missingAtOrBelow, product.despeckleAbove)
            } catch (e: Exception) {
                throw RefsException("could not decode ${product.title}: ${e.message}")
            }
            MrmsFrame(place(window, target, planned), file)
        }
    }

    private fun place(window: MrmsWindow, target: FrameTarget, planned: Grid?): MrmsWindow = when (target) {
        FrameTarget.LatLon -> window
        FrameTarget.Planned -> MrmsWindow(planned!!, core.reproject(window.values, window.grid, planned), window.validTime, window.sourceCellDegrees)
        is FrameTarget.Onto -> MrmsWindow(target.grid, core.reproject(window.values, window.grid, target.grid), window.validTime, window.sourceCellDegrees)
    }

    /** The same as [loadFrame], from a day kept in the day cache instead of a downloaded file. [file] only names the day. */
    fun loadFrameFromDay(
        product: MrmsProduct, file: MrmsFile, day: RainDay, packer: Packer, west: Double, south: Double, east: Double, north: Double, step: Int, target: FrameTarget = FrameTarget.LatLon,
    ): MrmsFrame {
        val planned = if (target == FrameTarget.Planned) core.planLambertBox(west, south, east, north, lambertCellMeters(product.cellDegrees * step, south, north)) else null
        val cover = planned?.let { gridCoverBox(core, it) } ?: doubleArrayOf(west, south, east, north)
        val w = try { RainDayFile.window(day, packer, cover[0], cover[1], cover[2], cover[3], step) } catch (e: IllegalArgumentException) { throw RefsException("could not read the stored day: ${e.message}") }
        val grid = core.defineLatLonGrid(w.columns, w.rows, w.southLat, w.westLon, w.dLat, w.dLon)
        return MrmsFrame(place(MrmsWindow(grid, w.values, file.validTime, product.cellDegrees), target, planned), file)
    }

    /** Downloads a file without decoding it, so a loop has it: a radar file whole, an analysis as the messages its field needs. False when that analysis is not on the server. */
    suspend fun prefetch(file: MrmsFile): Boolean {
        if (!file.key.startsWith(ANALYSIS_KEY)) { download(file); return true }
        val repo = analysis ?: return false
        val product = MrmsCatalog.byId(file.key.removePrefix(ANALYSIS_KEY).substringBefore('/')) ?: return false
        val field = AnalysisCatalog.byId(product.analysisId) ?: return false
        return repo.prefetch(AnalysisFrame(file.validTime, analysisSources(file.validTime, clock())), field.needs, clock())
    }

    /** The file's bytes (the HTTP cache keeps it for a day). */
    suspend fun download(file: MrmsFile): ByteArray {
        var result = http.get(file.url)
        if (result.status != 200 && result.status != 404 && result.status != 403) result = http.get(file.url)   // one retry
        return when (result.status) {
            200 -> if (result.body.isEmpty()) throw RefsException("empty MRMS file") else result.body
            404, 403 -> throw RefsException("that MRMS file is no longer on the server")
            else -> throw RefsException("the MRMS file could not be downloaded (HTTP ${result.status})")
        }
    }
}

/** How far back a radar loop that follows the analysis times reaches. */
const val SPACED_HOURS = 6

/** Whether [product]'s scans come often enough to be thinned to the analysis' quarter hours. */
fun canSpaceFrames(product: MrmsProduct): Boolean = product.analysisId == null && product.cadenceMinutes < 15 && product.rainDays == 0

/**
 * Of [files] (oldest first), the one nearest each [step] of the clock from [since] on (none where nothing is within half a step), and always the newest,
 * so the picture stays current.
 */
fun spacedFiles(files: List<MrmsFile>, since: Long, step: Long = 900L): List<MrmsFile> {
    val newest = files.lastOrNull() ?: return emptyList()
    val out = ArrayList<MrmsFile>()
    var t = (since + step - 1) / step * step
    while (t <= newest.validTime) {
        val near = files.minByOrNull { kotlin.math.abs(it.validTime - t) }
        if (near != null && kotlin.math.abs(near.validTime - t) <= step / 2 && out.lastOrNull()?.key != near.key) out += near
        t += step
    }
    if (out.lastOrNull()?.key != newest.key) out += newest
    return out
}
