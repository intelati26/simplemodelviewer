package simplemodelview

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class AifsZarrTest {
    private fun le(v: Long, bytes: Int) = ByteArray(bytes) { (v ushr (8 * it)).toByte() }

    @Test fun crcMatchesTheStandardCheckValue() {
        assertEquals(0xE3069283.toInt(), AifsZarr.crc32c("123456789".encodeToByteArray(), 9))
    }

    /** A made-up store of 90 degree cells (3 rows north to south, 4 columns) in chunks of 2 x 2, two leads; "blosc" is left out. */
    @Test fun cutsABoxFromSeveralChunksSouthRowFirst() = runTest {
        fun value(t: Int, y: Int, x: Int) = (100 * t + 10 * y + x).toFloat()
        val chunks = listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).map { (cy, cx) ->
            (0 until 2).flatMap { t -> (0 until 2).flatMap { y -> (0 until 2).map { x -> value(t, cy * 2 + y, cx * 2 + x) } } }
                .fold(ByteArray(0)) { all, v -> all + le(v.toRawBits().toLong(), 4) }
        }
        var at = 0L
        val index = chunks.fold(ByteArray(0)) { all, c -> (all + le(at, 8) + le(c.size.toLong(), 8)).also { at += c.size } }
        val shard = chunks.fold(ByteArray(0)) { all, c -> all + c } + index + le(AifsZarr.crc32c(index, index.size).toLong(), 4)
        val meta = """{"consolidated_metadata":{"metadata":{
            "init_time":{"shape":[1]},
            "v":{"shape":[1,2,3,4],"chunk_grid":{"configuration":{"chunk_shape":[1,2,4,4]}},
                 "codecs":[{"name":"sharding_indexed","configuration":{"chunk_shape":[1,2,2,2]}}]}}}}"""
        val files = mapOf("x/zarr.json" to meta.encodeToByteArray(), "x/init_time/c/0" to le(7200, 8),
            "x/lead_time/c/0" to le(0.0.toRawBits(), 8) + le(21600.0.toRawBits(), 8), "x/v/c/0/0/0/0" to shard)
        val http = object : Http {
            override suspend fun get(url: String) = files[url]?.let { HttpResult(200, it) } ?: HttpResult(404, ByteArray(0))
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = HttpResult(206, files.getValue(url).copyOfRange(first.toInt(), lastInclusive.toInt() + 1))
            override suspend fun getTail(url: String, count: Int) = files.getValue(url).let { HttpResult(206, it.copyOfRange(it.size - count, it.size)) }
        }
        val box = AifsZarr(http, { it }, "x").box("v", 0, -90.0, -90.0, 0.0, 0.0)          // rows 1..2 (0 and -90), columns 1..2 (-90 and 0)
        assertEquals(2, box.columns); assertEquals(2, box.rows)
        assertEquals(-90.0, box.southLat); assertEquals(-90.0, box.westLon)
        assertEquals(7200L, box.init); assertContentEquals(intArrayOf(0, 6), box.leadHours)
        assertContentEquals(floatArrayOf(value(1, 2, 1), value(1, 2, 2), value(1, 1, 1), value(1, 1, 2)), box.planes[1])
    }
}
