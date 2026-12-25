package simplemodelview

/**
 * NSSL's experimental MPAS runs (the NSSL data server, THREDDS): one plain tar a run and model, `<yymmddcc>_mpasrn.tar` and `<yymmddcc>_mpasht2.tar`, 00Z and 12Z, holding an
 * hour each as a gzipped GRIB2 file in no particular order. They are posted hours after the run (RN about 15, HT2 8 to 17), so they serve as a record to score against the
 * radar afterward, not as a live view. The grid is the REFS / HRRR one (Lambert, 1799 x 1059, 3 km), so a field needs no reprojection.
 */
enum class MpasModel(val id: String, val title: String) {
    RN("mpasrn", "MPAS-RN"),
    HT2("mpasht2", "MPAS-HT2"),
}

object NsslMpas {
    const val BASE = "https://data.nssl.noaa.gov/thredds/fileServer/FRDD/NSSL-MPAS"

    /** The most a member of a tar may be (an hour is about 130 MB unpacked, 90 MB gzipped): a header that says more is not believed. */
    const val MAX_MEMBER = 1536L * 1024 * 1024

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun stamp(c: Cycle) = "${c.year}${two(c.month)}${two(c.day)}${two(c.hour)}"

    fun tarUrl(model: MpasModel, c: Cycle): String = "$BASE/${c.year}/${stamp(c).substring(2)}_${model.id}.tar"

    /** The file of forecast hour [hour] in the tar (as the tar names it: `mpasrn_nssl_2026121712f24.grib2.gz`). */
    fun memberName(model: MpasModel, c: Cycle, hour: Int): String = "${model.id}_nssl_${stamp(c)}f${two(hour)}.grib2.gz"

    /** The runs NSSL makes: 00Z and 12Z. */
    fun isRun(c: Cycle) = c.hour == 0 || c.hour == 12

    /** When a run's tar is usually there: the run's start plus the model's usual delay (RN about 15 hours, HT2 8), so nothing is asked for before. */
    fun usuallyPostedBy(model: MpasModel, c: Cycle): Long = cycleStart(c) + (if (model == MpasModel.RN) 15 else 8) * 3600L

    /** The newest [count] runs (00Z and 12Z) whose tar may be posted by [now] (the earliest posting, HT2's), newest first. */
    fun lastRuns(now: Long, count: Int): List<Cycle> {
        val out = ArrayList<Cycle>()
        var t = ((now - 8 * 3600L) / 43200L) * 43200L
        while (out.size < count.coerceIn(1, 400)) { val c = civilFromEpoch(t); out += Cycle(c[0], c[1], c[2], c[3]); t -= 43200L }
        return out
    }

    /** How many forecast hours a run has: MPAS-RN 84, MPAS-HT2 48. */
    fun lastHour(model: MpasModel): Int = if (model == MpasModel.RN) 84 else 48

    /** The 00Z and 12Z runs of the last [days] days that are old enough to have been posted, newest first. */
    fun recentRuns(now: Long, days: Int = 3): List<Cycle> {
        val out = ArrayList<Cycle>()
        var t = (now / 43200L) * 43200L           // the latest 00Z or 12Z at or before now
        while (t > now - days * 86400L) {
            val c = civilFromEpoch(t)
            out += Cycle(c[0], c[1], c[2], c[3])
            t -= 43200L
        }
        return out
    }
}

/** One file of a tar: where its bytes start and how many there are. */
data class TarEntry(val name: String, val offset: Long, val size: Long)

/** A tar header read: the file's name and size, and how far the next header is. Null at the end (a block of zeros) or for something that is not a header. */
class TarHeader(val name: String, val size: Long)

fun parseTarHeader(h: ByteArray): TarHeader? {
    if (h.size < 512 || h[0].toInt() == 0) return null
    fun text(from: Int, to: Int): String { var end = from; while (end < to && h[end].toInt() != 0) end++; return h.decodeToString(from, end) }
    val name = text(0, 100)
    val sizeText = text(124, 136).trim()
    val size = if (sizeText.isEmpty()) 0L else sizeText.toLongOrNull(8) ?: return null
    if (size < 0 || size > NsslMpas.MAX_MEMBER) return null           // not a header, or not a tar that is ours: stop, do not follow it
    return TarHeader(name, size)
}

/** Where a tar's index is kept (the app: a small text file per tar). */
interface TarIndexStore {
    fun read(key: String): String?
    fun write(key: String, text: String)
}

/**
 * The files of a plain tar found by walking its headers by range, one request a header (a member is some tens of MB, so each header is far from the last), and kept: what
 * was seen is written as `name offset size next` lines, so a later hour needs no walk and a tar still being written is walked on from where it stopped. A walk is one at a time.
 */
class TarWalker(private val http: Http, private val url: String, private val store: TarIndexStore, private val key: String = url.substringAfterLast('/')) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val seen = LinkedHashMap<String, TarEntry>()
    private var next = 0L
    private var ended = false
    private var loaded = false

    private fun load() {
        if (loaded) return
        loaded = true
        for (line in store.read(key).orEmpty().lines()) {
            val p = line.split(' ')
            if (p.size == 4) {
                val offset = p[1].toLongOrNull() ?: continue; val size = p[2].toLongOrNull() ?: continue; val after = p[3].toLongOrNull() ?: continue
                if (size > 0) seen[p[0]] = TarEntry(p[0], offset, size)
                next = after
            } else if (line == "end") ended = true
        }
    }

    /** The file [name] (the part after the last slash), or null when the tar is not posted, does not have it (yet), or cannot be reached. [onStep] hears each header read. */
    suspend fun find(name: String, onStep: (Int) -> Unit = {}): TarEntry? = lock.withLock2 {
        load()
        seen[name]?.let { return@withLock2 it }
        if (ended) return@withLock2 null
        val add = StringBuilder()
        var steps = 0
        var found: TarEntry? = null
        try {
            while (steps < MAX_HEADERS) {
                val r = http.getRange(url, next, next + 511)
                if (r.status == 416) { ended = true; add.append("end\n"); break }               // past the end: the whole tar has been walked
                if (r.status != 206 && r.status != 200 || r.body.size < 512) break               // not posted (404), or not reachable: nothing to keep
                val header = parseTarHeader(r.body.copyOf(512))
                if (header == null) { ended = true; add.append("end\n"); break }
                val data = next + 512
                val after = data + (header.size + 511) / 512 * 512
                // (a name goes into the index, a line of words: one with a space or a control character would be read back as something else)
                val base = header.name.substringAfterLast('/')
                if (base.none { it.code <= 0x20 || it.code == 0x7f }) {
                    if (header.size > 0 && base.isNotEmpty()) {
                        val entry = TarEntry(base, data, header.size)
                        seen[base] = entry
                        add.append(base).append(' ').append(data).append(' ').append(header.size).append(' ').append(after).append('\n')
                        if (base == name) found = entry
                    } else if (header.size == 0L) add.append(if (base.isEmpty()) "_" else base).append(" 0 0 ").append(after).append('\n')
                }
                next = after
                steps++; onStep(steps)
                if (found != null) break
            }
        } finally {
            if (add.isNotEmpty()) store.write(key, store.read(key).orEmpty() + add)
        }
        found
    }

    /** How many files are known (the walk so far). */
    val known: Int get() = seen.size

    private companion object { const val MAX_HEADERS = 400 }
}

internal suspend inline fun <T> kotlinx.coroutines.sync.Mutex.withLock2(block: () -> T): T { lock(); try { return block() } finally { unlock() } }

/** The result of looking for a GRIB message in the start of an unpacked stream. */
sealed class GribFind {
    class Found(val message: ByteArray) : GribFind()
    /** The message is, or may be, past what was given: unpack at least [bytes] bytes. */
    class NeedMore(val bytes: Long) : GribFind()
    object NotFound : GribFind()
}

/**
 * The message with parameter [category] / [number] at [levelType] among the first [maxMessages] messages of [plain] (an unpacked GRIB2 stream, perhaps cut off). A message
 * says its own length, so the ones before are stepped over without reading them: composite reflectivity is the second of an MPAS hour, 2.6 MB in.
 */
fun findGribMessage(plain: ByteArray, discipline: Int, category: Int, number: Int, levelType: Int, maxMessages: Int = 12): GribFind {
    fun u32(at: Int) = ((plain[at].toLong() and 255) shl 24) or ((plain[at + 1].toLong() and 255) shl 16) or ((plain[at + 2].toLong() and 255) shl 8) or (plain[at + 3].toLong() and 255)
    var at = 0L
    for (n in 0 until maxMessages) {
        if (at + 16 > plain.size) return GribFind.NeedMore(at + 16)
        val a = at.toInt()
        if (plain[a] != 'G'.code.toByte() || plain[a + 1] != 'R'.code.toByte() || plain[a + 2] != 'I'.code.toByte() || plain[a + 3] != 'B'.code.toByte()) return GribFind.NotFound
        var length = 0L
        for (k in 8 until 16) length = (length shl 8) or (plain[a + k].toLong() and 255)
        if (length < 16 || length > 1L shl 30) return GribFind.NotFound
        // the sections before the product definition (1, maybe 2, 3, then 4): each says its own length
        var p = a + 16
        var match: Boolean? = null
        while (true) {
            if (p + 5 > plain.size) return GribFind.NeedMore(p + 5L)
            val sl = u32(p)
            val sn = plain[p + 4].toInt()
            if (sn == 4) {
                if (p + 23 > plain.size) return GribFind.NeedMore(p + 23L)
                match = (plain[a + 6].toInt() and 255) == discipline && (plain[p + 9].toInt() and 255) == category && (plain[p + 10].toInt() and 255) == number &&
                    (plain[p + 22].toInt() and 255) == levelType
                break
            }
            if (sn > 4 || sl < 5) return GribFind.NotFound
            p += sl.toInt()
        }
        if (match == true) return if (at + length <= plain.size) GribFind.Found(plain.copyOfRange(a, (at + length).toInt())) else GribFind.NeedMore(at + length)
        at += length
    }
    return GribFind.NotFound
}

/**
 * An MPAS hour's composite reflectivity on the REFS grid: the tar's index (walked once, kept), the start of the hour's gzipped file (a few MB, unpacked by [gunzip], which gives what a
 * cut-off stream holds), the one message found in it by [findGribMessage] and decoded by the core. The message is kept in [messages]. Null when the tar is not posted, lacks the hour, or the
 * field is not on the REFS grid.
 */
class MpasSource(
    private val http: Http, private val core: Core, private val index: TarIndexStore, private val messages: GribStore?,
    private val inflate: RawInflate? = null, private val gunzip: (ByteArray) -> ByteArray,
) {
    private val walkers = LinkedHashMap<String, TarWalker>()
    private val walkersLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun walker(url: String): TarWalker = walkersLock.withLock2 { walkers.getOrPut(url) { TarWalker(http, url, index).also { while (walkers.size > 8) walkers.remove(walkers.keys.first()) } } }

    private val posted = SyncCache<String, Long>()          // url to when it was found missing (a tar there is kept as 0)

    /** Whether a run's tar is posted: found once it stays so, and a miss is remembered for ten minutes (a request is 0.25 s). */
    suspend fun isPosted(model: MpasModel, cycle: Cycle, now: Long): Boolean {
        val url = NsslMpas.tarUrl(model, cycle)
        val seen = posted.get(url)
        if (seen != null && (seen == 0L || now - seen < 600)) return seen == 0L
        val r = http.getRange(url, 0, 0)
        val there = r.status == 206 || r.status == 200
        posted.put(url, if (there) 0L else now)
        return there
    }

    suspend fun compositeReflectivity(model: MpasModel, cycle: Cycle, hour: Int, onStep: (Int) -> Unit = {}): FloatArray? = reflectivityMessage(model, cycle, hour, onStep)?.let { decode(it) }

    /** The composite reflectivity's message: the second of the hour, so it is read from the start of the file. */
    suspend fun reflectivityMessage(model: MpasModel, cycle: Cycle, hour: Int, onStep: (Int) -> Unit = {}): ByteArray? {
        val url = NsslMpas.tarUrl(model, cycle)
        val name = "REFC f$hour"
        messages?.get(url, name)?.let { return it }
        val entry = walker(url).find(NsslMpas.memberName(model, cycle, hour), onStep) ?: return null
        var want = FIRST_BYTES
        while (want <= MAX_BYTES) {
            val got = http.getRange(url, entry.offset, minOf(entry.offset + want, entry.offset + entry.size) - 1)
            if (got.status != 206 && got.status != 200 || got.body.isEmpty()) return null
            val plain = gunzip(got.body)
            when (val found = findGribMessage(plain, 0, 16, 196, 10)) {
                is GribFind.Found -> { messages?.put(url, name, found.message); return found.message }
                is GribFind.NotFound -> return null
                is GribFind.NeedMore -> if (want >= entry.size) return null
            }
            want *= 2
        }
        return null
    }

    /** The hourly helicity fields: four make one frame's maximum, and the next frame uses three of them again (both models: the two are looked at in turn). */
    private val hours = SyncCache<String, FloatArray>(5, accessOrder = true)

    /** A product's message ([HourlyCatalog.mpasProducts]) of a run on the hourly models' page. */
    suspend fun message(model: MpasModel, cycle: Cycle, hour: Int, message: GfsMessage, onStep: (Int) -> Unit = {}): ByteArray? =
        if (message.variable == "REFC") reflectivityMessage(model, cycle, hour, onStep)
        else MpasField.entries.firstOrNull { it.id == message.tag }?.let { middleMessage(model, cycle, hour, it, onStep) }

    /** Hours read far enough without finding it: a loop asks every frame, and would read the same megabytes again. */
    private val unreadable = SyncCache<String, Boolean>(64, accessOrder = true)

    /**
     * The strongest 2 to 5 km updraft helicity (m2/s2) over the four hours ending at [hour], as SPC's store gives it for its own members; null when one of the hours cannot be
     * had, or before F04. About 3 MB an hour (see [hourHelicity]).
     */
    suspend fun maxHelicity4h(model: MpasModel, cycle: Cycle, hour: Int, onStep: (Int) -> Unit = {}): FloatArray? {
        if (hour < 4) return null
        var out: FloatArray? = null
        for (h in hour - 3..hour) {
            val key = "${NsslMpas.tarUrl(model, cycle)} $h"
            val field = hours.get(key) ?: (hourHelicity(model, cycle, h, onStep) ?: return null).also { hours.put(key, it) }
            val max = out ?: field.copyOf().also { out = it }
            for (i in max.indices) if (field[i] > max[i] || max[i].isNaN()) max[i] = field[i]
        }
        return out
    }

    /** One hour's maximum of the 2 to 5 km updraft helicity. */
    suspend fun hourHelicity(model: MpasModel, cycle: Cycle, hour: Int, onStep: (Int) -> Unit = {}): FloatArray? = middleMessage(model, cycle, hour, MpasField.UH25, onStep)?.let { decode(it) }

    /**
     * The message of a [field] that lies far into the hour's file, without reading what is before it: a piece from where it usually is ([MpasField.jump]) is unpacked from the middle
     * ([DeflateJump]) and the messages in it say whether to read on or back up. Another known field that was in the piece is kept too, so it needs no read of its own.
     */
    suspend fun middleMessage(model: MpasModel, cycle: Cycle, hour: Int, field: MpasField, onStep: (Int) -> Unit = {}): ByteArray? {
        val unpack = inflate ?: return null
        val url = NsslMpas.tarUrl(model, cycle)
        fun name(f: MpasField) = "${f.id} f$hour"
        messages?.get(url, name(field))?.let { return it }
        if (unreadable.get("$url ${name(field)}") == true) return null
        val entry = walker(url).find(NsslMpas.memberName(model, cycle, hour), onStep) ?: return null
        suspend fun read(from: Long, until: Long): ByteArray? {
            val got = http.getRange(url, entry.offset + from, entry.offset + until - 1)
            return got.body.takeIf { got.status == 206 && it.size.toLong() == until - from }
        }
        var from = (entry.size * field.jump).toLong()
        var until = minOf(from + field.bytes, entry.size)
        var piece = read(from, until) ?: return null
        while (true) {
            val others = LinkedHashMap<MpasField, ByteArray>()
            val landed = decoding { DeflateJump.unpack(piece, unpack)?.let { findInMiddle(it, field) { f, bytes -> others[f] = bytes } } } ?: MiddleFind.Nothing
            for ((f, bytes) in others) messages?.put(url, name(f), bytes)
            if (landed is MiddleFind.Found) { messages?.put(url, name(field), landed.message); return landed.message }
            // on, or back: the piece grows by what is next to it, and is unpacked anew
            val on = landed === MiddleFind.Later
            if (piece.size + MORE_BYTES > JUMP_MOST || (if (on) until >= entry.size else from <= 0)) { unreadable.put("$url ${name(field)}", true); return null }
            if (on) {
                val to = minOf(until + MORE_BYTES, entry.size)
                piece += read(until, to) ?: return null
                until = to
            } else {
                val back = maxOf(from - MORE_BYTES, 0)
                piece = (read(back, from) ?: return null) + piece
                from = back
            }
        }
    }

    private suspend fun decode(message: ByteArray): FloatArray? = decoding {
        val field = try { core.decodeGrib(message) } catch (e: Exception) { return@decoding null }
        field.values.takeIf { field.grid.columns == Grid.REFS.columns && field.grid.rows == Grid.REFS.rows && it.size == Grid.REFS.cells }
    }

    private companion object {
        const val FIRST_BYTES = 2_500_000L          // composite reflectivity ends about 1.8 MB into the gzipped hour
        const val MAX_BYTES = 16_000_000L
        const val MORE_BYTES = 2_000_000L
        const val JUMP_MOST = 13_000_000L
    }
}
