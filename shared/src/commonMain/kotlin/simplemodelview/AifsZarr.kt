package simplemodelview

import kotlinx.serialization.json.*

/**
 * ECMWF's AIFS Single as dynamical.org serves it, a zarr v3 store (CC BY 4.0, ECMWF open data).
 * A data array is [init, lead, latitude, longitude] at 0.25 degrees, latitude from north to south. One object ("shard") holds a whole run of one
 * variable; inside it are blosc chunks of all 61 leads over about 60 x 60 degrees, and an index of their byte ranges at the end. So a region is
 * the index plus a few range reads, and it comes with every forecast hour.
 */
class AifsZarr(private val http: Http, private val inflate: (ByteArray) -> ByteArray, private val base: String = BASE) {
    /** One variable's box: [planes] has one field per lead, row 0 = south, west to east. */
    class Box(val init: Long, val leadHours: IntArray, val columns: Int, val rows: Int, val southLat: Double, val westLon: Double, val step: Double,
              val planes: List<FloatArray>, val bytesRead: Long)

    private var metadata: JsonObject? = null
    private var starts: LongArray? = null
    private var leadsSeen: IntArray? = null

    /** Forgets what has been read of the store's index, so that newer runs show. */
    fun refresh() { metadata = null; starts = null }

    private suspend fun meta(name: String): JsonObject {
        val all = metadata ?: whole("$base/zarr.json").let { bytes ->
            reading { Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("consolidated_metadata").jsonObject.getValue("metadata").jsonObject }
        }.also { metadata = it }
        return all[name]?.jsonObject ?: throw RefsException("AIFS has no $name")
    }

    private suspend fun whole(url: String): ByteArray {
        val r = http.get(url)
        if (r.status != 200) throw RefsException("AIFS could not be read (HTTP ${r.status})")
        return r.body
    }

    /** A one-dimensional coordinate that is stored as a single chunk of 8-byte numbers. */
    private suspend fun coordinate(name: String): LongArray {
        val bytes = inflate(whole("$base/$name/c/0"))
        return LongArray(bytes.size / 8) { long(bytes, it * 8) }
    }

    /** The start times (epoch seconds) of the runs in the store, oldest first. */
    suspend fun runs(): LongArray {
        starts?.let { return it }
        val count = meta("init_time").ints("shape")[0]
        return coordinate("init_time").copyOf(count).also { starts = it }
    }

    /** The newest runs that are whole (every lead written), newest first. */
    suspend fun wholeRuns(count: Int): List<Long> {
        val all = runs()
        val last = leadHours().last() * 3600.0
        val written = try { coordinate("ingested_forecast_length") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val whole = all.indices.reversed().asSequence().filter { written == null || it >= written.size || !(Double.fromBits(written[it]) < last) }.take(count).map { all[it] }.toList()
        return whole
    }

    suspend fun leadHours(): IntArray = leadsSeen ?: coordinate("lead_time").let { raw -> IntArray(raw.size) { (Double.fromBits(raw[it]) / 3600).toInt() } }.also { leadsSeen = it }

    /** [variable] of run number [run] (an index into [runs]) over the box; longitudes west negative, no crossing of the date line. */
    suspend fun box(variable: String, run: Int, west: Double, south: Double, east: Double, north: Double): Box {
        val array = meta(variable)
        val shape = array.ints("shape")          // init, lead, lat, lon
        val sharding = array.getValue("codecs").jsonArray[0].jsonObject
        if (sharding.getValue("name").jsonPrimitive.content != "sharding_indexed") throw RefsException("AIFS $variable is not stored as expected")
        val chunk = sharding.getValue("configuration").jsonObject.ints("chunk_shape")
        val shard = array.getValue("chunk_grid").jsonObject.getValue("configuration").jsonObject.ints("chunk_shape")
        if (chunk.size != 4 || shard.size != 4 || chunk[0] != 1 || shard[0] != 1 || chunk[1] != shape[1] || west >= east || south >= north)
            throw RefsException("AIFS $variable has a layout or a box this reader does not handle")
        val step = 180.0 / (shape[2] - 1)
        val top = ((90 - north) / step).toInt().coerceIn(0, shape[2] - 1)
        val bottom = kotlin.math.ceil((90 - south) / step).toInt().coerceIn(top, shape[2] - 1)
        val left = ((west + 180) / step).toInt().coerceIn(0, shape[3] - 1)
        val right = kotlin.math.ceil((east + 180) / step).toInt().coerceIn(left, shape[3] - 1)
        val rows = bottom - top + 1
        val columns = right - left + 1
        val leads = shape[1]
        val planes = List(leads) { FloatArray(rows * columns) { Float.NaN } }

        // the index: (offset, length) for every chunk of the shard, latitude then longitude, and a CRC of those
        val across = shard[3] / chunk[3]
        val count = shard[2] / chunk[2] * across
        val url = "$base/$variable/c/$run/0/0/0"
        val tail = http.getTail(url, count * 16 + 4)
        if (tail.status != 206 || tail.body.size != count * 16 + 4) throw RefsException("AIFS $variable: that run is not there (HTTP ${tail.status})")
        if (crc32c(tail.body, count * 16) != int(tail.body, count * 16)) throw RefsException("AIFS $variable: the chunk index is damaged")
        var read = tail.body.size.toLong()

        for (cy in top / chunk[2]..bottom / chunk[2]) for (cx in left / chunk[3]..right / chunk[3]) {
            val entry = (cy * across + cx) * 16
            val offset = long(tail.body, entry)
            val length = long(tail.body, entry + 8)
            if (offset == -1L && length == -1L) continue          // (never written: stays NaN)
            val part = http.getRange(url, offset, offset + length - 1)
            if (part.status != 206 || part.body.size.toLong() != length) throw RefsException("AIFS $variable could not be read (HTTP ${part.status})")
            read += length
            val values = inflate(part.body)
            if (values.size != leads * chunk[2] * chunk[3] * 4) throw RefsException("AIFS $variable: a chunk has the wrong size")
            val y0 = cy * chunk[2]
            val x0 = cx * chunk[3]
            for (t in 0 until leads) for (y in maxOf(top, y0)..minOf(bottom, y0 + chunk[2] - 1)) for (x in maxOf(left, x0)..minOf(right, x0 + chunk[3] - 1)) {
                val at = ((t * chunk[2] + (y - y0)) * chunk[3] + (x - x0)) * 4
                planes[t][(bottom - y) * columns + (x - left)] = Float.fromBits(int(values, at))
            }
        }
        return Box(runs()[run], leadHours(), columns, rows, 90 - bottom * step, -180 + left * step, step, planes, read)
    }

    private fun JsonObject.ints(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.int }

    companion object {
        const val BASE = "https://data.dynamical.org/ecmwf/aifs-single/forecast/latest.zarr"

        private fun int(b: ByteArray, at: Int): Int = (0..3).fold(0) { v, i -> v or ((b[at + i].toInt() and 0xff) shl (8 * i)) }
        private fun long(b: ByteArray, at: Int): Long = (int(b, at).toLong() and 0xffffffffL) or (int(b, at + 4).toLong() shl 32)

        /** CRC-32C (Castagnoli), the check zarr puts after a shard's index. */
        fun crc32c(b: ByteArray, length: Int): Int {
            var crc = -1
            for (i in 0 until length) {
                crc = crc xor (b[i].toInt() and 0xff)
                repeat(8) { crc = (crc ushr 1) xor (0x82F63B78.toInt() and -(crc and 1)) }
            }
            return crc.inv()
        }
    }
}
