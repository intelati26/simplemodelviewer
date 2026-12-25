package io.github.intelati26.simplemodelview

import kotlinx.coroutines.async
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import simplemodelview.TarIndexStore

/** The tar indexes of NSSL's MPAS runs, one small text file a tar (about 10 KB), under the app's files. Old ones are dropped: only the newest few runs are kept. */
class FileTarIndexStore(private val dir: File) : TarIndexStore {
    private fun file(key: String) = File(dir, key.filter { it.isLetterOrDigit() || it == '.' || it == '_' }.take(80))

    @Synchronized override fun read(key: String): String? = try { file(key).takeIf { it.isFile && it.length() < 200_000 }?.readText() } catch (_: IOException) { null }

    @Synchronized override fun write(key: String, text: String) {
        try {
            dir.mkdirs()
            file(key).writeText(text)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(16)?.forEach { it.delete() }
        } catch (_: IOException) { }
    }
}

/** What a gzip stream holds as far as it goes: a cut-off stream (the first megabytes of an hour in a tar) gives the bytes before the cut, not an error. */
fun gunzipPrefix(bytes: ByteArray, limit: Int = 64 * 1024 * 1024): ByteArray {
    val out = ByteArrayOutputStream(bytes.size * 2)
    try {
        GZIPInputStream(ByteArrayInputStream(bytes), 64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (out.size() < limit) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
        }
    } catch (_: IOException) { }          // (the cut: "Unexpected end of ZLIB input stream")
    return out.toByteArray()
}

/** Raw deflate as far as it goes (the middle of an MPAS hour): the end of the input is not an error, data that is not deflate is. */
val rawInflate = simplemodelview.RawInflate { bytes, maxOut ->
    val inflater = java.util.zip.Inflater(true)
    val out = ByteArrayOutputStream(minOf(bytes.size * 2, maxOut))
    var damaged = false
    try {
        inflater.setInput(bytes)
        val buf = ByteArray(64 * 1024)
        while (out.size() < maxOut) { val n = inflater.inflate(buf); if (n <= 0) break; out.write(buf, 0, n) }
    } catch (_: java.util.zip.DataFormatException) { damaged = true } finally { inflater.end() }
    simplemodelview.Inflated(out.toByteArray(), damaged)
}

/** The extra members of the member-probability reflectivity product ([simplemodelview.PaintballLines.extraNames]): REFS M04 from AWS, then (Developer switch) NSSL's MPAS runs: the newest posted run of each model that is no later than the REFS run and covers the valid time. */
object MpasPaintball {
    suspend fun fields(refs: simplemodelview.Cycle, valid: Long): List<FloatArray?> = kotlinx.coroutines.coroutineScope {
        val lead = (valid - simplemodelview.cycleStart(refs)) / 3600
        val m04 = async {
            if (lead < 0 || (valid - simplemodelview.cycleStart(refs)) % 3600 != 0L) null
            else try { AppContainer.awsMember.compositeReflectivity(refs, 4, lead.toInt()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        }
        val mpas = async { mpasFields(refs, valid) }
        listOf(m04.await()) + mpas.await()
    }

    /** One model's reflectivity at [valid], from the run [mpasRun] picks; null when no run reaches the hour. */
    private suspend fun mpasField(model: simplemodelview.MpasModel, refsStart: Long, valid: Long, now: Long): FloatArray? =
        mpasRun(model, refsStart, valid, now)?.let { (run, hour) -> AppContainer.mpas.compositeReflectivity(model, run, hour) }

    /** The newest posted run of [model] no later than the REFS run that reaches [valid], and its forecast hour then. */
    private suspend fun mpasRun(model: simplemodelview.MpasModel, refsStart: Long, valid: Long, now: Long): Pair<simplemodelview.Cycle, Int>? {
        for (run in simplemodelview.NsslMpas.lastRuns(now, 6).filter { simplemodelview.cycleStart(it) <= refsStart }) {
            val hour = (valid - simplemodelview.cycleStart(run)) / 3600
            if (hour < 0 || hour > 84 || (valid - simplemodelview.cycleStart(run)) % 3600 != 0L) continue
            if (!AppContainer.mpas.isPosted(model, run, now)) continue
            return run to hour.toInt()
        }
        return null
    }

    /**
     * One extra member on its own, for the member viewer ([which] is its place in [simplemodelview.PaintballLines.extraNames]). Unlike the paintball's read it
     * waits: the first look at a run steps through its tar, longer than a few seconds on a phone, and nothing asks again, so the member stayed blank.
     */
    suspend fun one(refs: simplemodelview.Cycle, valid: Long, which: Int): FloatArray? {
        if (which < simplemodelview.PaintballLines.MPAS_FIRST) return fields(refs, valid).getOrNull(which)
        if (!mpasOn()) return null
        val model = simplemodelview.MpasModel.values().getOrNull(which - simplemodelview.PaintballLines.MPAS_FIRST) ?: return null
        return kotlinx.coroutines.withTimeoutOrNull(3 * 60_000L) { mpasField(model, simplemodelview.cycleStart(refs), valid, System.currentTimeMillis() / 1000) }
    }

    /**
     * The strongest 2 to 5 km updraft helicity of the four hours ending at [valid], of one extra member ([which] as in [one]), as SPC's store has it for its own members:
     * M04 from NOAA's hourly files, an MPAS run (the one its reflectivity is of) from the middle of NSSL's. Null when an hour of it cannot be had.
     */
    suspend fun helicity(refs: simplemodelview.Cycle, valid: Long, which: Int): FloatArray? {
        val refsStart = simplemodelview.cycleStart(refs)
        if (which < simplemodelview.PaintballLines.MPAS_FIRST) return AppContainer.awsMember.maxHelicity4h(refs, 4, ((valid - refsStart) / 3600).toInt())
        if (!mpasOn()) return null
        val model = simplemodelview.MpasModel.values().getOrNull(which - simplemodelview.PaintballLines.MPAS_FIRST) ?: return null
        return kotlinx.coroutines.withTimeoutOrNull(3 * 60_000L) {
            mpasRun(model, refsStart, valid, System.currentTimeMillis() / 1000)?.let { (run, hour) -> AppContainer.mpas.maxHelicity4h(model, run, hour) }
        }
    }

    private suspend fun mpasFields(refs: simplemodelview.Cycle, valid: Long): List<FloatArray?> {
        if (!mpasOn()) return emptyList()
        val now = System.currentTimeMillis() / 1000
        val refsStart = simplemodelview.cycleStart(refs)
        // (a first look walks a tar's headers, some seconds: it is given a few seconds a frame and goes on where it stopped, so the field comes in with the next frames)
        val read = kotlinx.coroutines.withTimeoutOrNull(5000) {
            kotlinx.coroutines.coroutineScope {
                simplemodelview.MpasModel.values().map { model -> this.async { mpasField(model, refsStart, valid, now) } }.map { it.await() }
            }
        }
        Timings.mpasLeftOut.value = read == null
        return read ?: emptyList()
    }
}

/**
 * The one switch for NSSL's MPAS runs (Settings): on, the tar reader brings them to the REFS members, the member probability and the Compare page. It
 * starts on where either of the two switches it replaces was on.
 */
internal fun mpasOn(prefs: android.content.SharedPreferences = AppContainer.prefs): Boolean =
    prefs.getBoolean("mpas", prefs.getBoolean("mpas_record", false) || prefs.getBoolean("mpas_paintball", false))
