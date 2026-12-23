package simplemodelview

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The AIFS fields the GFS page offers. The names start as the contour rules expect (z500, z850, pmsl), so lines are drawn as for the other models. */
object AifsCatalog {
    private fun height(level: Int, low: Double, high: Double) = GfsProduct("z${level}_aifs", "$level mb Height (AIFS)", GfsCatalog.SURFACE,
        Style(Kind.Blended, Palettes.rainbow(low, high), units = "m", digits = 0), FloatMap { it }, GfsMessage("geopotential_height_${level}hpa", ""))

    /** [GfsMessage.variable] is the store's array name. */
    val products: List<GfsProduct> = listOf(
        height(500, 4920.0, 5940.0),
        height(850, 1100.0, 1650.0),
        GfsProduct("t850_aifs", "850 mb Temperature (AIFS)", GfsCatalog.SURFACE, Style(Kind.Blended, Palettes.temperature(false), units = "C", digits = 0), FloatMap { it }, GfsMessage("temperature_850hpa", "")),
        GfsProduct("pmsl_aifs", "Mean Sea-Level Pressure (AIFS)", GfsCatalog.SURFACE, Style(Kind.Blended, Palettes.rainbow(985.0, 1035.0), units = "hPa", digits = 0), FloatMap { it / 100f }, GfsMessage("pressure_reduced_to_mean_sea_level", "")),
        GfsProduct("t2m_aifs", "2-m Temperature (AIFS)", GfsCatalog.SURFACE, Style(Kind.Blended, Palettes.temperature(true), units = "F", digits = 0), FloatMap { it * 1.8f + 32f }, GfsMessage("temperature_2m", "")),
    )

    const val DEFAULT = "z500_aifs"
    const val CREDIT = "ECMWF AIFS via dynamical.org (CC BY 4.0)"
}

/** AIFS runs and fields in the shapes the GFS page uses. */
class AifsSource(private val http: Http, private val core: Core) {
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
        val plane = box.planes[lead]
        GfsGlobal(core.defineLatLonGrid(box.columns, box.rows, box.southLat, box.westLon, box.step, box.step), FloatArray(plane.size) { product.convert(plane[it]) })
    }

    companion object {
        const val VERSION = "aifs"
        const val BUCKET = "aifs:"
        fun owns(file: NbmFile) = file.bucketUrl == BUCKET
    }
}
