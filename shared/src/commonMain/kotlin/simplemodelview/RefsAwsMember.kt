package simplemodelview

/**
 * One member of the full REFS from NOAA's open data on AWS (`noaa-rrfs-ops-pds`, `rrfsens.<day>/<HH>/m00N/`), for the member SPC's store leaves out: SPC's ten
 * hold REFS M01, M02, M03 and M05, the bucket holds all five (docs/refs-products.md). The composite reflectivity is the first message of a member's file
 * (about 0.6 MB of a 50 MB file), found by the file's `.idx` and read by byte range, on the REFS grid.
 */
class RefsAwsMember(private val http: Http, private val core: Core, private val now: () -> Long = ::nowSeconds) {
    private val fields = SyncCache<String, FloatArray>(8, accessOrder = true)
    /** Hours that were not there (or could not be read), until when they are not asked for again: a loop asks every frame, and a run still being written fills in within minutes. */
    private val misses = SyncCache<String, Long>(64, accessOrder = true)

    fun url(cycle: Cycle, member: Int, lead: Int): String {
        fun two(n: Int) = n.toString().padStart(2, '0')
        val day = "${cycle.year}${two(cycle.month)}${two(cycle.day)}"
        val m = "m" + member.toString().padStart(3, '0')
        return "$BUCKET/rrfsens.$day/${two(cycle.hour)}/$m/rrfs.t${two(cycle.hour)}z.$m.2dfldnomads.3km.f${lead.toString().padStart(3, '0')}.conus.grib2"
    }

    /** The composite reflectivity (dBZ) of [member] at forecast hour [lead] of [cycle]; null when the hour is not there (not written yet, or past the run), or is on another grid. */
    suspend fun compositeReflectivity(cycle: Cycle, member: Int, lead: Int): FloatArray? {
        if (lead < 0 || lead > 60) return null
        val url = url(cycle, member, lead)
        fields.get(url)?.let { return it }
        if ((misses.get(url) ?: 0L) > now()) return null
        val found = try { read(url) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { misses.put(url, now() + ERROR_WAIT); return null }
        if (found == null) misses.put(url, now() + MISS_WAIT) else fields.put(url, found)
        return found
    }

    private suspend fun read(url: String): FloatArray? {
        val index = http.get("$url.idx").takeIf { it.status == 200 }?.let { parseGribIndex(it.body.decodeToString()) } ?: return null
        val at = index.indexOfFirst { it.variable == "REFC" }
        if (at < 0) return null
        val end = index.getOrNull(at + 1)?.offset?.minus(1) ?: return null
        val part = http.getRange(url, index[at].offset, end)
        if ((part.status != 200 && part.status != 206) || part.body.isEmpty()) return null
        val field = core.decodeGrib(part.body)
        if (field.grid.cells != REFS_CELLS) return null
        return field.values
    }

    companion object {
        /** Seconds a missing hour is left alone (not written yet), and one that failed to read (a bad connection). */
        const val MISS_WAIT = 300L
        const val ERROR_WAIT = 60L
        const val BUCKET = "https://noaa-rrfs-ops-pds.s3.amazonaws.com"
        /** The REFS grid, 1799 x 1059 (the store's, and the member files'). */
        const val REFS_CELLS = 1799 * 1059
    }
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun nowSeconds(): Long = kotlin.time.Clock.System.now().epochSeconds
