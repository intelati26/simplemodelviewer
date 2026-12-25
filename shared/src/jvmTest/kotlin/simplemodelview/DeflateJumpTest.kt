package simplemodelview

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.DataFormatException
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DeflateJumpTest {
    private val inflate = RawInflate { bytes, maxOut ->
        val inflater = Inflater(true); val out = ByteArrayOutputStream(); var damaged = false
        try {
            inflater.setInput(bytes); val buf = ByteArray(65536)
            while (out.size() < maxOut) { val n = inflater.inflate(buf); if (n <= 0) break; out.write(buf, 0, n) }
        } catch (_: DataFormatException) { damaged = true } finally { inflater.end() }
        Inflated(out.toByteArray(), damaged)
    }

    /** A GRIB2 message with packed-looking data: [spread] values a byte (16: it compresses to half, so blocks and copies are there). */
    private fun message(category: Int, number: Int, level: Int, top: Int, bottom: Int, size: Int, random: Random, spread: Int = 16): ByteArray {
        fun put(b: ByteArray, at: Int, v: Int) { for (k in 0..3) b[at + k] = (v ushr (24 - 8 * k)).toByte() }
        val s1 = ByteArray(21).also { put(it, 0, 21); it[4] = 1 }
        val s3 = ByteArray(72).also { put(it, 0, 72); it[4] = 3 }
        val s4 = ByteArray(34).also { put(it, 0, 34); it[4] = 4; it[9] = category.toByte(); it[10] = number.toByte(); it[22] = level.toByte(); put(it, 24, top); put(it, 30, bottom) }
        val s7 = ByteArray(5 + size) { (random.nextInt(spread) * 7).toByte() }.also { put(it, 0, it.size); it[4] = 7 }
        val head = ByteArray(16); "GRIB".encodeToByteArray().copyInto(head); head[7] = 2
        val body = s1 + s3 + s4 + s7 + "7777".encodeToByteArray()
        put(head, 12, 16 + body.size)
        return head + body
    }

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private val random = Random(5)
    private val wanted = message(7, 199, 103, 5000, 2000, 600_000, random)
    private val before = (0 until 20).map { message(0, 0, 100, 50000 + it, 0, 700_000, random) }.reduce { a, b -> a + b }
    private val near = message(16, 195, 20, 263, 0, 240_000, random)
    private val after = message(7, 200, 103, 5000, 2000, 240_000, random) + (0 until 8).map { message(7, 199, 103, 1000 + it, 0, 900_000, random) }.reduce { a, b -> a + b }
    private val hour = gzip(before + near + wanted + after)

    @Test fun landingBeforeTheHelicityFindsItToTheByte() {
        val at = hour.size / 2                                   // among the isobaric levels
        val landed = assertNotNull(DeflateJump.unpack(hour.copyOfRange(at, hour.size), inflate))
        assertContentEquals(wanted, assertIs<MiddleFind.Found>(findInMiddle(landed, MpasField.UH25)).message)
    }

    @Test fun aFieldInTheSamePieceIsKeptToo() {
        val up = message(2, 220, 108, 40000, 100000, 500_000, random); val down = message(2, 221, 108, 40000, 100000, 240_000, random)
        val file = gzip(before + up + down + near + wanted + after)
        val landed = assertNotNull(DeflateJump.unpack(file.copyOfRange(file.size / 2, file.size), inflate))
        val also = HashMap<MpasField, ByteArray>()
        assertContentEquals(up, assertIs<MiddleFind.Found>(findInMiddle(landed, MpasField.UPDRAFT) { f, b -> also[f] = b }).message)
        assertContentEquals(down, also[MpasField.DOWNDRAFT]); assertContentEquals(wanted, also[MpasField.UH25])
        // a field the file does not have, though what is before and after it is there: not looked for further
        assertEquals(MiddleFind.Nothing, findInMiddle(landed, MpasField.UH03))
    }

    @Test fun landingShortOrPastSaysWhichWayItIs() {
        val short = assertNotNull(DeflateJump.unpack(hour.copyOfRange(hour.size / 5, hour.size / 2), inflate))
        assertEquals(MiddleFind.Later, findInMiddle(short, MpasField.UH25))
        val past = assertNotNull(DeflateJump.unpack(hour.copyOfRange(hour.size * 4 / 5, hour.size), inflate))
        assertEquals(MiddleFind.Earlier, findInMiddle(past, MpasField.UH25))
    }

    @Test fun whatWasCopiedFromBeforeTheJumpIsNotVouchedFor() {
        // the same 20 KB over and over: after a jump all of it is copied from what is not known
        val part = Random(1).nextBytes(20_000)
        val file = gzip((0 until 400).map { part }.reduce { a, b -> a + b } + Random(2).nextBytes(100).let { r -> ByteArray(300_000) { r[Random(it).nextInt(12)] } })
        val landed = DeflateJump.unpack(file.copyOfRange(file.size / 8, file.size), inflate) ?: return
        val copied = landed.zeros.indices.firstOrNull { landed.zeros[it] != landed.ones[it] }
        if (copied != null) assertTrue(!landed.certain(copied, copied + 1))
        assertTrue(!landed.certain(0, landed.zeros.size + 1))
    }

    @Test fun noiseHasNoBlock() { assertNull(DeflateJump.unpack(Random(9).nextBytes(200_000), inflate)) }

    @Test fun theSourceReadsOnAndBacksUpWithinTheTar() = runTest {
        val name = "mpasht2_nssl_2026122412f12.grib2.gz"
        fun source(file: ByteArray, seen: MutableList<LongRange>, decoded: MutableList<ByteArray>): MpasSource {
            val h = ByteArray(512); name.encodeToByteArray().copyInto(h); file.size.toString(8).padStart(11, '0').encodeToByteArray().copyInto(h, 124)
            val tar = h + file + ByteArray((512 - file.size % 512) % 512) + ByteArray(1024)
            val http = object : Http {
                override suspend fun get(url: String) = HttpResult(404, ByteArray(0))
                override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult {
                    seen += first..lastInclusive
                    return HttpResult(206, tar.copyOfRange(first.toInt(), minOf(lastInclusive + 1, tar.size.toLong()).toInt()))
                }
            }
            val core = java.lang.reflect.Proxy.newProxyInstance(Core::class.java.classLoader, arrayOf(Core::class.java)) { _, method, args ->
                if (method.name == "decodeGrib") { decoded += args[0] as ByteArray; throw IllegalStateException("only the bytes are looked at") }
                null
            } as Core
            val index = object : TarIndexStore { override fun read(key: String): String? = null; override fun write(key: String, text: String) {} }
            return MpasSource(http, core, index, null, inflate) { it }
        }
        for (file in listOf(
            gzip(before + before + near + wanted + after),                        // past the jump by more than one piece
            gzip(near + wanted + after + after + before),                         // before the jump
        )) {
            val seen = mutableListOf<LongRange>(); val decoded = mutableListOf<ByteArray>()
            source(file, seen, decoded).hourHelicity(MpasModel.HT2, Cycle(2026, 12, 24, 12), 12)
            assertContentEquals(wanted, decoded.single())
            assertTrue(seen.size > 2, "the first piece did not hold it")
        }
    }

    /** Against real hours: MPAS_DATA is a folder of `*.gz` starts with their `.json` of message hashes (made by hand; skipped without it). */
    @Test fun realHoursAreReadToTheByte() {
        val dir = System.getenv("MPAS_DATA")?.let(::File)?.takeIf { it.isDirectory } ?: return
        for (f in dir.listFiles()!!.filter { it.name.endsWith(".gz") }.sortedBy { it.name }) {
            val hash = Regex("\"([0-9a-f]{32})\"").findAll(File(f.path + ".json").readText().split("], [").first { "7, 199, 103, 5000, 2000," in it }).first().groupValues[1]
            val b = f.readBytes(); val size = b.size / 0.53
            for (at in listOf(0.44, 0.45, 0.455, 0.458, 0.46, 0.463, 0.466, 0.468)) {
                val from = (size * at).toInt(); val t = System.nanoTime()
                val landed = DeflateJump.unpack(b.copyOfRange(from, minOf(b.size, from + 5_000_000)), inflate)
                val find = landed?.let { findInMiddle(it, MpasField.UH25) }
                val ms = (System.nanoTime() - t) / 1_000_000
                val same = (find as? MiddleFind.Found)?.let { java.security.MessageDigest.getInstance("MD5").digest(it.message).joinToString("") { x -> "%02x".format(x) } == hash }
                val firstSure = landed?.let { l -> l.zeros.indices.reversed().firstOrNull { l.zeros[it] != l.ones[it] } }
                println("${f.name} at $at: ${find?.let { it::class.simpleName }} same=$same ${ms} ms, last unsure byte $firstSure of ${landed?.zeros?.size}")
                assertTrue(same != false, "a wrong message was believed")
            }
        }
    }
}
