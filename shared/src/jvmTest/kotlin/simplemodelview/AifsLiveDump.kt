package simplemodelview

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

/**
 * Spike harness: reads live AIFS through [AifsZarr] and writes the boxes as raw floats. It runs only when AIFS_TOOL (a host program around the core's
 * blosc decoder) and AIFS_OUT (a folder) are set; otherwise it does nothing.
 */
class AifsLiveDump {
    @Test fun dump() {
        val tool = System.getenv("AIFS_TOOL") ?: return
        val out = System.getenv("AIFS_OUT") ?: return
        val client = HttpClient.newHttpClient()
        fun fetch(url: String, range: String?): HttpResult {
            val request = HttpRequest.newBuilder(URI(url)).header("User-Agent", "weather-app-test/1.0").apply { if (range != null) header("Range", range) }.build()
            val r = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
            return HttpResult(r.statusCode(), r.body())
        }
        val http = object : Http {
            override suspend fun get(url: String) = fetch(url, null)
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = fetch(url, "bytes=$first-$lastInclusive")
            override suspend fun getTail(url: String, count: Int) = fetch(url, "bytes=-$count")
        }
        val inflate = { raw: ByteArray ->
            val p = ProcessBuilder(tool, "inflate").start()
            val writer = thread { p.outputStream.use { it.write(raw) } }
            val bytes = p.inputStream.readBytes()
            writer.join()
            check(p.waitFor() == 0) { "inflate failed" }
            bytes
        }
        runBlocking {
            val aifs = AifsZarr(http, inflate)
            val runs = aifs.runs()
            println("newest run ${formatUtc(runs.last())} of ${runs.size}; now ${formatUtc(System.currentTimeMillis() / 1000)}")
            for (variable in listOf("geopotential_height_500hpa", "pressure_reduced_to_mean_sea_level")) {
                var run = runs.size - 1
                var started = System.currentTimeMillis()
                var box = aifs.box(variable, run, -180.0, 20.0, -60.0, 75.0)
                // a run still being written has empty leads: step back to a whole one
                while (box.planes.last().all { it.isNaN() } && run > runs.size - 6) {
                    println("$variable ${formatUtc(runs[run])}: last lead is empty")
                    run--; started = System.currentTimeMillis()
                    box = aifs.box(variable, run, -180.0, 20.0, -60.0, 75.0)
                }
                val empty = box.planes.count { p -> p.all { it.isNaN() } }
                println("$variable run ${formatUtc(box.init)}: ${box.columns}x${box.rows}, ${box.planes.size} leads to ${box.leadHours.last()} h, $empty empty, ${box.bytesRead / 1000} kB in ${System.currentTimeMillis() - started} ms")
                val buffer = ByteBuffer.allocate(box.planes.size * box.columns * box.rows * 4).order(ByteOrder.LITTLE_ENDIAN)
                box.planes.forEach { p -> p.forEach { buffer.putFloat(it) } }
                File(out, "$variable.f32").writeBytes(buffer.array())
                File(out, "$variable.txt").writeText("${box.init} ${box.columns} ${box.rows} ${box.southLat} ${box.westLon} ${box.step} ${box.leadHours.joinToString(",")}\n")
            }
        }
    }
}
