package simplemodelview

/** Unpacks raw deflate data (no gzip header) as far as it goes: [Inflated.damaged] when it met something that is not deflate, rather than the end of what it was given. */
fun interface RawInflate { fun inflate(bytes: ByteArray, maxOut: Int): Inflated }

class Inflated(val bytes: ByteArray, val damaged: Boolean)

/**
 * Reading a gzipped file from its middle. Deflate has no index, but it is made of blocks, and a block that begins with its own code tables can be told from noise: so the
 * first one after the jump is looked for bit by bit, and unpacking begins there. What such a block copies from the 32 KB before it is not known; those bytes come out wrong,
 * and may be copied on. So the data is unpacked twice, over a past of zeros and over one of 0xFF: a byte that came from the unknown past differs between the two, and one
 * that is the same in both is what the file holds.
 */
object DeflateJump {
    private const val WINDOW = 32768
    /** A block start is believed when this much of the file unpacks from it without an error (a chance one fails within a few hundred bytes). */
    private const val TRY_BYTES = 48 * 1024

    /** The two unpackings of what follows a jump: [zeros] and [ones] are of one length, and a byte that is the same in both is right. */
    class Landed(val zeros: ByteArray, val ones: ByteArray) {
        /** Whether nothing in [from] until [until] came from before the jump. */
        fun certain(from: Int, until: Int): Boolean {
            if (from < 0 || until > zeros.size || until > ones.size) return false
            for (i in from until until) if (zeros[i] != ones[i]) return false
            return true
        }
    }

    /** [bytes] (a piece from the middle of a deflate stream) unpacked from the first block found in it; null when there is none. */
    fun unpack(bytes: ByteArray, inflate: RawInflate, maxOut: Int = 64 * 1024 * 1024): Landed? {
        val lastBit = (bytes.size - 32L) * 8
        var bit = 0L
        while (bit < lastBit) {
            if (looksLikeBlock(bytes, bit)) {
                val left = bytes.size - (bit / 8).toInt()
                val first = inflate.inflate(after(bytes, bit, minOf(TRY_BYTES, left), 0), maxOut)
                if (!first.damaged && first.bytes.size > WINDOW) {
                    val zeros = inflate.inflate(after(bytes, bit, left, 0), maxOut)
                    val ones = inflate.inflate(after(bytes, bit, left, 0xFF), maxOut)
                    if (!zeros.damaged && !ones.damaged) return Landed(zeros.bytes.copyOfRange(WINDOW, zeros.bytes.size), ones.bytes.copyOfRange(WINDOW, ones.bytes.size))
                }
            }
            bit++
        }
        return null
    }

    /** The stream from [bit] on, moved to begin on a byte, behind a stored block of 32 KB of [fill] that stands for the past it may copy from. */
    private fun after(bytes: ByteArray, bit: Long, count: Int, fill: Int): ByteArray {
        val out = ByteArray(5 + WINDOW + count)
        out[2] = 0x80.toByte(); out[3] = 0xFF.toByte(); out[4] = 0x7F            // (a stored block, not the last: its length, 32768, and the length's complement)
        if (fill != 0) out.fill(fill.toByte(), 5, 5 + WINDOW)
        val from = (bit / 8).toInt(); val shift = (bit % 8).toInt()
        if (shift == 0) bytes.copyInto(out, 5 + WINDOW, from, minOf(from + count, bytes.size))
        else for (i in 0 until count) {
            val low = (bytes[from + i].toInt() and 255) ushr shift
            val high = if (from + i + 1 < bytes.size) (bytes[from + i + 1].toInt() and 255) shl (8 - shift) else 0
            out[5 + WINDOW + i] = (low or high).toByte()
        }
        return out
    }

    /** Whether a block with its own code tables may begin at [bit]: its type, sensible table sizes, and code lengths that make a full code (about one bit in some thousands passes by chance). */
    internal fun looksLikeBlock(b: ByteArray, bit: Long): Boolean {
        val head = bits(b, bit, 17)
        if (head and 7 != 4) return false                       // not the last block (0), type 2 (its low bit first)
        if ((head shr 3) and 31 > 29 || (head shr 8) and 31 > 29) return false
        val codes = ((head shr 13) and 15) + 4
        var room = 0
        for (i in 0 until codes) { val length = bits(b, bit + 17 + 3L * i, 3); if (length > 0) room += 128 shr length }
        return room == 128
    }

    private fun bits(b: ByteArray, bit: Long, count: Int): Int {
        val at = (bit / 8).toInt()
        var v = 0
        for (k in 0 until 4) v = v or ((b.getOrElse(at + k) { 0 }.toInt() and 255) shl (8 * k))
        return (v ushr (bit % 8).toInt()) and ((1 shl count) - 1)
    }
}

/**
 * A field read from the middle of an MPAS hour. Both models write an hour's messages in one order; [rank] is the message's place among those near it ([mpasRank]), [jump] the share
 * of the gzipped hour to begin reading at and [bytes] how much to read first (measured on six hours of both models, F07 to F36, 2026-12-25; a miss reads on or backs up).
 */
enum class MpasField(val id: String, val category: Int, val number: Int, val levelType: Int, val top: Int, val bottom: Int, val rank: Int, val jump: Double, val bytes: Long) {
    UPDRAFT("WMAX", 2, 220, 108, 40000, 100000, 1, 0.432, 4_200_000),
    DOWNDRAFT("WMIN", 2, 221, 108, 40000, 100000, 2, 0.432, 4_200_000),
    UH25("UH25", 7, 199, 103, 5000, 2000, 6, 0.461, 3_200_000),
    UH03("UH03", 7, 199, 103, 3000, 0, 10, 0.482, 3_200_000);
}

/** What landing in the middle of an MPAS hour showed of the message wanted. */
sealed class MiddleFind {
    class Found(val message: ByteArray) : MiddleFind()
    /** The message is further on (or cut off by the end of what was read), or before what was read. */
    object Later : MiddleFind()
    object Earlier : MiddleFind()
    /** No message at all, or one that cannot be vouched for. */
    object Nothing : MiddleFind()
}

/**
 * Where a message stands in an MPAS hour's order around its middle: the isobaric levels (0), the hour's strongest updraft and downdraft (1, 2), the low-level vertical velocity and
 * the two reflectivities (3 to 5), the helicities of 2 to 5, 0 to 2 and 0 to 3 km, the maximum before the minimum (6 to 11), and all that follows (12).
 */
private fun mpasRank(category: Int, number: Int, level: Int, top: Int): Int = when {
    level == 100 -> 0
    category == 2 && number == 220 -> 1
    category == 2 && number == 221 -> 2
    category == 2 && number == 9 -> 3
    category == 16 && number == 198 -> 4
    category == 16 -> 5
    category == 7 && (number == 199 || number == 200) && top in intArrayOf(5000, 2000, 3000) -> 6 + 2 * intArrayOf(5000, 2000, 3000).indexOf(top) + (number - 199)
    else -> 12
}

/** [want] in what [landed] shows of an MPAS hour, or which way it lies. The other known fields that were whole there too are given to [also]. */
fun findInMiddle(landed: DeflateJump.Landed, want: MpasField, also: (MpasField, ByteArray) -> Unit = { _, _ -> }): MiddleFind {
    val b = landed.zeros
    fun u8(at: Int) = b[at].toInt() and 255
    fun u32(at: Int) = (u8(at) shl 24) or (u8(at + 1) shl 16) or (u8(at + 2) shl 8) or u8(at + 3)
    var at = 0
    var found: ByteArray? = null
    var before = false; var after = false; var cut = false; var doubtful = false
    while (at + 16 <= b.size) {
        if (!(u8(at) == 0x47 && u8(at + 1) == 0x52 && u8(at + 2) == 0x49 && u8(at + 3) == 0x42 && u8(at + 7) == 2 && u32(at + 8) == 0)) { at++; continue }
        val length = u32(at + 12)
        var p = at + 16
        while (p + 5 <= b.size && u8(p + 4) < 4 && u32(p) in 5..10_000) p += u32(p)
        if (length < 100 || length > 1 shl 28 || p + 34 > b.size || u8(p + 4) != 4 || !landed.certain(at, at + 16) || !landed.certain(p, p + 34)) { at++; continue }
        val discipline = u8(at + 6); val category = u8(p + 9); val number = u8(p + 10); val level = u8(p + 22); val top = u32(p + 24); val bottom = u32(p + 30)
        val field = MpasField.entries.firstOrNull { discipline == 0 && it.category == category && it.number == number && it.levelType == level && it.top == top && it.bottom == bottom }
        if (field != null) {
            val end = at + length
            if (end > b.size || end > landed.ones.size) { if (field == want) cut = true }
            else if (landed.certain(at, end) && (1..4).all { u8(end - it) == 0x37 }) { val whole = b.copyOfRange(at, end); if (field == want) found = whole else also(field, whole) }
            else if (field == want) doubtful = true
        }
        if (field != want) { if (mpasRank(category, number, level, top) < want.rank) before = true else after = true }
        at += minOf(length, b.size - at)
    }
    return when {
        found != null -> MiddleFind.Found(found)
        cut -> MiddleFind.Later
        doubtful || before && after -> MiddleFind.Nothing          // (it was passed, and could not be read)
        before -> MiddleFind.Later
        after -> MiddleFind.Earlier
        else -> MiddleFind.Nothing
    }
}
