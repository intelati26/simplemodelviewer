package simplemodelview

import kotlinx.coroutines.async

/**
 * The two hourly NOAA models on AWS that share one 3 km Lambert grid (1799 x 1059, which the GRIB reader of the blend decodes: templates 3.30 and 5.3 / 5.0),
 * each file a run's forecast hour with a text index (`.idx`) of its messages' byte ranges, so one field of one hour is a download of about 0.2 to 4 MB:
 *  - HRRR, bucket `noaa-hrrr-bdp-pds`: a run every hour (`hrrr.<day>/conus/hrrr.t<HH>z.wrfsfcf<FF>.grib2`), to 18 hours (48 at 00, 06, 12 and 18Z).
 *  - RRFS, bucket `noaa-rrfs-ops-pds`: a run every hour too, but only some write the hourly files (`rrfs.<day>/<HH>/rrfs.t<HH>z.2dfld.3km.f<FFF>.conus.grib2`): 00, 06, 12
 *    and 18Z to 84 hours, 03, 09, 15 and 21Z to 18; the other runs write only the sub-hourly files (`...2dfld.3km.subh.f<FFF>.conus.grib2`), whose hour FFF holds the
 *    messages at 15, 30, 45 and 60 minutes later than hour FFF-1 (the one at the full hour has the same words as an hourly file's).
 */
enum class HourlyModel(val id: String, val title: String, val bucket: String, /** NSSL's MPAS run it is (a tar a run, not files of a bucket: see [MpasSource]). */ val mpas: MpasModel? = null) {
    HRRR("hrrr", "HRRR", "https://noaa-hrrr-bdp-pds.s3.amazonaws.com"),
    RRFS("rrfs", "RRFS", "https://noaa-rrfs-ops-pds.s3.amazonaws.com"),
    MPAS_RN("mpasrn", "MPAS-RN", NsslMpas.BASE, MpasModel.RN),
    MPAS_HT2("mpasht2", "MPAS-HT2", NsslMpas.BASE, MpasModel.HT2);

    /** The model a comparison puts beside this one: RRFS beside HRRR, HRRR beside the others. */
    val beside: HourlyModel get() = if (this == HRRR) RRFS else HRRR

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id }
        /** The two that NOAA runs operationally, every hour. */
        val noaa: List<HourlyModel> get() = entries.filter { it.mpas == null }
    }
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
    val hasHourlyFiles: Boolean get() = model != HourlyModel.RRFS || hour % 3 == 0

    /** The last forecast hour the run has when it is finished. */
    val maxLead: Int get() = when (model) {
        HourlyModel.HRRR -> if (hour % 6 == 0) 48 else 18
        HourlyModel.RRFS -> if (hour % 6 == 0) 84 else 18
        HourlyModel.MPAS_RN, HourlyModel.MPAS_HT2 -> NsslMpas.lastHour(model.mpas!!)
    }

    /** The hours the page shows: 1 to the run's last (18; the full 48 or 84 for the runs that go that far). */
    val viewLeads: IntRange get() = 1..maxLead

    /** The first forecast hour a file exists for (the sub-hourly files start at hour 1). */
    val firstLead: Int get() = if (hasHourlyFiles) 0 else 1

    fun key(lead: Int): String = when (model) {
        HourlyModel.HRRR -> "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf${two(lead)}.grib2"
        HourlyModel.RRFS -> "rrfs.$day/${two(hour)}/rrfs.t${two(hour)}z.2dfld.3km.${if (hasHourlyFiles) "" else "subh."}f${three(lead)}.conus.grib2"
        HourlyModel.MPAS_RN, HourlyModel.MPAS_HT2 -> NsslMpas.memberName(model.mpas!!, cycle, lead)
    }
    /**
     * Whether the run has pressure-level files (heights, winds, temperature at 45 levels from 1000 to 2 mb, on the same grid): every HRRR run (`wrfprsf`) and the RRFS runs
     * that write the hourly files (`prslev.3km`); the RRFS runs with only sub-hourly files (the other hours) have none.
     */
    val hasPressureFiles: Boolean get() = hasHourlyFiles && model.mpas == null

    val cycle: Cycle get() = Cycle(civil[0], civil[1], civil[2], hour)

    fun pressureKey(lead: Int): String? = if (!hasPressureFiles) null else when (model) {
        HourlyModel.HRRR -> "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfprsf${two(lead)}.grib2"
        HourlyModel.RRFS -> "rrfs.$day/${two(hour)}/rrfs.t${two(hour)}z.prslev.3km.f${three(lead)}.conus.grib2"
        HourlyModel.MPAS_RN, HourlyModel.MPAS_HT2 -> null
    }

    fun url(lead: Int): String = "${model.bucket}/${key(lead)}"
    fun valid(lead: Int): Long = epoch + lead * 3600L

    /** The prefix of every file of the run for a bucket listing (not the sub-hourly ones of a run that has hourly files). */
    val filesPrefix: String get() = key(0).substringBeforeLast(".f").let { head ->
        when (model) {
            HourlyModel.HRRR -> "hrrr.$day/conus/hrrr.t${two(hour)}z.wrfsfcf"
            HourlyModel.RRFS -> "$head.f"
            HourlyModel.MPAS_RN, HourlyModel.MPAS_HT2 -> head
        }
    }

    override fun equals(other: Any?) = other is HourlyRun && other.model == model && other.epoch == epoch
    override fun hashCode() = epoch.hashCode() * 31 + model.hashCode()

    companion object {
        /** The run that starts at the top of the hour at or before [epochSeconds]. */
        fun atOrBefore(model: HourlyModel, epochSeconds: Long) = HourlyRun(model, epochSeconds / 3600 * 3600)
    }
}

private val leadInKey = Regex("""f(\d{2,3})(?:\.(?:conus\.)?grib2)?$""")

/** The forecast hours (with the file's size) a listing of one run's files holds, in order. */
fun parseHourlyLeads(xml: String): List<Pair<Int, Long>> = parseHourlyFiles(xml).map { it.first to it.second }

/** When each forecast hour's file of such a listing was uploaded (epoch seconds). */
fun parseHourlyUploads(xml: String): Map<Int, Long> = parseHourlyFiles(xml).mapNotNull { f -> f.third?.let { f.first to it } }.toMap()

private fun parseHourlyFiles(xml: String): List<Triple<Int, Long, Long?>> {
    val out = ArrayList<Triple<Int, Long, Long?>>()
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
        out += Triple(lead, size, isoToEpoch(block.substringAfter("<LastModified>", "").substringBefore("</LastModified>")))
    }
    return out.sortedBy { it.first }
}

/**
 * The products of the hourly models: the GFS page's surface list (the same ids, titles, colors and conversions, see [GfsCatalog.surface]) with the messages' words of
 * the HRRR and RRFS files in place of the GFS's (the sea level pressure and the level of the column fields differ; precipitation is the last hour and the total since the
 * run began), and the gust. A product whose message a file does not have is not in that file's index: the page hides it, or says so.
 */
object HourlyCatalog {
    private const val SINGLE = "entire atmosphere (considered as a single layer)"
    const val COMPOSITE_UH = "refc_uh_hourly"
    const val UH25 = "uh25_hourly"
    const val WIND10 = "wind10_hourly"

    /**
     * The updraft helicity's lines: 50, 100, 150 ... (the hundreds heavy), never 0. An RRFS run between the synoptic hours has the value at the hour in place of the hour's maximum:
     * it wavers about 0 where there is no storm, and a line at 0 then covers the map.
     */
    val uhLines = ContourSpec(50.0, boldEvery = 100.0, color = 0xD500F9, smoothing = 2, fixed = (1..20).map { it * 50.0 })
    val WIND10_U = GfsMessage("UGRD", "10 m above ground")
    val WIND10_V = GfsMessage("VGRD", "10 m above ground")

    /** The pressure levels (mb) of the heights-and-winds products: the GFS page's levels that the pressure-level files carry (1000 to 50 mb every 25 mb; the stack and the 10 to 30 mb levels are not offered). The product is `pressureFile`: its messages at a level are in that file, a 2 m color's in the surface one. */
    val windLevels: List<Int> = listOf(925, 850, 700, 500, 300, 250, 200, 100)

    /**
     * The height and wind of a pressure level over each color the GFS page offers ([WindProducts.colors]; the GFS page's "Heights and Winds", the same virtual ids so the
     * same renderer draws the height's lines and the barbs): the height, u and v from the run's pressure-level file (about 2 MB a frame), the wind in knots along the grid's
     * axes (these files keep it grid-relative, as the 10 m wind), and the color's field: the speed made from u and v, the temperature, humidity or absolute vorticity of the
     * level (the same file), or the 2 m temperature, dewpoint or humidity (the surface file).
     */
    fun windProducts(): List<GfsProduct> {
        return (windLevels + WindProducts.STACK).flatMap { level -> WindProducts.colors.map { color -> if (level == WindProducts.STACK) stackProduct(color) else windProduct(level, color) } }
    }
    /**
     * The GFS page's stack: the 500 mb height with the 850, 700 and 500 mb winds as barbs of three colors (about 4.5 MB a frame: the height and six wind messages), over a
     * color of the 500 mb level (or a 2 m field).
     */
    private fun stackProduct(color: WindProducts.Color): GfsProduct {
        val convert = GfsCatalog.colorConvert(color.key)
        val title = "500 mb Height with 850 / 700 / 500 mb Wind Barbs" + if (color.source == null) "" else " over " + (if (color.key == "tlev" || color.key == "rhlev") color.title.replace("the level", "500 mb") else color.title)
        val winds = WindProducts.stackLevels.flatMap { listOf(GfsMessage("UGRD", "$it mb"), GfsMessage("VGRD", "$it mb")) }
        return GfsProduct(WindProducts.id(WindProducts.STACK, color), title, GfsCatalog.HEIGHTS_AND_WINDS, GfsCatalog.colorStyle(color.key, 500), FloatMap { it }, null,
            messages = listOf(GfsMessage("HGT", "500 mb")) + winds + listOfNotNull(GfsCatalog.colorMessage(500, color.key)),
            combine = { planes ->
                val k = GfsCatalog.MS_TO_KNOTS
                val knots = (1..6).map { j -> FloatArray(planes[j].size) { planes[j][it] * k } }
                val field = planes.getOrNull(7)?.let { p -> FloatArray(p.size) { convert(p[it]) } }
                WindProducts.packStack(planes[0].size, planes[0], knots, field)
            },
            pressureFile = true)
    }

    private fun windProduct(level: Int, color: WindProducts.Color): GfsProduct {
        val at = "$level mb"
        val convert = GfsCatalog.colorConvert(color.key)
        val title = "$at Height and Wind Barbs" + if (color.source == null) "" else " over " + (if (color.key == "tlev" || color.key == "rhlev") color.title.replace("the level", at) else color.title)
        return GfsProduct(WindProducts.id(level, color), title, GfsCatalog.HEIGHTS_AND_WINDS, GfsCatalog.colorStyle(color.key, level), FloatMap { it }, null,
            messages = listOf(GfsMessage("HGT", at), GfsMessage("UGRD", at), GfsMessage("VGRD", at)) + listOfNotNull(GfsCatalog.colorMessage(level, color.key)),
            combine = { planes ->
                val height = planes[0]; val u = planes[1]; val v = planes[2]
                val k = GfsCatalog.MS_TO_KNOTS
                val field = planes.getOrNull(3)?.let { p -> FloatArray(p.size) { convert(p[it]) } }
                WindProducts.pack(height.size, height, FloatArray(u.size) { u[it] * k }, FloatArray(v.size) { v[it] * k }, field)
            },
            pressureFile = true)
    }

    /** The products drawn with the 10 m wind's barbs: the wind itself and the gust. */
    fun hasBarbs(id: String) = id == WIND10 || id == "gust_hourly"

    /** What the page opens on when none is saved (or the saved one is not in the list): the composite reflectivity. */
    fun default(products: List<GfsProduct>): GfsProduct = products.firstOrNull { it.id == "refc_gfs" } ?: products.first()

    fun products(model: HourlyModel): List<GfsProduct> {
        val rrfs = model == HourlyModel.RRFS
        val own = GfsCatalog.surface.mapNotNull { p ->
            fun with(message: GfsMessage, id: String = p.id, title: String = p.title) = GfsProduct(id, title, p.group, p.style, p.convert, message)
            when (p.id) {
                "pmsl_gfs" -> with(GfsMessage(if (rrfs) "MSLET" else "MSLMA", "mean sea level"))
                "refc_gfs" -> with(GfsMessage("REFC", if (rrfs) SINGLE else "entire atmosphere"))
                // the hour's rain ("5-6 hour acc fcst") and the total since the run began ("0-6 hour acc fcst"), in place of the GFS's 6-hour bucket and day forms
                "apcp6_gfs" -> with(GfsMessage("APCP", "surface", "hour") { lead -> "${lead - 1}-$lead hour acc fcst" }, "apcp1_hourly", "Precipitation, last hour")
                "apcptot_gfs" -> with(GfsMessage("APCP", "surface", "total") { lead -> "0-$lead hour acc fcst" })
                else -> p
            }
        }
        val gust = GfsProduct("gust_hourly", "Wind gust", GfsCatalog.SURFACE, Style(Kind.Banded, Palettes.upperWind, hideBelow = 10.0, units = "kt", digits = 0), FloatMap { it * GfsCatalog.MS_TO_KNOTS }, GfsMessage("GUST", "surface"))
        // helicity: the strongest updraft helicity of the last hour (the model's own storm-rotation tracks: "5-6 hour max fcst") and the storm-relative helicity now
        fun uh(id: String, title: String, layer: String) = GfsProduct(id, title, GfsCatalog.SURFACE, Style(Kind.Banded, Palettes.updraftHelicity, hideBelow = 25.0, units = "m2/s2", digits = 0), FloatMap { it },
            GfsMessage("MXUPHL", layer, "uh") { lead -> "${lead - 1}-$lead hour max fcst" })
        fun srh(id: String, title: String, layer: String) = GfsProduct(id, title, GfsCatalog.SURFACE, Style(Kind.Banded, Palettes.helicity, hideBelow = 50.0, units = "m2/s2", digits = 0), FloatMap { it }, GfsMessage("HLCY", layer))
        val refc = own.first { it.id == "refc_gfs" }
        if (model.mpas != null) return mpasProducts(refc, uh(UH25, "Updraft Helicity, 2-5 km (max, last hour)", ""), uh("uh03_hourly", "Updraft Helicity, 0-3 km (max, last hour)", ""))
        // the composite reflectivity with the 2 to 5 km updraft helicity drawn over it as lines (the page loads both)
        val composite = GfsProduct(COMPOSITE_UH, "Composite Reflectivity + Updraft Helicity", GfsCatalog.SURFACE, refc.style, refc.convert, refc.message)
        // the 10 m wind: its speed from the u and v components (along the grid's axes; the speed does not depend on that), drawn with its barbs
        val wind10 = GfsProduct(WIND10, "10-m Wind", GfsCatalog.SURFACE, Style(Kind.Banded, Palettes.upperWind, hideBelow = 5.0, units = "kt", digits = 0), FloatMap { it }, null,
            messages = listOf(WIND10_U, WIND10_V), combine = { (u, v) -> FloatArray(u.size) { i -> kotlin.math.sqrt(u[i] * u[i] + v[i] * v[i]) * GfsCatalog.MS_TO_KNOTS } })
        // the model's own snowfall: the depth of snow fallen since the run began ("0-6 hour acc fcst", in meters, the same message in both models' files)
        val snowfall = GfsProduct("asnow_hourly", "Snowfall, total since the run began", GfsCatalog.SURFACE, own.first { it.id == "snod_gfs" }.style, FloatMap { it / 0.0254f }, GfsMessage("ASNOW", "surface", "total") { lead -> "0-$lead hour acc fcst" })
        return own + gust + wind10 + listOf(snowfall) + windProducts() + listOf(
            composite,
            uh(UH25, "Updraft Helicity, 2-5 km (max, last hour)", "5000-2000 m above ground"),
            uh("uh03_hourly", "Updraft Helicity, 0-3 km (max, last hour)", "3000-0 m above ground"),
            srh("srh3_hourly", "Storm-Relative Helicity, 0-3 km", "3000-0 m above ground"),
            srh("srh1_hourly", "Storm-Relative Helicity, 0-1 km", "1000-0 m above ground"),
        )
    }

    /** What the page offers of NSSL's MPAS runs: the storms. Each message is named by its [MpasField.id]; the strongest downdraft is shown as a speed. */
    private fun mpasProducts(refc: GfsProduct, uh25: GfsProduct, uh03: GfsProduct): List<GfsProduct> {
        fun named(p: GfsProduct, field: MpasField) = GfsProduct(p.id, p.title, p.group, p.style, p.convert, GfsMessage(field.id, "", field.id))
        val speed = siteStyle("wmax_04h_max_overlap_max", Style(Kind.Banded, units = "m/s", digits = 0))
        return listOf(
            refc, GfsProduct(COMPOSITE_UH, "Composite Reflectivity + Updraft Helicity", GfsCatalog.SURFACE, refc.style, refc.convert, refc.message),
            named(uh25, MpasField.UH25), named(uh03, MpasField.UH03),
            GfsProduct("wmax_hourly", "Strongest Updraft (max, last hour)", GfsCatalog.SURFACE, speed, FloatMap { it }, GfsMessage(MpasField.UPDRAFT.id, "", MpasField.UPDRAFT.id)),
            GfsProduct("wmin_hourly", "Strongest Downdraft (max, last hour)", GfsCatalog.SURFACE, speed, FloatMap { kotlin.math.abs(it) }, GfsMessage(MpasField.DOWNDRAFT.id, "", MpasField.DOWNDRAFT.id)),
        )
    }

    /**
     * The products of [run]: the model's list, less what the run's files lack. An RRFS run that writes only the sub-hourly files has no hour's rain, no 0-3 km updraft helicity
     * and no storm-relative helicity, and its 2-5 km updraft helicity is the value at the hour (UPHL), not the hour's maximum.
     */
    fun products(run: HourlyRun): List<GfsProduct> {
        val all = products(run.model).filter { !it.pressureFile || run.hasPressureFiles }
        if (run.model != HourlyModel.RRFS || run.hasHourlyFiles) return all
        val missing = setOf("apcp1_hourly", "uh03_hourly", "srh3_hourly", "srh1_hourly")
        return all.filter { it.id !in missing }.map { p ->
            if (p.id == UH25) GfsProduct(p.id, "Updraft Helicity, 2-5 km", p.group, p.style, p.convert, GfsMessage("UPHL", "5000-2000 m above ground")) else p
        }
    }

    fun byId(model: HourlyModel, id: String?) = products(model).firstOrNull { it.id == id }
}

/** Lists, downloads and decodes an hourly model's files over [http]: runs and hours from the bucket's listing, one field from its byte range. */
class HourlyRepository(private val http: Http, private val core: Core, private val store: GribStore = MemoryGribStore(), private val mpas: MpasSource? = null) {
    private val indexes = SyncCache<String, List<GribIndexEntry>>(24, accessOrder = true)

    /** The forecast hours the run has so far (a run is written hour by hour). Empty when the run is not there yet. */
    suspend fun leads(run: HourlyRun): List<Int> = leadsAndUploads(run).first

    /** [leads], with when each hour's file was uploaded (epoch seconds). */
    suspend fun leadsAndUploads(run: HourlyRun): Pair<List<Int>, Map<Int, Long>> {
        run.model.mpas?.let { m -> return (0..NsslMpas.lastHour(m)).toList() to emptyMap() }          // (a tar has no listing; a run is posted whole)
        val result = http.get("${run.model.bucket}/?list-type=2&max-keys=1000&prefix=${run.filesPrefix}")
        if (result.status != 200) return emptyList<Int>() to emptyMap()
        val xml = result.body.decodeToString()
        return parseHourlyLeads(xml).filter { it.second > 0 }.map { it.first } to parseHourlyUploads(xml)
    }

    /** Whether the file of [run]'s hour [lead] is in the bucket yet: the surface file, or the pressure-level one (a run writes its files hour by hour, and an RRFS run may list an hour before its pressure file). */
    suspend fun hasFile(run: HourlyRun, lead: Int, pressure: Boolean): Boolean {
        if (run.model.mpas != null) return !pressure && lead in 0..run.maxLead
        val key = (if (pressure) run.pressureKey(lead) else run.key(lead)) ?: return false
        return try {
            val head = http.get("${run.model.bucket}/?list-type=2&max-keys=1&prefix=$key")
            head.status == 200 && head.body.decodeToString().contains("<Key>")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
    }

    /** The newest runs ([count] of them, newest first) of [model] that have at least their first hour, looking back up to [lookBackHours] hours from [nowEpochSeconds]. */
    suspend fun listRuns(model: HourlyModel, nowEpochSeconds: Long, count: Int = 12, lookBackHours: Int = 36): List<HourlyRun> {
        model.mpas?.let { m ->
            // the runs NSSL still has (about three days of them): each asked for by its tar
            val source = mpas ?: return emptyList()
            return kotlinx.coroutines.coroutineScope {
                NsslMpas.lastRuns(nowEpochSeconds, 7).map { c -> async { try { c.takeIf { source.isPosted(m, it, nowEpochSeconds) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } } }
                    .mapNotNull { it.await() }.map { HourlyRun(model, cycleStart(it)) }
            }
        }
        val start = HourlyRun.atOrBefore(model, nowEpochSeconds)
        val found = ArrayList<HourlyRun>()
        var from = 0
        // asked a wave at a time, each wave all at once (one after another, a dozen answers took seconds on a phone); more waves only if runs are missing
        while (found.size < count && from < lookBackHours) {
            val wave = (from until minOf(lookBackHours, from + maxOf(count + 2, 14))).map { HourlyRun(model, start.epoch - it * 3600L) }
            val exists = kotlinx.coroutines.coroutineScope {
                wave.map { run ->
                    async {
                            // (hour 1: a run that has only written its hour 0 so far has nothing to show yet)
                        try {
                            val head = http.get("${model.bucket}/?list-type=2&max-keys=1&prefix=${run.key(1)}")
                            head.status == 200 && head.body.decodeToString().contains("<Key>")
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
                    }
                }.map { it.await() }
            }
            found += wave.filterIndexed { i, _ -> exists[i] }
            from += wave.size
        }
        return found.take(count)
    }

    /** [product] of [run] at forecast hour [lead], on the model's own Lambert grid, in the units its style shows (several messages are made into one, as the GFS page does). */
    suspend fun loadProduct(run: HourlyRun, lead: Int, product: GfsProduct, status: (String) -> Unit = {}): GridField {
        val planes = product.wanted.map { m -> val bytes = message(run, lead, m, product.pressureFile && m.level.endsWith(" mb"), status); status("Decoding ${m.variable}\u2026"); decode(run, bytes) }
        val first = planes.firstOrNull() ?: throw RefsException("that product has no message")
        return decoding {
            product.combine?.let { combine -> return@decoding GridField(first.grid, combine(planes.map { it.values })) }
            val values = first.values
            for (i in values.indices) values[i] = product.convert(values[i])
            GridField(first.grid, values)
        }
    }

    /**
     * The 10 m wind of [run] at hour [lead] for its barbs: u and v in m/s along the grid's axes (the HRRR and RRFS files keep them grid-relative, like the REFS files;
     * [WindProducts.compassDegrees] turns them to the compass). Null when the hour has none.
     */
    suspend fun loadWind10(run: HourlyRun, lead: Int): Pair<FloatArray, FloatArray>? = try {
        val u = decode(run, message(run, lead, HourlyCatalog.WIND10_U) {}).values
        val v = decode(run, message(run, lead, HourlyCatalog.WIND10_V) {}).values
        if (u.size == v.size) u to v else null
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    private suspend fun decode(run: HourlyRun, bytes: ByteArray): GridField = decoding {
        try { core.decodeGrib(bytes) } catch (e: Exception) { throw RefsException("could not decode the ${run.model.title} message: ${e.message}") }
    }

    /** The message's bytes: from the cache, or the file's index and then just its byte range. */
    private suspend fun message(run: HourlyRun, lead: Int, message: GfsMessage, pressure: Boolean = false, status: (String) -> Unit): ByteArray {
        run.model.mpas?.let { m ->
            status("Reading ${message.variable} from NSSL\u2026")
            return mpas?.message(m, run.cycle, lead, message) { n -> if (n % 5 == 0) status("Looking through NSSL's file\u2026 ($n)") }
                ?: throw RefsException("${run.model.title} ${run.label.substringAfter(' ')} has no such field for hour $lead, or it could not be read")
        }
        val url = if (pressure) "${run.model.bucket}/${run.pressureKey(lead) ?: throw RefsException("${run.label} has no pressure-level files")}" else run.url(lead)
        reading { store.get(url, message.key) }?.let { return it }
        val index = indexes.get(url) ?: run {
            status("Reading the GRIB index\u2026")
            val result = http.get("$url.idx")
            if (result.status != 200) throw RefsException("the ${run.model.title} index could not be read (HTTP ${result.status})")
            reading { parseGribIndex(result.body.decodeToString()) }.also { indexes.put(url, it) }
        }
        val (first, last) = findGfsMessage(index, message, lead) ?: throw RefsException("that hour has no ${message.variable} message")
        val end = last ?: throw RefsException("the last message of the file cannot be sized")
        status("Downloading ${message.variable} (${(end - first + 1) / 1000} kB)\u2026")
        val part = http.getRange(url, first, end)
        if ((part.status != 200 && part.status != 206) || part.body.isEmpty()) throw RefsException("the ${run.model.title} message could not be downloaded (HTTP ${part.status})")
        reading { store.put(url, message.key, part.body) }
        return part.body
    }
}
