package simplemodelview

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The surface fields drawn under the radar on the MRMS page: the 2 m temperature as a translucent fill and the 2 m dewpoint as lines, from NOAA's
 * Real-Time Mesoscale Analysis (rapid update: every 15 minutes, 2.5 km, posted about 15 minutes after its time), or, when no analysis is there, the
 * National Blend of Models' forecast for the nearest hour (same grid). Values are kept in degrees C.
 *
 * Drawing order and priority: the radar first, then its overlays, then the temperature fill, then the dewpoint lines; each layer is shown as soon as it is ready.
 */
object Underlay {
    /** The MRMS product whose temperature colors (and F / C units) the fill uses. */
    const val TEMP_STYLE = "Model_SurfaceTemp_00.50"

    /** How opaque the temperature fill is: the radar goes over it, and the map should still read through it. */
    const val FILL_OPACITY = 0.55

    /** How far back from a radar scan an analysis is looked for (15-minute steps). */
    const val LOOKBACK_SECONDS = 3600L

    /** What the barbs over the radar show: nothing, the 10 m wind, or the wind with a red barb under each for how much the gust exceeds it. */
    val BARBS = listOf("off" to "Off", "wind" to "Wind", "gust" to "Gust", "moving" to "Moving")

    /** The analysis fields the fill can be: every one of the analysis page ([AnalysisCatalog]), the temperature first. */
    const val DEFAULT_FILL = "t2m_anl"

    /**
     * A wind planes array (the layout of the wind products: [WindProducts.U] eastward, [WindProducts.V] northward, in knots) from the analysis'
     * direction (degrees the wind blows from, clockwise from true north) and speed (m/s: the wind's, or the gust's). Missing where either is.
     */
    fun windPlanes(fromDegrees: FloatArray, metersPerSecond: FloatArray): FloatArray {
        val cells = minOf(fromDegrees.size, metersPerSecond.size)
        val out = FloatArray(cells * WindProducts.PLANES) { Float.NaN }
        for (i in 0 until cells) {
            val kt = metersPerSecond[i] * 1.9438445f
            val from = fromDegrees[i] * (kotlin.math.PI / 180.0)
            if (kt.isNaN() || from.isNaN()) continue
            out[cells * WindProducts.U + i] = (-kt * kotlin.math.sin(from)).toFloat()
            out[cells * WindProducts.V + i] = (-kt * kotlin.math.cos(from)).toFloat()
        }
        return out
    }

    /** Wind planes (the wind products' layout, knots) from a speed in knots and the direction it blows from, in degrees from true north (the NBM's speed and WDIR). */
    fun windPlanesKnots(fromDegrees: FloatArray, knots: FloatArray): FloatArray {
        val cells = minOf(fromDegrees.size, knots.size)
        return windPlanes(fromDegrees, FloatArray(cells) { knots[it] / 1.9438445f })
    }

    /** Wind planes (the wind products' layout, knots) from u and v in m/s, in whatever frame they come in (the hourly models': the grid's axes). */
    fun componentPlanes(u: FloatArray, v: FloatArray): FloatArray {
        val cells = minOf(u.size, v.size)
        val out = FloatArray(cells * WindProducts.PLANES) { Float.NaN }
        for (i in 0 until cells) {
            out[cells * WindProducts.U + i] = u[i] * 1.9438445f
            out[cells * WindProducts.V + i] = v[i] * 1.9438445f
        }
        return out
    }

    /** The dewpoint lines: every 10 F (5 C), the 60 F (15 C) line heavier (the moisture that matters for storms), in green. */
    fun dewpointSpec(celsius: Boolean) =
        if (celsius) ContourSpec(5.0, boldEvery = 1000.0, boldBase = 15.0, color = 0x0E6B2A, smoothing = 4) else ContourSpec(10.0, boldEvery = 1000.0, boldBase = 60.0, color = 0x0E6B2A, smoothing = 4)

    /** The temperature lines: every 10 F (5 C), the freezing line heavier, in red. */
    fun temperatureSpec(celsius: Boolean) =
        if (celsius) ContourSpec(5.0, boldEvery = 1000.0, boldBase = 0.0, color = 0xB3261E, smoothing = 4)
        else ContourSpec(10.0, boldEvery = 1000.0, boldBase = 32.0, color = 0xB3261E, smoothing = 4, fixed = FAHRENHEIT_LEVELS)

    /** Every 10 F and the freezing line (32 F is not a multiple of 10, so the plain interval never drew it). */
    val FAHRENHEIT_LEVELS: List<Double> = ((-60..130 step 10).map { it.toDouble() } + 32.0).sorted()

    /**
     * The radar widget's temperature lines: only freezing (heavier), 50 F and 90 F, smoothed more, so a glance at a small picture is not a field of little rings
     * where the analysis wanders about one level (owner, 2026-12-11).
     */
    fun widgetTemperatureSpec() = ContourSpec(10.0, boldEvery = 1000.0, boldBase = 32.0, color = 0xB3261E, smoothing = 12, fixed = listOf(32.0, 50.0, 90.0))

    /** The relative humidity lines: every 10 %, the 50 % and 100 % lines heavier, in blue. */
    fun humiditySpec() = ContourSpec(10.0, boldEvery = 50.0, boldBase = 0.0, color = 0x1F5FBF, smoothing = 6)   // humidity is rough: smoothed more, so the lines read as areas

    /** Relative humidity (%, 0 to 100) from the temperature and dewpoint in degrees C (the Magnus formula); NaN where either is missing. */
    fun relativeHumidity(tempC: Float, dewC: Float): Float {
        if (tempC.isNaN() || dewC.isNaN()) return Float.NaN
        val rh = 100.0 * kotlin.math.exp(17.625 * dewC / (243.04 + dewC) - 17.625 * tempC / (243.04 + tempC))
        return rh.coerceIn(0.0, 100.0).toFloat()
    }

    /** [relativeHumidity] over two fields of the same size. */
    fun relativeHumidity(tempC: FloatArray, dewC: FloatArray): FloatArray = FloatArray(minOf(tempC.size, dewC.size)) { relativeHumidity(tempC[it], dewC[it]) }
}

/** NOAA's Real-Time Mesoscale Analysis, rapid update, on AWS: one file every 15 minutes with an `.idx`. */
object RtmaBucket {
    const val URL = "https://noaa-rtma-pds.s3.amazonaws.com"

    /** The analysis file of the rapid-update RTMA for [epoch] (rounded down to the quarter hour). */
    fun analysisUrl(epoch: Long): String {
        val t = epoch - floorMod(epoch, 900L)
        val c = civilFromEpoch(t)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "$URL/rtma2p5_ru.${c[0]}${two(c[1])}${two(c[2])}/rtma2p5_ru.t${two(c[3])}${two(c[4])}z.2dvaranl_ndfd.grb2"
    }

    /** The analysis times tried for a scan at [validTime]: its quarter hour, then each earlier one back to [Underlay.LOOKBACK_SECONDS]. */
    fun candidates(validTime: Long): List<Long> {
        val first = validTime - floorMod(validTime, 900L)
        return (0..(Underlay.LOOKBACK_SECONDS / 900L).toInt()).map { first - it * 900L }
    }
}

/** The NBM files tried for a scan at [validTime] when there is no analysis: the hour nearest it, from the runs 1 to 6 hours before (the 1-hour forecast first). */
fun nbmFallbacks(validTime: Long): List<Pair<String, Int>> {
    val hour = (validTime + 1800L) - floorMod(validTime + 1800L, 3600L)
    return (1..6).map { lead ->
        val run = hour - lead * 3600L
        val c = civilFromEpoch(run)
        fun two(n: Int) = n.toString().padStart(2, '0')
        val h = two(c[3])
        "${NbmGribBucket.URL}/blend.${c[0]}${two(c[1])}${two(c[2])}/$h/core/blend.t${h}z.core.f${lead.toString().padStart(3, '0')}.co.grib2" to lead
    }
}

/** Which surface file a scan uses: its [url], when it is valid, its index, and what to call it ("RTMA 23:30", "NBM 00:00, 1 h forecast"). */
class SurfacePick(val url: String, val valid: Long, val index: List<GribIndexEntry>, val rtma: Boolean, val lead: Int) {
    val label: String get() = if (rtma) "RTMA ${formatClock(valid)}" else "NBM ${formatClock(valid)} (${lead} h fcst)"
}

/**
 * The surface analysis for the MRMS page: picks the file for a scan (the newest RTMA analysis at or before it, else NBM) and gets its 2 m temperature and
 * dewpoint: only those messages are downloaded (byte ranges, from the file's index), kept in [store] like the other GRIB messages, and decoded on demand.
 */
class SurfaceRepository(private val http: Http, private val core: Core, private val store: GribStore = MemoryGribStore()) {
    private val LAST_MESSAGE_BYTES = 16L * 1024 * 1024
    private val lock = Mutex()
    private val indexes = LinkedHashMap<String, List<GribIndexEntry>>(32, 0.75f, true)
    private val missing = HashMap<String, Long>()          // url -> when its index was not there (tried again after a while: it may just not be posted yet)

    private val tmp = GribField("TMP", "2 m above ground")
    private val dpt = GribField("DPT", "2 m above ground")

    /** The file for a scan at [validTime], or null when there is neither an analysis in the last hour nor an NBM forecast for its hour. */
    suspend fun pick(validTime: Long, nowEpoch: Long): SurfacePick? {
        for (t in RtmaBucket.candidates(validTime)) {
            if (t > nowEpoch) continue
            val url = RtmaBucket.analysisUrl(t)
            index(url, nowEpoch)?.let { return SurfacePick(url, t, it, rtma = true, lead = 0) }
        }
        val hour = (validTime + 1800L) - floorMod(validTime + 1800L, 3600L)
        for ((url, lead) in nbmFallbacks(validTime)) {
            index(url, nowEpoch)?.let { return SurfacePick(url, hour, it, rtma = false, lead = lead) }
        }
        return null
    }

    private suspend fun index(url: String, nowEpoch: Long): List<GribIndexEntry>? {
        lock.withLock {
            indexes[url]?.let { return it }
            missing[url]?.let { if (nowEpoch - it < 180) return null }
        }
        val result = try { http.get("$url.idx") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        val parsed = if (result?.status == 200) reading { parseGribIndex(result.body.decodeToString()) }.takeIf { it.isNotEmpty() } else null
        lock.withLock {
            if (parsed != null) { indexes[url] = parsed; missing.remove(url); while (indexes.size > 48) indexes.remove(indexes.keys.first()) }
            else if (result != null) missing[url] = nowEpoch
        }
        return parsed
    }

    /** The 2 m temperature (C) of [pick] on its own grid. */
    suspend fun temperature(pick: SurfacePick): GridField = field(pick, tmp)

    /** The 2 m dewpoint (C) of [pick] on its own grid. */
    suspend fun dewpoint(pick: SurfacePick): GridField = field(pick, dpt)

    /**
     * The message [name] of [pick] ("WDIR", "GUST", "VIS", ...) as it is in the file (kelvins, m/s, meters), on its grid. Only an analysis has them: the
     * forecast that stands in when there is none gives the temperature and dewpoint alone.
     */
    suspend fun raw(pick: SurfacePick, name: String): GridField {
        if (!pick.rtma) throw RefsException("no $name without an analysis (the forecast standing in has only the temperature and dewpoint)")
        val bytes = message(pick, GribField(name, ""))
        return decoding { try { core.decodeGrib(bytes) } catch (e: Exception) { throw RefsException("could not decode the $name message: ${e.message}") } }
    }

    /** Downloads the temperature and dewpoint of [pick] (a loop's prefetch), and the messages [also] of an analysis, without decoding them. */
    suspend fun prefetch(pick: SurfacePick, also: List<String> = emptyList()) {
        message(pick, tmp); message(pick, dpt)
        if (pick.rtma) for (name in also) message(pick, GribField(name, ""))
    }

    private suspend fun field(pick: SurfacePick, f: GribField): GridField {
        val bytes = message(pick, f)
        return decoding {
            val decoded = try { core.decodeGrib(bytes) } catch (e: Exception) { throw RefsException("could not decode the ${f.variable} message: ${e.message}") }
            val v = decoded.values
            for (i in v.indices) v[i] = v[i] - 273.15f
            GridField(decoded.grid, v)
        }
    }

    private suspend fun message(pick: SurfacePick, f: GribField): ByteArray {
        val name = f.variable
        store.get(pick.url, name)?.let { return it }
        val time = if (pick.rtma) "anl" else "${pick.lead} hour fcst"
        val at = pick.index.indexOfFirst { it.variable == f.variable && (f.level.isEmpty() || it.level == f.level) && it.time == time && it.extra.isEmpty() }
        if (at < 0) throw RefsException("no $name message in ${pick.label}")
        val first = pick.index[at].offset
        val next = pick.index.getOrNull(at + 1)
        val last = if (next != null) next.offset - 1 else first + LAST_MESSAGE_BYTES - 1      // (the file's last message: asked for generously, the server stops at the end)
        val part = http.getRange(pick.url, first, last)
        if ((part.status != 200 && part.status != 206) || (next != null && part.body.size.toLong() != last - first + 1)) throw RefsException("the $name message could not be downloaded (HTTP ${part.status})")
        store.put(pick.url, name, part.body)
        return part.body
    }
}
