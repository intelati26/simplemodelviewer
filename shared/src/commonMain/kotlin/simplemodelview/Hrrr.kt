package simplemodelview

/**
 * NOAA's HRRR (High-Resolution Rapid Refresh), one run every hour: the GRIB2 files of the bucket `noaa-hrrr-bdp-pds`, one file per run and forecast hour
 * (`hrrr.<yyyyMMdd>/conus/hrrr.t<HH>z.wrfsfcf<FF>.grib2`, the surface set) with a text index (`.idx`) of the messages' byte ranges, so one field of one hour is a
 * download of about 1 to 2 MB. The grid is a Lambert conformal one (3 km, 1799 x 1059) that the GRIB reader of the blend already decodes (templates 3.30 and 5.3 / 5.0).
 * Runs at 00, 06, 12 and 18Z go out to 48 hours, the others to 18.
 */
object HrrrBucket {
    const val URL = "https://noaa-hrrr-bdp-pds.s3.amazonaws.com"
    const val SHORT_HOURS = 18
    const val LONG_HOURS = 48
}

/** One HRRR run, by its initialization time. */
class HrrrRun(val epoch: Long) {
    private val civil = civilFromEpoch(epoch)
    private fun two(n: Int) = n.toString().padStart(2, '0')
    val hour: Int get() = civil[3]
    val day: String get() = civil[0].toString() + two(civil[1]) + two(civil[2])
    val label: String get() = "$day ${two(hour)}Z"

    /** The last forecast hour the run has when it is finished. */
    val maxLead: Int get() = if (hour % 6 == 0) HrrrBucket.LONG_HOURS else HrrrBucket.SHORT_HOURS

    fun key(lead: Int): String = "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf${two(lead)}.grib2"
    fun url(lead: Int): String = "${HrrrBucket.URL}/${key(lead)}"
    fun valid(lead: Int): Long = epoch + lead * 3600L

    /** The prefix of every surface file of the run, for a bucket listing. */
    val filesPrefix: String get() = "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf"

    override fun equals(other: Any?) = other is HrrrRun && other.epoch == epoch
    override fun hashCode() = epoch.hashCode()

    companion object {
        /** The run that starts at the top of the hour at or before [epochSeconds]. */
        fun atOrBefore(epochSeconds: Long) = HrrrRun(epochSeconds / 3600 * 3600)
    }
}

/** The forecast hours (with the file's size) a listing of one run's `wrfsfcf` files holds, in order. */
fun parseHrrrLeads(xml: String): List<Pair<Int, Long>> {
    val out = ArrayList<Pair<Int, Long>>()
    var at = 0
    while (true) {
        val start = xml.indexOf("<Contents>", at)
        if (start < 0) break
        val end = xml.indexOf("</Contents>", start)
        if (end < 0) break
        val block = xml.substring(start, end)
        at = end
        val key = block.substringAfter("<Key>", "").substringBefore("</Key>")
        if (!key.endsWith(".grib2")) continue
        val lead = key.substringAfterLast(".wrfsfcf", "").substringBefore('.').toIntOrNull() ?: continue
        val size = block.substringAfter("<Size>", "").substringBefore("</Size>").toLongOrNull() ?: 0L
        out += lead to size
    }
    return out.sortedBy { it.first }
}

/** The fields read from the surface files, with the units shown (the index words the analysis hour "anl" and the others "N hour fcst"). */
object HrrrFields {
    private fun kelvinToF(k: Float) = (k - 273.15f) * 1.8f + 32f
    private fun metersPerSecondToKnots(v: Float) = v * 1.9438445f
    private fun metersToMiles(v: Float) = v / 1609.344f
    private fun millimetersToInches(v: Float) = v / 25.4f
    private fun paToHpa(v: Float) = v / 100f
    private fun instant(lead: Int) = if (lead == 0) "anl" else "$lead hour fcst"

    class Entry(val title: String, val units: String, val field: GribField)

    val byId: Map<String, Entry> = linkedMapOf(
        "refc" to Entry("Composite reflectivity", "dBZ", GribField("REFC", "entire atmosphere", time = ::instant)),
        "temp" to Entry("2 m temperature", "F", GribField("TMP", "2 m above ground", ::kelvinToF, time = ::instant)),
        "dewpoint" to Entry("2 m dewpoint", "F", GribField("DPT", "2 m above ground", ::kelvinToF, time = ::instant)),
        "gust" to Entry("Wind gust", "kt", GribField("GUST", "surface", ::metersPerSecondToKnots, time = ::instant)),
        "cape" to Entry("Surface CAPE", "J/kg", GribField("CAPE", "surface", time = ::instant)),
        "vis" to Entry("Visibility", "mi", GribField("VIS", "surface", ::metersToMiles, time = ::instant)),
        "mslp" to Entry("Sea level pressure (MSLMA)", "hPa", GribField("MSLMA", "mean sea level", ::paToHpa, time = ::instant)),
        "pwat" to Entry("Precipitable water", "in", GribField("PWAT", "entire atmosphere (considered as a single layer)", ::millimetersToInches, time = ::instant)),
        // the hour's rain: the index words it "5-6 hour acc fcst" (there is none for the analysis hour)
        "precip" to Entry("1 h precipitation", "in", GribField("APCP", "surface", ::millimetersToInches, time = { "${it - 1}-$it hour acc fcst" }, leadOk = { it >= 1 })),
    )
}

/** Lists, downloads and decodes HRRR's files over [http]: runs and hours from the bucket's listing, one field from its byte range. */
class HrrrRepository(private val http: Http, private val core: Core, private val store: GribStore = MemoryGribStore()) {
    private val indexes = LinkedHashMap<String, List<GribIndexEntry>>(16, 0.75f, true)

    /** The forecast hours the run has so far (a run is written hour by hour), with the files' sizes. Empty when the run is not there yet. */
    suspend fun leads(run: HrrrRun): List<Int> {
        val result = http.get("${HrrrBucket.URL}/?list-type=2&max-keys=200&prefix=${run.filesPrefix}")
        if (result.status != 200) return emptyList()
        return parseHrrrLeads(result.body.decodeToString()).filter { it.second > 0 }.map { it.first }
    }

    /** The newest runs ([count] of them, newest first) that have at least their first hour, looking back up to [lookBackHours] hours from [nowEpochSeconds]. */
    suspend fun listRuns(nowEpochSeconds: Long, count: Int = 12, lookBackHours: Int = 36): List<HrrrRun> {
        val found = ArrayList<HrrrRun>()
        var run = HrrrRun.atOrBefore(nowEpochSeconds)
        for (step in 0 until lookBackHours) {
            if (found.size >= count) break
            val head = http.get("${HrrrBucket.URL}/?list-type=2&max-keys=1&prefix=${run.key(0)}")
            if (head.status == 200 && head.body.decodeToString().contains("<Key>")) found += run
            run = HrrrRun(run.epoch - 3600)
        }
        return found
    }

    /** The field [fieldId] of [run] at forecast hour [lead], on the model's own Lambert grid, in the units of [HrrrFields]. */
    suspend fun loadFrame(run: HrrrRun, lead: Int, fieldId: String, status: (String) -> Unit = {}): GridField {
        val entry = HrrrFields.byId[fieldId] ?: throw RefsException("that field is not read from HRRR's files")
        val bytes = message(run, lead, fieldId, entry.field, status)
        val decoded = try { core.decodeGrib(bytes) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw RefsException("could not decode the HRRR message: ${e.message}") }
        val convert = entry.field.convert
        val values = decoded.values
        for (i in values.indices) values[i] = convert(values[i])
        return GridField(decoded.grid, values)
    }

    private suspend fun message(run: HrrrRun, lead: Int, fieldId: String, field: GribField, status: (String) -> Unit): ByteArray {
        val url = run.url(lead)
        store.get(url, fieldId)?.let { return it }
        val index = indexes[url] ?: run {
            status("Reading the GRIB index…")
            val result = http.get("$url.idx")
            if (result.status != 200) throw RefsException("the HRRR index could not be read (HTTP ${result.status})")
            parseGribIndex(result.body.decodeToString()).also { indexes[url] = it; while (indexes.size > 24) indexes.remove(indexes.keys.first()) }
        }
        val (first, last) = findGribMessage(index, field, lead) ?: throw RefsException("that hour has no ${field.variable} message")
        val end = last ?: throw RefsException("the last message of the file cannot be sized")
        status("Downloading ${field.variable} (${(end - first + 1) / 1000} kB)…")
        val part = http.getRange(url, first, end)
        if ((part.status != 200 && part.status != 206) || part.body.isEmpty()) throw RefsException("the HRRR message could not be downloaded (HTTP ${part.status})")
        store.put(url, fieldId, part.body)
        return part.body
    }
}
