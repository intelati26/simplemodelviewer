package io.github.intelati26.simplemodelview

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The real client against a server on this computer. */
class OkHttpHttpTest {
    private val body = ByteArray(5000) { it.toByte() }

    /** "/slow" sends a little every 50 ms for a minute and tells [hungUp] when the other side leaves; "/cut" closes half way; anything else is [body]. */
    private inner class Server : AutoCloseable {
        val hungUp = CountDownLatch(1)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${socket.localPort}"
        init {
            thread(isDaemon = true) {
                while (true) {
                    val s = try { socket.accept() } catch (_: IOException) { return@thread }
                    asked.incrementAndGet()
                    thread(isDaemon = true) {
                        s.use {
                            val path = s.getInputStream().bufferedReader().let { r -> r.readLine().split(' ')[1].also { while (r.readLine().isNotEmpty()) Unit } }
                            val out = s.getOutputStream()
                            fun head(length: Int) = out.write("HTTP/1.1 200 OK\r\nContent-Length: $length\r\nConnection: close\r\n\r\n".toByteArray())
                            when (path) {
                                "/slow" -> try { head(1_000_000); repeat(1200) { out.write(ByteArray(100)); out.flush(); Thread.sleep(50) } } catch (_: IOException) { hungUp.countDown() }
                                "/new.tif" -> if (asked.get() == 1) { head(0); out.flush() } else { head(body.size); out.write(body); out.flush() }
                                "/cut" -> { head(body.size); out.write(body, 0, 2000); out.flush() }
                                else -> { head(body.size); out.write(body); out.flush() }
                            }
                        }
                    }
                }
            }
        }
        override fun close() = socket.close()
    }

    private fun client() = OkHttpHttp(Files.createTempDirectory("okhttp-test").toFile().also { it.deleteOnExit() }, 1)

    @Test fun aCancelledRequestStopsItsTransferAtOnce() = runBlocking {
        Server().use { server ->
            val http = client()
            val job = launch { http.get(server.url + "/slow") }
            delay(400)
            val started = System.nanoTime()
            job.cancel()
            withTimeout(3000) { job.join() }
            assertTrue(System.nanoTime() - started < 2_000_000_000)
            assertTrue("the server still sends", server.hungUp.await(5, TimeUnit.SECONDS))
        }
    }

    @Test fun wholeAnswersArriveAndCutOnesAreNoAnswer() = runBlocking {
        Server().use { server ->
            val http = client()
            val many = (1..16).map { i -> async { http.getRange(server.url + "/file$i", 0, 4999) } }.map { it.await() }
            many.forEach { assertEquals(200, it.status); assertArrayEquals(body, it.body) }
            val cut = http.get(server.url + "/cut")
            assertEquals(0, cut.status)
            assertEquals(0, cut.body.size)
        }
    }

    /** A phone that loses power while files are being written keeps some of them empty or cut. */
    @Test fun aDamagedStoredCopyIsDownloadedAgain() = runBlocking<Unit> {
        Server().use { server ->
            val dir = Files.createTempDirectory("okhttp-test").toFile()
            val http = OkHttpHttp(dir, 1)
            val url = server.url + "/scan.tif"
            suspend fun whole(requests: Int, what: String) { val r = http.get(url); assertEquals(what, 200, r.status); assertArrayEquals(what, body, r.body); assertEquals(what, requests, server.asked.get()) }
            fun damage(keep: Int) { val f = java.io.File(dir, "http").listFiles()!!.single { it.name.endsWith(".1") }; f.writeBytes(f.readBytes().copyOf(keep)) }
            whole(1, "downloaded"); whole(1, "from the disk")
            damage(0); whole(2, "the empty copy"); whole(2, "the new copy is kept")
            damage(2000); whole(3, "the cut copy"); whole(3, "the new copy is kept")
            dir.deleteRecursively()
        }
    }

    /** SPC's server makes a file of a new run before it writes it. */
    @Test fun anEmptyAnswerIsNotKept() = runBlocking<Unit> {
        Server().use { server ->
            val http = client()
            assertEquals(0, http.get(server.url + "/new.tif").body.size)
            assertArrayEquals(body, http.get(server.url + "/new.tif").body); assertArrayEquals(body, http.get(server.url + "/new.tif").body)
            assertEquals("the empty one is asked for again, the whole one is kept", 2, server.asked.get())
        }
    }

    @Test fun aHostThatIsNoWeatherProviderIsNotToldTheContact() = runBlocking {
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { socket ->
            val headers = mutableListOf<String>()
            val server = thread(isDaemon = true) {
                socket.accept().use { s ->
                    val r = s.getInputStream().bufferedReader()
                    while (true) { val line = r.readLine(); if (line.isNullOrEmpty()) break; headers += line }
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            }
            val http = OkHttpHttp(Files.createTempDirectory("okhttp-test").toFile().also { it.deleteOnExit() }, 1) { "me@example.com" }
            assertEquals(200, http.get("http://127.0.0.1:${socket.localPort}/x").status)
            server.join(3000)
            assertEquals(listOf("User-Agent: ${OkHttpHttp.USER_AGENT}"), headers.filter { it.startsWith("User-Agent", ignoreCase = true) })
        }
    }
}
