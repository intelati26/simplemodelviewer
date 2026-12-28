package io.github.intelati26.simplemodelview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import simplemodelview.Http
import simplemodelview.HttpResult
import simplemodelview.userAgentFor
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The app's only network client. Be a good client of the servers: a descriptive User-Agent and a disk cache (the
 * repositories say how many requests go at once; [simplemodelview.SharedHttp] joins and repeats them). Chunks of one cycle (and MRMS scan files) never change, so they are cached whatever the server's
 * headers say; the `.zgroup` probes (does a newer cycle exist yet?), a run's metadata (how many hours does it list now?) and the MRMS listings
 * are always asked of the server.
 */
class OkHttpHttp(cacheDir: File, cacheMegabytes: Long = 150, private val contact: () -> String = { "" }) : Http {
    /** Bytes the disk cache holds now (0 when it cannot be read). */
    fun cacheBytes(): Long = try { client.cache?.size() ?: 0L } catch (_: Exception) { 0L }

    /** Empties the disk cache. */
    fun clearCache() { try { client.cache?.evictAll() } catch (_: Exception) { } }

    private val client = OkHttpClient.Builder()
        .cache(Cache(File(cacheDir, "http"), cacheMegabytes * 1024 * 1024))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            chain.proceed(request.newBuilder().header("User-Agent", userAgentFor(request.url.host, USER_AGENT, contact())).build())
        })
        .addNetworkInterceptor(Interceptor { chain ->
            // asked again for each hop: a redirect repeats the first request's headers, and may lead to a host that is not to have the contact address
            val asked = chain.request()
            val response = chain.proceed(asked.newBuilder().header("User-Agent", userAgentFor(asked.url.host, USER_AGENT, contact())).build())
            val url = response.request.url.toString()
            // the file's path, not the whole address: a bucket listing's query asks for the files after a file name, so its address ends in ".grib2.gz" as well,
            // and a listing changes (it was once kept for a day: the Compare page saw no radar after the hour it first asked)
            val path = response.request.url.encodedPath
            // an MRMS scan file never changes either (its name carries the scan time)
            // model data and scans never change, and are kept for 24 hours after they were downloaded (then fetched again if wanted); the disk cache's size is the Settings choice
            // the day cache keeps the finished days (RainDayStore): the midnight 24 h multi-sensor file is read once for that, and not kept here as well
            if (response.isSuccessful && "noaa-mrms-pds" in url && "MultiSensor_QPE_24H_Pass2" in url && url.endsWith("-000000.grib2.gz")) {
                return@Interceptor response.newBuilder().removeHeader("Pragma").header("Cache-Control", "no-store").build()
            }
            // a file the server has made but not written yet comes as an empty one: never kept, or it would stand for the real one all day
            if (response.isSuccessful && response.body?.contentLength() == 0L) return@Interceptor response.newBuilder().removeHeader("Pragma").header("Cache-Control", "no-store").build()
            // a run's consolidated metadata says how many hours it has so far, and changes while the run is being written: the server's own headers stay,
            // which ask it every time whether the file changed (a short "not modified" answer when it did not)
            if (".zarr/" in url && url.endsWith("/.zmetadata")) return@Interceptor response
            if (response.isSuccessful && (".zarr/" in url && !url.endsWith("/.zgroup") || "noaa-mrms-pds" in url && path.endsWith(".grib2.gz") || path.endsWith(".tif"))) {
                response.newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=86400").build()
            } else response
        })
        // (up to sixteen small requests go at once to a bucket, and it answers one at a time on a connection: five kept, the default, would mean new handshakes for the rest)
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .build()

    init {
        // bucket listings kept by the old rule (a day) are dropped, so a stale one is not served after an update
        Thread {
            try { client.cache?.urls()?.let { urls -> while (urls.hasNext()) if ("list-type=" in urls.next()) urls.remove() } } catch (_: Exception) { }
        }.apply { isDaemon = true }.start()
    }

    /** The disk cache's copy of a response is empty or cut (an unfinished file of the server's kept by an earlier version, or a phone that lost power while writing): to be asked of the server again. */
    private class DamagedCopy(cause: IOException?) : IOException("the stored copy is damaged", cause)

    /** One request, listed in [DownloadMonitor] while it runs: the body is read in pieces so the list can show its progress. */
    private fun read(call: Call, url: String, range: String?): HttpResult {
        val id = DownloadMonitor.start(url, range)
        try {
            call.execute().use { response ->
                val cached = response.networkResponse == null && response.cacheResponse != null
                val body = response.body
                val total = body?.contentLength() ?: -1L
                // a body is held whole in memory (the heap is 512 MB): one that claims more than any file the app reads is refused before a byte of it is kept
                if (total > MAX_BODY) throw IOException("the response claims $total bytes")
                DownloadMonitor.update(id) { it.copy(state = DownloadEntry.State.Downloading, total = total, status = response.code) }
                val bytes = if (body == null) ByteArray(0) else {
                    val out = java.io.ByteArrayOutputStream(if (total in 1..PREALLOCATE) total.toInt() else 64 * 1024)          // (the claimed length is not trusted to size memory beyond a few MB)
                    val buffer = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    var received = 0L
                    var shown = 0L
                    while (true) {
                        val n = try { input.read(buffer) } catch (e: IOException) { throw if (response.cacheResponse != null && !call.isCanceled()) DamagedCopy(e) else e }
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        received += n
                        if (received > MAX_BODY) throw IOException("the response is larger than $MAX_BODY bytes")
                        val t = System.currentTimeMillis()
                        if (t - shown > 250) { shown = t; val r = received; DownloadMonitor.update(id) { it.copy(received = r) } }
                    }
                    // (the network's own answers are held to their length by the client; the disk cache's are not)
                    if (response.cacheResponse != null && response.code == 200 && (received == 0L || total >= 0 && received != total)) throw DamagedCopy(null)
                    out.toByteArray()
                }
                val ok = response.code in 200..299 || response.code == 304
                DownloadMonitor.update(id) {
                    it.copy(received = bytes.size.toLong(), total = if (it.total < 0) bytes.size.toLong() else it.total, finished = System.currentTimeMillis(),
                        state = if (!ok) DownloadEntry.State.Failed else if (cached) DownloadEntry.State.Cached else DownloadEntry.State.Done)
                }
                EventLog.describe(url, response.code)?.let { EventLog.add(it) }
                return HttpResult(response.code, bytes, response.headers.getDate("Last-Modified")?.time?.div(1000),
                    response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: response.body?.contentLength()?.takeIf { it >= 0 } ?: bytes.size.toLong().takeIf { response.code == 200 })
            }
        } catch (e: IOException) {
            DownloadMonitor.update(id) { it.copy(state = if (call.isCanceled()) DownloadEntry.State.Stopped else DownloadEntry.State.Failed, finished = System.currentTimeMillis()) }
            if (!call.isCanceled()) EventLog.describe(url, 0, e.javaClass.simpleName)?.let { EventLog.add(it) }          // (the error's kind: its message may repeat the address)
            throw e
        }
    }

    /** The request on a thread of its own; when the asker is cancelled the transfer is stopped too, instead of running on for nobody. */
    private suspend fun ask(url: String, range: String?): HttpResult = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { waiting ->
            val builder = Request.Builder().url(url)
            if (range != null) builder.header("Range", range)
            val call = java.util.concurrent.atomic.AtomicReference(client.newCall(builder.build()))
            waiting.invokeOnCancellation { call.get().cancel() }
            waiting.resumeWith(runCatching {
                try {
                    try { read(call.get(), url, range) } catch (e: DamagedCopy) {
                        // once more, from the server: its answer takes the damaged copy's place
                        call.set(client.newCall(builder.cacheControl(CacheControl.FORCE_NETWORK).build()))
                        if (waiting.isCancelled) call.get().cancel()
                        read(call.get(), url, range)
                    }
                } catch (e: IOException) { HttpResult(0, ByteArray(0)) }
            })
        }
    }

    override suspend fun get(url: String): HttpResult = ask(url, null)

    override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult = ask(url, "bytes=$first-$lastInclusive")

    override suspend fun getTail(url: String, count: Int): HttpResult = ask(url, "bytes=-$count")

    companion object {
        /** The most one response may hold (kept in memory whole): well over the biggest file the app reads, well under the heap. */
        const val MAX_BODY = 256L * 1024 * 1024
        /** What a claimed length may pre-size the buffer to. */
        const val PREALLOCATE = 16L * 1024 * 1024
        // the contact address is set by the user in Settings and appended to this for the weather providers only (see simplemodelview.userAgentFor)
        const val USER_AGENT = "simplemodelview/0.1 (unofficial viewer; +https://github.com/intelati26/simplemodelviewer;)"
    }
}
