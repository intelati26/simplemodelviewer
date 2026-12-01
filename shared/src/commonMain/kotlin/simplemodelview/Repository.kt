package simplemodelview

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One opened cycle: its arrays, the displayable products and the small coordinate arrays (times, members). */
class CycleStore(
    val cycle: Cycle,
    val arrays: Map<String, ArrayInfo>,
    val products: List<Product>,
    /** When the run's metadata file was last written on the server: the run is complete about then (epoch seconds). */
    val metadataTime: Long? = null,
)

/** A decoded frame and when its file was uploaded (null for a chunk the server never wrote). */
class Frame(val values: FloatArray, val fileTime: Long?)

class RefsException(message: String) : Exception(message)

/** Reads SPC's REFS Zarr stores over [http], decoding with [core]. No state beyond small per-cycle caches. */
class RefsRepository(private val http: Http, private val core: Core) {
    private val validTimes = HashMap<String, List<Long>>()
    private val memberNames = HashMap<String, List<String>>()

    /** The newest cycles that exist (probes `.zgroup`, newest first). [nowEpochSeconds] is the current UTC time. */
    suspend fun findCycles(nowEpochSeconds: Long, wanted: Int = 8): List<Cycle> {
        val days = nowEpochSeconds / 86400
        val z = days + 719468
        val era = z / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + (if (m <= 2) 1 else 0)).toInt()
        val hour = (nowEpochSeconds % 86400 / 3600).toInt()
        return findCycles(Cycle.latestAtOrBefore(y, m, d, hour), wanted) { http.exists(it) }
    }

    suspend fun open(cycle: Cycle): CycleStore {
        val result = http.get(cycle.storeUrl + "/.zmetadata")
        if (result.status != 200 || result.body.isEmpty())
            throw RefsException("no Zarr metadata for ${cycle.label} (HTTP ${result.status})")
        val arrays = try {
            parseZMetadata(result.body.decodeToString()).toMutableMap()
        } catch (e: IllegalStateException) {
            throw RefsException("unknown layout for ${cycle.label}: ${e.message}")
        } catch (e: Exception) {
            throw RefsException("the metadata for ${cycle.label} could not be read: ${e.message}")
        }
        // GREFS probabilities live in their own stores; a cycle without them (or a server hiccup) simply has no GREFS products
        val extras = listOf(StoreKind.GREFS4) + (if (cycle.hasLongRange) listOf(StoreKind.GREFS24) else emptyList()) +
            listOf(StoreKind.REFSCT1, StoreKind.REFSCT4, StoreKind.REFSCT_FULL)
        for (kind in extras) {
            val extra = try { http.get(cycle.storeUrl(kind) + "/.zmetadata") } catch (e: Exception) { null }
            if (extra != null && extra.status == 200 && extra.body.isNotEmpty()) {
                try { arrays += parseZMetadata(extra.body.decodeToString(), kind) } catch (_: Exception) { }
            }
        }
        val products = Catalog.build(arrays.values)
        if (products.isEmpty()) throw RefsException("no products found in ${cycle.label}")
        return CycleStore(cycle, arrays, products, result.lastModified)
    }

    /** Downloads and decodes one frame: field values on the grid (NaN where the server has no chunk). */
    suspend fun readFrame(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int): FloatArray =
        readFrameTimed(store, product, timeIndex, memberIndex).values

    /** Like [readFrame], with the time the server says the frame's file was uploaded. */
    suspend fun readFrameTimed(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int): Frame {
        WindProducts.planeLevel(product.id)?.let { return readWind(store, product, it, timeIndex) }
        PaintballLines.spec(product.id)?.let { return readPaintballLines(store, product, it, timeIndex) }
        val array = store.arrays.getValue(product.id)
        val index = if (product.hasMembers) listOf(memberIndex, timeIndex, 0, 0) else listOf(timeIndex, 0, 0)
        val cells = product.grid.cells
        val fetched = fetchChunk(store.cycle, array, index) ?: return Frame(FloatArray(cells) { Float.NaN }, null)
        return try {
            Frame(core.decodeFloats(fetched.body, array.dtype, array.compressed, cells), fetched.lastModified)
        } catch (e: Exception) {
            throw RefsException("could not decode ${product.id}: ${e.message}")
        }
    }

    /** A wind product's frame: the height, u and v chunks of one time, fetched together and packed (see [WindProducts.pack]); all NaN if one is missing. */
    private suspend fun readWind(store: CycleStore, product: Product, level: Int, timeIndex: Int): Frame {
        val cells = product.grid.cells
        val stack = level == WindProducts.STACK
        val sources = if (stack) WindProducts.stackSources() else WindProducts.sources(level).toList()
        val colorArray = WindProducts.parse(product.id)?.let { (l, c) -> WindProducts.colorSource(l, c) }      // a color field is fetched with the others
        val fetched = coroutineScope {
            (sources + listOfNotNull(colorArray)).map { name -> async { store.arrays.getValue(name).let { a -> a to fetchChunk(store.cycle, a, listOf(timeIndex, 0, 0)) } } }.awaitAll()
        }
        if (fetched.any { it.second == null }) return Frame(FloatArray(cells * (if (stack) WindProducts.STACK_PLANES else WindProducts.PLANES)) { Float.NaN }, null)
        val planes = try {
            fetched.map { (array, chunk) -> core.decodeFloats(chunk!!.body, array.dtype, array.compressed, cells) }
        } catch (e: Exception) {
            throw RefsException("could not decode ${product.id}: ${e.message}")
        }
        val packed = if (stack) WindProducts.packStack(cells, planes[0], planes.subList(1, 7), planes.getOrNull(7)) else WindProducts.pack(cells, planes[0], planes[1], planes[2], planes.getOrNull(3))
        return Frame(packed, fetched[1].second?.lastModified)
    }

    /** A paintball-contour product's frame: every member's chunk of one time, folded into the member bit mask (see [PaintballLines.mask]); all NaN if none is there. */
    private suspend fun readPaintballLines(store: CycleStore, product: Product, spec: PaintballLines.Spec, timeIndex: Int): Frame {
        val cells = product.grid.cells
        val array = store.arrays.getValue(spec.source)
        val count = minOf(10, array.shape.first())
        val chunks = coroutineScope { (0 until count).map { m -> async { fetchChunk(store.cycle, array, listOf(m, timeIndex, 0, 0)) } }.awaitAll() }
        val fields = ArrayList<FloatArray>()
        try {
            for (chunk in chunks) fields += if (chunk == null) FloatArray(cells) { Float.NaN } else core.decodeFloats(chunk.body, array.dtype, array.compressed, cells)
        } catch (e: Exception) {
            throw RefsException("could not decode ${product.id}: ${e.message}")
        }
        return Frame(PaintballLines.mask(fields, spec.threshold), chunks.firstNotNullOfOrNull { it?.lastModified })
    }

    /** Downloads a frame's chunk without decoding it, so an HTTP cache has it for the loop. */
    suspend fun prefetchFrame(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int) {
        WindProducts.planeLevel(product.id)?.let { level ->
            val sources = if (level == WindProducts.STACK) WindProducts.stackSources() else WindProducts.sources(level).toList()
            val colorArray = WindProducts.parse(product.id)?.let { (l, c) -> WindProducts.colorSource(l, c) }
            for (name in sources + listOfNotNull(colorArray)) fetchChunk(store.cycle, store.arrays.getValue(name), listOf(timeIndex, 0, 0))
            return
        }
        PaintballLines.spec(product.id)?.let { spec ->
            val source = store.arrays.getValue(spec.source)
            for (m in 0 until 10) fetchChunk(store.cycle, source, listOf(m, timeIndex, 0, 0))
            return
        }
        val array = store.arrays.getValue(product.id)
        fetchChunk(store.cycle, array, if (product.hasMembers) listOf(memberIndex, timeIndex, 0, 0) else listOf(timeIndex, 0, 0))
    }

    /** Valid times (epoch seconds, NaN-free) of a product's time dimension; cached per cycle. */
    suspend fun validTimes(store: CycleStore, product: Product): List<Long> {
        val name = product.timeDimension ?: return emptyList()
        val array = store.arrays[name] ?: return emptyList()
        val count = array.shape.firstOrNull() ?: 0
        // (the count is part of the key: a run that is still being written has more hours each time its metadata is read, and the list kept for fewer would hide them)
        val key = store.cycle.storeUrl(array.kind) + "/" + name + "#" + count
        validTimes[key]?.let { return it }
        val chunk = maxOf(1, array.chunks.firstOrNull() ?: 1)
        // every time value is its own tiny file: fetch them a few at a time instead of one after another
        val gate = Semaphore(16)
        val chunks = (0 until (count + chunk - 1) / chunk)
        val values = coroutineScope {
            chunks.map { i ->
                async {
                    gate.withPermit {
                        val raw = fetchChunk(store.cycle, array, listOf(i))?.body ?: throw RefsException("no time chunk $name/$i")
                        val bytes = if (array.compressed) core.inflate(raw) else raw
                        (0 until minOf(chunk, count - i * chunk)).map { k -> readTime(bytes, k * 8, array.dtype) }
                    }
                }
            }.awaitAll().flatten()
        }
        validTimes[key] = values
        return values
    }

    /** Member names (paintball bit order) for 4-D products; empty when the store has none. */
    suspend fun members(store: CycleStore): List<String> {
        val array = store.arrays["member"] ?: return emptyList()
        val key = store.cycle.storeUrl
        memberNames[key]?.let { return it }
        val raw = fetchChunk(store.cycle, array, listOf(0))?.body ?: return emptyList()
        val bytes = if (array.compressed) core.inflate(raw) else raw
        val chars = array.dtype.drop(2).toIntOrNull() ?: return emptyList()
        val names = (0 until array.shape[0]).map { m ->
            val sb = StringBuilder()
            for (c in 0 until chars) {
                val at = (m * chars + c) * 4
                if (at + 4 > bytes.size) break
                val code = u32(bytes, at)
                if (code == 0) break
                sb.append(if (code < 128) code.toChar() else '?')
            }
            sb.toString()
        }
        memberNames[key] = names
        return names
    }

    /** Chunk bytes, or null for a chunk the server never wrote (404 / 403: treated as the fill value). */
    private class Fetched(val body: ByteArray, val lastModified: Long?)

    private suspend fun fetchChunk(cycle: Cycle, array: ArrayInfo, index: List<Int>): Fetched? {
        val url = "${cycle.storeUrl(array.kind)}/${array.path}/${chunkKey(index)}"
        var result = http.get(url)
        if (result.status != 200 && result.status != 404 && result.status != 403) result = http.get(url)   // one retry
        return when (result.status) {
            200 -> if (result.body.isEmpty()) throw RefsException("empty chunk ${array.name}/${chunkKey(index)}") else Fetched(result.body, result.lastModified)
            404, 403 -> null
            else -> throw RefsException("chunk ${array.name}/${chunkKey(index)} could not be downloaded (HTTP ${result.status})")
        }
    }

    private fun u32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8) or ((b[at + 2].toInt() and 255) shl 16) or ((b[at + 3].toInt() and 255) shl 24)

    private fun readTime(b: ByteArray, at: Int, dtype: String): Long {
        var bits = 0L
        for (k in 7 downTo 0) bits = (bits shl 8) or (b[at + k].toLong() and 255)
        return if (dtype.contains("f")) Double.fromBits(bits).toLong() else bits
    }
}

