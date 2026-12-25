package simplemodelview

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

/** Reads the 2 to 5 km helicity of hours of NSSL's posted MPAS runs and prints what each took. Only with MPAS_RUNS set (`2026122200,2026122312`); nothing otherwise. */
class MpasLiveSurvey {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    private inner class Counting : Http {
        var big = 0L; var bigs = 0; var small = 0
        override suspend fun get(url: String) = HttpResult(404, ByteArray(0))
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult {
            var last: Exception? = null
            repeat(3) {
                try {
                    val r = client.send(HttpRequest.newBuilder(URI(url)).header("User-Agent", "Mozilla/5.0 (compatible; weather-data-client)").header("Range", "bytes=$first-$lastInclusive").timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofByteArray())
                    if (r.body().size > 100_000) { big += r.body().size; bigs++ } else small++
                    return HttpResult(r.statusCode(), r.body())
                } catch (e: java.io.IOException) { last = e }
            }
            throw last!!
        }
    }

    private val inflate = RawInflate { bytes, maxOut ->
        val inflater = java.util.zip.Inflater(true); val out = java.io.ByteArrayOutputStream(); var damaged = false
        try { inflater.setInput(bytes); val buf = ByteArray(65536); while (out.size() < maxOut) { val n = inflater.inflate(buf); if (n <= 0) break; out.write(buf, 0, n) } } catch (_: java.util.zip.DataFormatException) { damaged = true } finally { inflater.end() }
        Inflated(out.toByteArray(), damaged)
    }

    private fun survey(model: MpasModel, runs: List<Cycle>, headers: Int, each: Int) = runBlocking {
        for (run in runs) {
            val http = Counting(); val url = NsslMpas.tarUrl(model, run); val hours = ArrayList<Int>()
            var at = 0L
            for (n in 0 until headers) {                              // the first members of the tar, in whatever order they lie
                val h = parseTarHeader(http.getRange(url, at, at + 511).body.takeIf { it.size == 512 } ?: break) ?: break
                if (h.size > 0) Regex("f(\\d+)\\.grib2\\.gz").find(h.name)?.let { hours += it.groupValues[1].toInt() }
                at += 512 + (h.size + 511) / 512 * 512
            }
            val kept = HashMap<String, String>()
            val index = object : TarIndexStore { override fun read(key: String) = kept[key]; override fun write(key: String, text: String) { kept[key] = text } }
            val got = ArrayList<Int>()
            val core = java.lang.reflect.Proxy.newProxyInstance(Core::class.java.classLoader, arrayOf(Core::class.java)) { _, m, a -> if (m.name == "decodeGrib") { got += (a[0] as ByteArray).size; throw IllegalStateException("bytes only") }; null } as Core
            val source = MpasSource(http, core, index, null, inflate) { it }
            val sorted = hours.filter { it > 0 }.sorted()
            for (hour in (0 until each).map { sorted[it * (sorted.size - 1) / maxOf(1, each - 1)] }.distinct()) {
                got.clear(); val b = http.big; val n = http.bigs; val t = System.nanoTime()
                source.hourHelicity(model, run, hour)
                println("SURVEY ${model.title} ${run.label} f$hour ${if (got.isEmpty()) "NOT FOUND" else "found ${got[0] / 1000} KB"} downloaded ${(http.big - b) / 1000} KB in ${http.bigs - n} reads, ${(System.nanoTime() - t) / 1_000_000} ms")
            }
        }
    }

    @Test fun survey() {
        val runs = System.getenv("MPAS_RUNS")?.split(',')?.map { Cycle(it.substring(0, 4).toInt(), it.substring(4, 6).toInt(), it.substring(6, 8).toInt(), it.substring(8, 10).toInt()) } ?: return
        MpasModel.values().map { m -> thread { survey(m, runs, 14, 4) } }.forEach { it.join() }
    }
}
