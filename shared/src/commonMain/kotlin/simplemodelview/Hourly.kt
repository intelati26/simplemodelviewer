package simplemodelview

/**
 * The two hourly NOAA models on AWS that share one 3 km Lambert grid (1799 x 1059, which the GRIB reader of the blend decodes: templates 3.30 and 5.3 / 5.0),
 * each file a run's forecast hour with a text index (`.idx`) of its messages' byte ranges, so one field of one hour is a download of about 0.2 to 4 MB:
 *  - HRRR, bucket `noaa-hrrr-bdp-pds`: a run every hour (`hrrr.<day>/conus/hrrr.t<HH>z.wrfsfcf<FF>.grib2`), to 18 hours (48 at 00, 06, 12 and 18Z).
 *  - RRFS, bucket `noaa-rrfs-ops-pds`: a run every hour too, but only some write the hourly files (`rrfs.<day>/<HH>/rrfs.t<HH>z.2dfld.3km.f<FFF>.conus.grib2`): 00, 06, 12
 *    and 18Z to 84 hours, 03, 09, 15 and 21Z to 18; the other runs write only the sub-hourly files (`...2dfld.3km.subh.f<FFF>.conus.grib2`), whose hour FFF holds the
 *    messages at 15, 30, 45 and 60 minutes later than hour FFF-1 (the one at the full hour has the same words as an hourly file's).
 */
enum class HourlyModel(val id: String, val title: String, val bucket: String) {
    HRRR("hrrr", "HRRR", "https://noaa-hrrr-bdp-pds.s3.amazonaws.com"),
    RRFS("rrfs", "RRFS", "https://noaa-rrfs-ops-pds.s3.amazonaws.com");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** One run of an hourly model, by its initialization time. */
class HourlyRun(val model: HourlyModel, val epoch: Long) {
    private val civil = civilFromEpoch(epoch)
    private fun two(n: Int) = n.toString().padStart(2, '0')
    private fun three(n: Int) = n.toString().padStart(3, '0')
    val hour: Int get() = civil[3]
    val day: String get() = civil[0].toString() + two(civil[1]) + two(civil[2])
    val label: String get() = "${model.title} $day ${two(hour)}Z"

    /** Whether the run writes the hourly files (every HRRR run; for RRFS the runs at 00, 03, 06 ... Z) and not only the sub-hourly ones. */
    val hasHourlyFiles: Boolean get() = model == HourlyModel.HRRR || hour % 3 == 0

    /** The last forecast hour the run has when it is finished. */
    val maxLead: Int get() = when (model) {
        HourlyModel.HRRR -> if (hour % 6 == 0) 48 else 18
        HourlyModel.RRFS -> if (hour % 6 == 0) 84 else 18
    }

    /** The first forecast hour a file exists for (the sub-hourly files start at hour 1). */
    val firstLead: Int get() = if (hasHourlyFiles) 0 else 1

    fun key(lead: Int): String = when (model) {
        HourlyModel.HRRR -> "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf${two(lead)}.grib2"
        HourlyModel.RRFS -> "rrfs.$day/${two(hour)}/rrfs.t${two(hour)}z.2dfld.3km.${if (hasHourlyFiles) "" else "subh."}f${three(lead)}.conus.grib2"
    }
    fun url(lead: Int): String = "${model.bucket}/${key(lead)}"
    fun valid(lead: Int): Long = epoch + lead * 3600L

    /** The prefix of every file of the run for a bucket listing (not the sub-hourly ones of a run that has hourly files). */
    val filesPrefix: String get() = key(0).substringBeforeLast(".f").let { head ->
        when (model) {
            HourlyModel.HRRR -> "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf"
            HourlyModel.RRFS -> "$head.f"
        }
    }

    override fun equals(other: Any?) = other is HourlyRun && other.model == model && other.epoch == epoch
    override fun hashCode() = epoch.hashCode() * 31 + model.hashCode()

    companion object {
        /** The run that starts at the top of the hour at or before [epochSeconds]. */
        fun atOrBefore(model: HourlyModel, epochSeconds: Long) = HourlyRun(model, epochSeconds / 3600 * 3600)
    }
}

private val leadInKey = Regex("""f(\d{2,3})\.(?:conus\.)?grib2$""")

/** The forecast hours (with the file's size) a listing of one run's files holds, in order. */
fun parseHourlyLeads(xml: String): List<Pair<Int, Long>> {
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
        val lead = leadInKey.find(key)?.groupValues?.get(1)?.toIntOrNull() ?: continue
        val size = block.substringAfter("<Size>", "").substringBefore("</Size>").toLongOrNull() ?: 0L
        out += lead to size
    }
    return out.sortedBy { it.first }
}

/** The fields read from the files, with the units shown (the index words the analysis hour "anl" and the others "N hour fcst"). */
object HourlyFields {
    private fun kelvinToF(k: Float) = (k - 273.15f) * 1.8f + 32f
    private fun metersPerSecondToKnots(v: Float) = v * 1.9438445f
    private fun metersToMiles(v: Float) = v / 1609.344f
    private fun millimetersToInches(v: Float) = v / 25.4f
    private fun paToHpa(v: Float) = v / 100f
    private fun instant(lead: Int) = if (lead == 0) "anl" else "$lead hour fcst"
    private const val SINGLE = "entire atmosphere (considered as a single layer)"

    class Entry(val title: String, val units: String, val field: GribField)

    /** The fields of [model]'s files (the words of the two models' indexes differ a little: the level of the column fields, the sea level pressure). */
    fun of(model: HourlyModel): Map<String, Entry> {
        val rrfs = model == HourlyModel.RRFS
        return linkedMapOf(
            "refc" to Entry("Composite reflectivity", "dBZ", GribField("REFC", if (rrfs) SINGLE else "entire atmosphere", time = ::instant)),
            "temp" to Entry("2 m temperature", "F", GribField("TMP", "2 m above ground", ::kelvinToF, time = ::instant)),
            "dewpoint" to Entry("2 m dewpoint", "F", GribField("DPT", "2 m above ground", ::kelvinToF, time = ::instant)),
            "gust" to Entry("Wind gust", "kt", GribField("GUST", "surface", ::metersPerSecondToKnots, time = ::instant)),
            "cape" to Entry("Surface CAPE", "J/kg", GribField("CAPE", "surface", time = ::instant)),
            "vis" to Entry("Visibility", "mi", GribField("VIS", "surface", ::metersToMiles, time = ::instant)),
            "mslp" to Entry("Sea level pressure", "hPa", GribField(if (rrfs) "MSLET" else "MSLMA", "mean sea level", ::paToHpa, time = ::instant)),
            "pwat" to Entry("Precipitable water", "in", GribField("PWAT", SINGLE, ::millimetersToInches, time = ::instant)),
            // the hour's rain: the index words it "5-6 hour acc fcst" (there is none for the analysis hour; the sub-hourly files only have the total since the start)
            "precip" to Entry("1 h precipitation", "in", GribField("APCP", "surface", ::millimetersToInches, time = { "${it - 1}-$it hour acc fcst" }, leadOk = { it >= 1 })),
        )
    }
}

/** Lists, downloads and decodes an hourly model's files over [http]: runs and hours from the bucket's listing, one field from its byte range. */
class HourlyRepository(private val http: Http, private val core: Core, private val store: GribStore = MemoryGribStore()) {
    private val indexes = LinkedHashMap<String, List<GribIndexEntry>>(16, 0.75f, true)

    /** The forecast hours the run has so far (a run is written hour by hour). Empty when the run is not there yet. */
    suspend fun leads(run: HourlyRun): List<Int> {
        val result = http.get("${run.model.bucket}/?list-type=2&max-keys=1000&prefix=${run.filesPrefix}")
        if (result.status != 200) return emptyList()
        return parseHourlyLeads(result.body.decodeToString()).filter { it.second > 0 }.map { it.first }
    }

    /** The newest runs ([count] of them, newest first) of [model] that have at least their first hour, looking back up to [lookBackHours] hours from [nowEpochSeconds]. */
    suspend fun listRuns(model: HourlyModel, nowEpochSeconds: Long, count: Int = 12, lookBackHours: Int = 36): List<HourlyRun> {
        val found = ArrayList<HourlyRun>()
        var run = HourlyRun.atOrBefore(model, nowEpochSeconds)
        for (step in 0 until lookBackHours) {
            if (found.size >= count) break
            val head = http.get("${model.bucket}/?list-type=2&max-keys=1&prefix=${run.key(run.firstLead)}")
            if (head.status == 200 && head.body.decodeToString().contains("<Key>")) found += run
            run = HourlyRun(model, run.epoch - 3600)
        }
        return found
    }

    /** The field [fieldId] of [run] at forecast hour [lead], on the model's own Lambert grid, in the units of [HourlyFields]. */
    suspend fun loadFrame(run: HourlyRun, lead: Int, fieldId: String, status: (String) -> Unit = {}): GridField {
        val entry = HourlyFields.of(run.model)[fieldId] ?: throw RefsException("that field is not read from ${run.model.title}'s files")
        val bytes = message(run, lead, fieldId, entry.field, status)
        val decoded = try { core.decodeGrib(bytes) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw RefsException("could not decode the ${run.model.title} message: ${e.message}") }
        val convert = entry.field.convert
        val values = decoded.values
        for (i in values.indices) values[i] = convert(values[i])
        return GridField(decoded.grid, values)
    }

    private suspend fun message(run: HourlyRun, lead: Int, fieldId: String, field: GribField, status: (String) -> Unit): ByteArray {
        val url = run.url(lead)
        store.get(url, fieldId)?.let { return it }
        val index = indexes[url] ?: run {
            status("Reading the GRIB index…")
            val result = http.get("$url.idx")
            if (result.status != 200) throw RefsException("the ${run.model.title} index could not be read (HTTP ${result.status})")
            parseGribIndex(result.body.decodeToString()).also { indexes[url] = it; while (indexes.size > 24) indexes.remove(indexes.keys.first()) }
        }
        val (first, last) = findGribMessage(index, field, lead) ?: throw RefsException("that hour has no ${field.variable} message")
        val end = last ?: throw RefsException("the last message of the file cannot be sized")
        status("Downloading ${field.variable} (${(end - first + 1) / 1000} kB)…")
        val part = http.getRange(url, first, end)
        if ((part.status != 200 && part.status != 206) || part.body.isEmpty()) throw RefsException("the ${run.model.title} message could not be downloaded (HTTP ${part.status})")
        store.put(url, fieldId, part.body)
        return part.body
    }
}
