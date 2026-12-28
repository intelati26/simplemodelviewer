package simplemodelview

import kotlinx.coroutines.CancellationException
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
)

/** A decoded frame and when its file was uploaded (null for a chunk the server never wrote). */
class Frame(val values: FloatArray, val fileTime: Long?)

class RefsException(message: String) : Exception(message)

/**
 * How far a run is with one product: [posted] of [total] times have their files on the server, the newest written at [lastFile] (so a [complete]
 * run was done then). A run still being written should have all of them about [expectedDone] (null when that cannot be told: nothing new for a
 * while, or the earlier run lacks the hour).
 */
data class RunProgress(val cycle: Cycle, val productId: String, val posted: Int, val total: Int, val lastFile: Long, val complete: Boolean, val expectedDone: Long? = null)

/** How many of the newest listed times are looked at for a file: the list of times runs a little ahead of the files. */
private const val LOOK_BACK = 8

/** A run with no new file for this long (seconds) has stalled or stopped short: no time is promised for it. */
private const val QUIET = 30 * 60L

/** The product a member's helicity is read from: the strongest 2 to 5 km updraft helicity of the four hours ending at the frame. */
const val MEMBER_HELICITY = "uh25_04h_max_overlap"

/** Reads SPC's REFS Zarr stores over [http], decoding with [core]. No state beyond small per-cycle caches. */
class RefsRepository(private val http: Http, private val core: Core) {
    /** Other models' fields at one valid time for the member-probability reflectivity product (NSSL's MPAS runs: see [PaintballLines.extraNames]); set by the app. */
    /** Which members of the reflectivity member probability to look at: [PaintballLines.BOTH], [PaintballLines.REFS_ONLY] or [PaintballLines.MPAS_ONLY]; set by the app. */
    var paintballWhich: () -> Int = { PaintballLines.SPC_ONLY }

    var paintballExtras: (suspend (Cycle, Long) -> List<FloatArray?>)? = null
    var extraMember: (suspend (Cycle, Long, Int) -> FloatArray?)? = null

    /** The same for the 4-hour maximum of the 2 to 5 km updraft helicity ([MEMBER_HELICITY]). */
    var extraHelicity: (suspend (Cycle, Long, Int) -> FloatArray?)? = null

    private val validTimes = SyncCache<String, List<Long>>()          // (the pages' coroutines run on several threads: SyncCache takes the reads and writes one at a time)
    private val memberNames = SyncCache<String, List<String>>()
    private val written = SyncCache<String, Long>()            // when a file was written, once it has been seen there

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
            reading { parseZMetadata(result.body.decodeToString()).toMutableMap() }
        } catch (e: IllegalStateException) {
            throw RefsException("unknown layout for ${cycle.label}: ${e.message}")
        } catch (e: Exception) {
            throw RefsException("the metadata for ${cycle.label} could not be read: ${e.message}")
        }
        // GREFS probabilities live in their own stores; a cycle without them (or a server hiccup) simply has no GREFS products
        val extras = listOf(StoreKind.GREFS4, StoreKind.GREFS24, StoreKind.REFSCT1, StoreKind.REFSCT4, StoreKind.REFSCT_FULL)
        for (kind in extras) {
            val extra = try { http.get(cycle.storeUrl(kind) + "/.zmetadata") } catch (e: Exception) { null }
            if (extra != null && extra.status == 200 && extra.body.isNotEmpty()) {
                try { arrays += reading { parseZMetadata(extra.body.decodeToString(), kind) } } catch (_: Exception) { }
            }
        }
        val products = reading { Catalog.build(arrays.values) }
        if (products.isEmpty()) throw RefsException("no products found in ${cycle.label}")
        return CycleStore(cycle, arrays, products)
    }

    /** Downloads and decodes one frame: field values on the grid (NaN where the server has no chunk). */
    suspend fun readFrame(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int): FloatArray =
        readFrameTimed(store, product, timeIndex, memberIndex).values

    /** Like [readFrame], with the time the server says the frame's file was uploaded. */
    suspend fun readFrameTimed(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int): Frame {
        WindProducts.planeLevel(product.id)?.let { return readWind(store, product, it, timeIndex) }
        PaintballLines.spec(product.id)?.let { return readPaintballLines(store, product, it, timeIndex) }
        if (product.id == CloudTotal.ID) return readCloudTotal(store, product, timeIndex)
        // a member after the store's own (the NSSL MPAS runs the app lists as more members of the reflectivity): read through the same hook as the member probability's
        if (product.hasMembers && memberIndex >= PaintballLines.STORE_MEMBERS) {
            val which = memberIndex - PaintballLines.STORE_MEMBERS
            val field = when (product.id) {
                "cref" -> extraAt(store, product, timeIndex, which)
                MEMBER_HELICITY -> try { validTimes(store, product).getOrNull(timeIndex)?.let { extraHelicity?.invoke(store.cycle, it, which) } }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                else -> null
            }
            return Frame(field ?: FloatArray(product.grid.cells) { Float.NaN }, if (field != null) cycleStart(store.cycle) else null)
        }
        val array = store.arrays.getValue(product.id)
        val index = if (product.hasMembers) listOf(memberIndex, timeIndex, 0, 0) else listOf(timeIndex, 0, 0)
        val cells = product.grid.cells
        val fetched = fetchChunk(store.cycle, array, index) ?: return Frame(FloatArray(cells) { Float.NaN }, null)
        return try {
            decoding { Frame(core.decodeFloats(fetched.body, array.dtype, array.compressed, cells), fetched.lastModified) }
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
            decoding { fetched.map { (array, chunk) -> core.decodeFloats(chunk!!.body, array.dtype, array.compressed, cells) } }
        } catch (e: Exception) {
            throw RefsException("could not decode ${product.id}: ${e.message}")
        }
        val packed = reading { if (stack) WindProducts.packStack(cells, planes[0], planes.subList(1, 7), planes.getOrNull(7)) else WindProducts.pack(cells, planes[0], planes[1], planes[2], planes.getOrNull(3)) }
        return Frame(packed, fetched[1].second?.lastModified)
    }

    /** One of the extra members by itself: through [extraMember] when it is set (it may wait longer than the probability's read), else out of the whole set. */
    private suspend fun extraAt(store: CycleStore, product: Product, timeIndex: Int, which: Int): FloatArray? {
        val hook = extraMember ?: return extrasAt(store, product, timeIndex).getOrNull(which)
        return try {
            val valid = validTimes(store, product).getOrNull(timeIndex) ?: return null
            hook(store.cycle, valid, which)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    private suspend fun extrasAt(store: CycleStore, product: Product, timeIndex: Int): List<FloatArray?> {
        val hook = paintballExtras ?: return emptyList()
        return try {
            val valid = validTimes(store, product).getOrNull(timeIndex) ?: return emptyList()
            hook(store.cycle, valid)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }

    /** Total cloud cover: the low, middle and high chunks of one time, combined (see [CloudTotal]); all NaN if one is missing. */
    private suspend fun readCloudTotal(store: CycleStore, product: Product, timeIndex: Int): Frame {
        val cells = product.grid.cells
        val fetched = coroutineScope {
            CloudTotal.sources.map { name -> async { store.arrays.getValue(name).let { a -> a to fetchChunk(store.cycle, a, listOf(timeIndex, 0, 0)) } } }.awaitAll()
        }
        if (fetched.any { it.second == null }) return Frame(FloatArray(cells) { Float.NaN }, null)
        val layers = try { decoding { fetched.map { (a, chunk) -> core.decodeFloats(chunk!!.body, a.dtype, a.compressed, cells) } } } catch (e: Exception) { throw RefsException("could not decode ${product.id}: ${e.message}") }
        return Frame(reading { CloudTotal.total(layers[0], layers[1], layers[2]) }, fetched[0].second?.lastModified)
    }

    /** A paintball-contour product's frame: every member's chunk of one time, folded into the member bit mask (see [PaintballLines.mask]); all NaN if none is there. */
    private suspend fun readPaintballLines(store: CycleStore, product: Product, spec: PaintballLines.Spec, timeIndex: Int): Frame {
        val cells = product.grid.cells
        if (usesStoredPaintball(store, spec)) return readStoredPaintball(store, product, spec, timeIndex)
        if (spec.id == "pbl_cref" && paintballWhich() == PaintballLines.MPAS_ONLY)        // (the MPAS runs alone: no store member to read at all)
            return Frame(PaintballLines.withExtras(null, cells, extrasAt(store, product, timeIndex), spec.threshold, PaintballLines.MPAS_ONLY), cycleStart(store.cycle))
        val array = store.arrays.getValue(spec.source)
        val count = minOf(10, array.shape.first())
        val chunks = coroutineScope { (0 until count).map { m -> async { fetchChunk(store.cycle, array, listOf(m, timeIndex, 0, 0)) } }.awaitAll() }
        val fields = ArrayList<FloatArray>()
        try {
            for (chunk in chunks) fields += decoding { if (chunk == null) FloatArray(cells) { Float.NaN } else core.decodeFloats(chunk.body, array.dtype, array.compressed, cells) }
        } catch (e: Exception) {
            throw RefsException("could not decode ${product.id}: ${e.message}")
        }
        val extra = if (spec.id == "pbl_cref" && paintballWhich() != PaintballLines.SPC_ONLY) extrasAt(store, product, timeIndex) else emptyList()   // (SPC REFS is the store's ten alone: nothing more to read)
        return Frame(reading { PaintballLines.mask(fields, spec.threshold, extra).let { if (spec.id == "pbl_cref") PaintballLines.select(it, paintballWhich()) else it } }, chunks.firstNotNullOfOrNull { it?.lastModified })
    }

    /** The store's own paintball is read whenever the store has it, except for the MPAS runs alone (reflectivity): SPC's mask and, where it is there, SPC's own probability; the extra members are added to them. */
    private fun usesStoredPaintball(store: CycleStore, spec: PaintballLines.Spec): Boolean =
        spec.mask != null && store.arrays.containsKey(spec.mask) && (spec.threshold.isNaN() || paintballWhich() != PaintballLines.MPAS_ONLY)

    /**
     * A paintball-contour product made from the store's own paintball (SPC's percentile threshold per member: one chunk). The members that can run out of hours
     * ([PaintballLines.absentable]) have their own chunk looked at, so one with no data at this time is left out of the count and not counted as "below".
     */
    private suspend fun readStoredPaintball(store: CycleStore, product: Product, spec: PaintballLines.Spec, timeIndex: Int): Frame {
        val cells = product.grid.cells
        val paintball = store.arrays.getValue(spec.mask!!)
        val source = store.arrays[spec.source]
        val fieldArray = spec.field?.let { store.arrays[it] }
        val (stored, absent, probability) = coroutineScope {
            val a = async { fetchChunk(store.cycle, paintball, listOf(timeIndex, 0, 0)) }
            val b = async { absentMembers(store, product, spec, source, timeIndex) }
            val c = async { fieldArray?.let { f -> runCatching { fetchChunk(store.cycle, f, listOf(timeIndex, 0, 0)) }.getOrNull() } }
            Triple(a.await(), b.await(), c.await())
        }
        val values = if (stored == null) FloatArray(cells) { Float.NaN } else try { decoding { core.decodeFloats(stored.body, paintball.dtype, paintball.compressed, cells) } } catch (e: Exception) { throw RefsException("could not decode ${product.id}: ${e.message}") }
        val extra = if (spec.id == "pbl_cref" && paintballWhich() != PaintballLines.SPC_ONLY) extrasAt(store, product, timeIndex) else emptyList()
        val mask = reading { PaintballLines.fromStore(values, absent).let { if (extra.isEmpty()) it else PaintballLines.withExtras(it, cells, extra, spec.threshold, paintballWhich()) } }
        // SPC's own probability for the same frame, when it is written (it has been seen a frame behind the paintball): the lines are drawn from it, else from the members
        if (stored != null && probability != null && fieldArray != null) decoding { runCatching {
            val p = core.decodeFloats(probability.body, fieldArray.dtype, fieldArray.compressed, cells)
            val spc = FloatArray(cells) { val v = p[it]; if (v.isNaN()) 0f else v * 100f }
            PaintballLines.hold(mask, PaintballLines.addExtras(spc, mask, product.grid.columns, product.grid.rows))
        } }
        return Frame(mask, stored?.lastModified)
    }

    /**
     * The store members that have no data at this frame: only those past their last hour (see [PaintballLines.pastReach]) are asked about, with a one-byte request for the chunk's
     * size (an empty chunk is tiny, see [PaintballLines.EMPTY_CHUNK_BYTES]); a member that is not past its hour is there, with no request. When the server cannot say the size
     * the chunk is downloaded and looked at.
     */
    private suspend fun absentMembers(store: CycleStore, product: Product, spec: PaintballLines.Spec, source: ArrayInfo?, timeIndex: Int): List<Int> {
        val valid = validTimes(store, product).getOrNull(timeIndex) ?: return emptyList()
        val late = PaintballLines.pastReach((valid - store.cycle.epochSeconds) / 3600, spec.hours)
        if (late.isEmpty()) return emptyList()
        if (source == null) return late                      // (no member fields to look at: the table alone)
        val cells = product.grid.cells
        return coroutineScope {
            late.map { m ->
                async {
                    val index = listOf(m, timeIndex, 0, 0)
                    val url = "${store.cycle.storeUrl(source.kind)}/${source.path}/${chunkKey(index)}"
                    val answer = http.getRange(url, 0, 0)
                    val size = answer.size
                    when {
                        answer.status == 404 || answer.status == 403 -> m
                        (answer.status == 206 || answer.status == 200) && size != null -> if (size < PaintballLines.EMPTY_CHUNK_BYTES) m else null
                        else -> fetchChunk(store.cycle, source, index).let { c -> if (c == null || decoding { core.decodeFloats(c.body, source.dtype, source.compressed, cells).all { it.isNaN() } }) m else null }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** Downloads a frame's chunk without decoding it, so an HTTP cache has it for the loop. */
    suspend fun prefetchFrame(store: CycleStore, product: Product, timeIndex: Int, memberIndex: Int) {
        WindProducts.planeLevel(product.id)?.let { level ->
            val sources = if (level == WindProducts.STACK) WindProducts.stackSources() else WindProducts.sources(level).toList()
            val colorArray = WindProducts.parse(product.id)?.let { (l, c) -> WindProducts.colorSource(l, c) }
            for (name in sources + listOfNotNull(colorArray)) fetchChunk(store.cycle, store.arrays.getValue(name), listOf(timeIndex, 0, 0))
            return
        }
        if (product.id == CloudTotal.ID) { for (name in CloudTotal.sources) fetchChunk(store.cycle, store.arrays.getValue(name), listOf(timeIndex, 0, 0)); return }
        PaintballLines.spec(product.id)?.let { spec ->
            val source = store.arrays[spec.source]
            if (spec.id == "pbl_cref" && paintballWhich() == PaintballLines.MPAS_ONLY) return          // (no file of the store is read)
            if (usesStoredPaintball(store, spec)) {
                fetchChunk(store.cycle, store.arrays.getValue(spec.mask!!), listOf(timeIndex, 0, 0))
                spec.field?.let { store.arrays[it] }?.let { runCatching { fetchChunk(store.cycle, it, listOf(timeIndex, 0, 0)) } }
                return
            }
            if (source != null) for (m in 0 until 10) fetchChunk(store.cycle, source, listOf(m, timeIndex, 0, 0))
            return
        }
        if (product.hasMembers && memberIndex >= PaintballLines.STORE_MEMBERS) return          // (an extra member has no file of its own to warm)
        val array = store.arrays.getValue(product.id)
        fetchChunk(store.cycle, array, if (product.hasMembers) listOf(memberIndex, timeIndex, 0, 0) else listOf(timeIndex, 0, 0))
    }

    /** When the files of one time of [product] were written on the server (the latest of them; one byte of each is asked for), or null when one is not there. */
    suspend fun frameWritten(store: CycleStore, product: Product, timeIndex: Int): Long? {
        val level = WindProducts.planeLevel(product.id)
        val paintball = PaintballLines.spec(product.id)
        val names = when {
            level == WindProducts.STACK -> WindProducts.stackSources()
            level != null -> WindProducts.sources(level).toList()
            paintball != null -> listOf(paintball.mask?.takeIf { store.arrays.containsKey(it) } ?: paintball.source)
            product.id == CloudTotal.ID -> CloudTotal.sources
            else -> listOf(product.id)
        } + listOfNotNull(WindProducts.parse(product.id)?.let { (l, c) -> WindProducts.colorSource(l, c) })
        var latest: Long? = null
        for (name in names) {
            val array = store.arrays[name] ?: return null
            val onMask = paintball?.mask?.let { store.arrays.containsKey(it) } == true
            val index = if (!onMask && (paintball != null || level == null && product.hasMembers)) listOf(0, timeIndex, 0, 0) else listOf(timeIndex, 0, 0)
            val url = "${store.cycle.storeUrl(array.kind)}/${array.path}/${chunkKey(index)}"
            val time = written.get(url) ?: http.getRange(url, 0, 0).takeIf { (it.status == 206 || it.status == 200) && it.body.isNotEmpty() }?.lastModified?.also { written.put(url, it) } ?: return null
            latest = maxOf(latest ?: time, time)
        }
        return latest
    }

    /** The newest of the last few listed times of [product] that has its files, as (index, when written): the list of times can run ahead of the files. */
    private suspend fun newestWritten(store: CycleStore, product: Product, count: Int): Pair<Int, Long>? {
        for (index in count - 1 downTo maxOf(0, count - LOOK_BACK)) {
            val time = frameWritten(store, product, index)
            if (time != null) return index to time
        }
        return null
    }

    /** A run old enough to be finished: when its newest file of the product was written. */
    suspend fun finishedRun(store: CycleStore, productId: String): RunProgress? {
        val product = store.products.firstOrNull { it.id == productId } ?: return null
        val count = validTimes(store, product).size
        val (newest, at) = newestWritten(store, product, count) ?: return null
        return RunProgress(store.cycle, productId, newest + 1, count, at, complete = true)
    }

    /**
     * How far [store]'s run, which may still be being written, has got with the product [productId], judged against [before], a finished earlier run.
     * It is complete when it reaches the earlier run's last forecast hour. Otherwise it should be done at the newest file's time plus what the earlier
     * run took from the same forecast hour to its last one, so a run that started late is expected late.
     */
    suspend fun runProgress(store: CycleStore, before: CycleStore, productId: String, nowSeconds: Long): RunProgress? {
        val product = store.products.firstOrNull { it.id == productId } ?: return null
        val old = before.products.firstOrNull { it.id == productId } ?: return null
        val times = validTimes(store, product)
        val oldTimes = validTimes(before, old)
        if (oldTimes.isEmpty()) return null
        val (newest, at) = newestWritten(store, product, times.size) ?: return null
        val hour = times[newest] - store.cycle.epochSeconds
        val complete = hour >= oldTimes.last() - before.cycle.epochSeconds
        var expected: Long? = null
        val same = oldTimes.indexOfFirst { it - before.cycle.epochSeconds == hour }
        if (!complete && same >= 0 && nowSeconds - at <= QUIET) {
            val then = frameWritten(before, old, same)
            val end = frameWritten(before, old, oldTimes.lastIndex)
            if (then != null && end != null && end >= then) expected = at + (end - then)
        }
        return RunProgress(store.cycle, productId, newest + 1, if (complete) times.size else maxOf(oldTimes.size, times.size), at, complete, expected)
    }

    /** Valid times (epoch seconds, NaN-free) of a product's time dimension; cached per cycle. */
    suspend fun validTimes(store: CycleStore, product: Product): List<Long> {
        val name = product.timeDimension ?: return emptyList()
        val array = store.arrays[name] ?: return emptyList()
        val count = array.shape.firstOrNull() ?: 0
        // (the count is part of the key: a run that is still being written has more hours each time its metadata is read, and the list kept for fewer would hide them)
        val key = store.cycle.storeUrl(array.kind) + "/" + name + "#" + count
        validTimes.get(key)?.let { return it }
        val chunk = maxOf(1, array.chunks.firstOrNull() ?: 1)
        // every time value is its own tiny file: fetch them a few at a time instead of one after another
        val gate = Semaphore(16)
        val chunks = (0 until (count + chunk - 1) / chunk)
        val values = coroutineScope {
            chunks.map { i ->
                async {
                    gate.withPermit {
                        val raw = fetchChunk(store.cycle, array, listOf(i))?.body ?: return@withPermit null
                        val bytes = if (array.compressed) core.inflate(raw) else raw
                        (0 until minOf(chunk, count - i * chunk)).map { k -> readTime(bytes, k * 8, array.dtype) }
                    }
                }
            }.awaitAll()
        }
        // a run that is being written may have an hour's time missing for a moment: the hours before it are used, and the list is asked for again next time
        val whole = values.takeWhile { it != null }.filterNotNull()
        if (whole.isEmpty() && count > 0) throw RefsException("no time chunk $name/0")
        if (whole.size == values.size) validTimes.put(key, whole.flatten())
        return whole.flatten()
    }

    /** Member names (paintball bit order) for 4-D products; empty when the store has none. */
    suspend fun members(store: CycleStore): List<String> {
        val array = store.arrays["member"] ?: return emptyList()
        val key = store.cycle.storeUrl
        memberNames.get(key)?.let { return it }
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
        memberNames.put(key, names)
        return names
    }

    /** Chunk bytes, or null for a chunk the server has not written (404 / 403, or still empty: treated as the fill value). */
    private class Fetched(val body: ByteArray, val lastModified: Long?)

    private suspend fun fetchChunk(cycle: Cycle, array: ArrayInfo, index: List<Int>): Fetched? {
        val url = "${cycle.storeUrl(array.kind)}/${array.path}/${chunkKey(index)}"
        val result = http.get(url)
        return when (result.status) {
            // (the server makes a file before it writes it: for some seconds an hour of a new run is there with nothing in it, which is not written yet)
            200 -> if (result.body.isEmpty()) null else Fetched(result.body, result.lastModified)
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

