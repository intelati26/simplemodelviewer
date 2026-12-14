package simplemodelview

/**
 * NOAA's NOMADS "grib filter" crops a GFS file to a box and picks the fields on the server, so a region comes as a small GRIB2 file (tens of kilobytes) instead
 * of whole global messages. The same GFS run as the AWS copy; the app finds runs and frames on AWS and asks NOMADS for the data, and falls back to the AWS
 * byte ranges when NOMADS does not answer (see [GfsRepository]).
 */
object Nomads {
    const val GFS_FILTER = "https://nomads.ncep.noaa.gov/cgi-bin/filter_gfs_0p25.pl"
}

/** How a message is named in the filter's request and in the file it returns: parameter and level. */
class GfsCropSpec(val variable: String, val levelParam: String, val category: Int, val number: Int, val levelType: Int, val levelValue: Int)

/** The filter's names for a [GfsMessage], or null when this app does not know the field. */
fun gfsCropSpec(message: GfsMessage): GfsCropSpec? {
    val (category, number) = when (message.variable) {
        "HGT" -> 3 to 5; "UGRD" -> 2 to 2; "VGRD" -> 2 to 3; "TMP" -> 0 to 0; "RH" -> 1 to 1; "DPT" -> 0 to 6
        "PRMSL" -> 3 to 1; "PWAT" -> 1 to 3; "CAPE" -> 7 to 6; "CIN" -> 7 to 7
        "ABSV" -> 2 to 10; "CRAIN" -> 1 to 192; "CFRZR" -> 1 to 193; "CICEP" -> 1 to 194; "CSNOW" -> 1 to 195      // (the precipitation type flags)
        "REFC" -> 16 to 196; "REFD" -> 16 to 195
        "APCP" -> 1 to 8; "SNOD" -> 1 to 11; "WEASD" -> 1 to 13; "CPOFP" -> 1 to 39                                                        // (precipitation, both its totals, and snow depth)
        "LCDC" -> 6 to 3; "MCDC" -> 6 to 4; "HCDC" -> 6 to 5                                       // (low, middle and high cloud cover)                                              // (simulated reflectivity)
        else -> return null
    }
    val level = message.level
    return when {
        level.endsWith(" mb") -> level.removeSuffix(" mb").toIntOrNull()?.let { GfsCropSpec(message.variable, "lev_${it}_mb", category, number, 100, it * 100) }
        level == "low cloud layer" -> GfsCropSpec(message.variable, "lev_low_cloud_layer", category, number, 214, 0)
        level == "middle cloud layer" -> GfsCropSpec(message.variable, "lev_middle_cloud_layer", category, number, 224, 0)
        level == "high cloud layer" -> GfsCropSpec(message.variable, "lev_high_cloud_layer", category, number, 234, 0)
        level == "1000 m above ground" -> GfsCropSpec(message.variable, "lev_1000_m_above_ground", category, number, 103, 1000)
        level == "180-0 mb above ground" -> GfsCropSpec(message.variable, "lev_180-0_mb_above_ground", category, number, 108, 18000)
        level == "255-0 mb above ground" -> GfsCropSpec(message.variable, "lev_255-0_mb_above_ground", category, number, 108, 25500)
        level == "2 m above ground" -> GfsCropSpec(message.variable, "lev_2_m_above_ground", category, number, 103, 2)
        level == "mean sea level" -> GfsCropSpec(message.variable, "lev_mean_sea_level", category, number, 101, 0)
        level == "surface" -> GfsCropSpec(message.variable, "lev_surface", category, number, 1, 0)
        // (the composite reflectivity is on the "entire atmosphere" level, which is not the "single layer" one of precipitable water and cloud)
        level == "entire atmosphere" -> GfsCropSpec(message.variable, "lev_entire_atmosphere", category, number, 10, 0)
        level.startsWith("entire atmosphere") -> GfsCropSpec(message.variable, "lev_entire_atmosphere_%28considered_as_a_single_layer%29", category, number, 200, 0)
        else -> null
    }
}

/**
 * The filter request for [messages] of a GFS [file] (an [NbmFile] of the GFS bucket) inside [region] (west, south, east, north in degrees, west-negative): every
 * variable at every level named (the filter returns each combination that exists, so a message may come that was not asked for), and the box in 0..360 east.
 */
fun nomadsGfsUrl(file: NbmFile, messages: List<GfsMessage>, region: DoubleArray): String? {
    val specs = messages.map { gfsCropSpec(it) ?: return null }
    val run = civilFromEpoch(file.run)
    fun two(n: Int) = n.toString().padStart(2, '0')
    val name = file.key.substringAfterLast('/')
    fun east(lon: Double) = ((lon % 360.0) + 360.0) % 360.0
    fun num(v: Double) = ((v * 100).toLong() / 100.0).toString().removeSuffix(".0")
    val vars = specs.map { it.variable }.distinct().joinToString("") { "&var_$it=on" }
    val levels = specs.map { it.levelParam }.distinct().joinToString("") { "&$it=on" }
    return "${Nomads.GFS_FILTER}?dir=%2Fgfs.${run[0]}${two(run[1])}${two(run[2])}%2F${two(run[3])}%2Fatmos&file=$name$vars$levels" +
        "&subregion=&toplat=${num(region[3])}&leftlon=${num(east(region[0]))}&rightlon=${num(east(region[2]))}&bottomlat=${num(region[1])}"
}

/** The messages of a GRIB2 file of several messages (the filter returns one per variable and level), each as its own bytes; anything that is not a message is dropped. */
fun splitGribMessages(bytes: ByteArray): List<ByteArray> {
    val out = ArrayList<ByteArray>()
    var at = 0
    while (at + 16 <= bytes.size) {
        if (bytes[at] != 'G'.code.toByte() || bytes[at + 1] != 'R'.code.toByte() || bytes[at + 2] != 'I'.code.toByte() || bytes[at + 3] != 'B'.code.toByte()) { at += 1; continue }
        var length = 0L
        for (i in 8 until 16) length = (length shl 8) or (bytes[at + i].toLong() and 0xFF)
        if (length < 20 || at + length > bytes.size) break
        out += bytes.copyOfRange(at, at + length.toInt())
        at += length.toInt()
    }
    return out
}

/**
 * The hours a GRIB2 accumulation covers (the length of the time range of product template 4.8), or null for a message that is no accumulation. A cropped file
 * holds both precipitation totals under one name and level (the one since the last 6-hour mark and the one since the run began): only this tells them apart.
 */
fun gribAccumulationHours(message: ByteArray): Int? {
    fun u(at: Int, n: Int): Long { var v = 0L; for (i in 0 until n) v = (v shl 8) or (message[at + i].toLong() and 255); return v }
    var at = 16
    while (at + 5 <= message.size) {
        val length = u(at, 4).toInt()
        if (length < 5) return null
        if ((message[at + 4].toInt() and 255) == 4) {
            if (at + 53 > message.size || u(at + 7, 2) != 8L) return null
            val hours = u(at + 49, 4).toInt()
            return when (message[at + 48].toInt() and 255) { 1 -> hours; 2 -> hours * 24; else -> null }
        }
        at += length
    }
    return null
}

/** Which of the [spans] (hours; null: no accumulation) of messages with one name and level is the one tagged [tag]: "total" the longest, "bucket" the shortest, else the first. */
fun pickAccumulation(spans: List<Int?>, tag: String): Int = when (tag) {
    "total" -> spans.indices.maxByOrNull { spans[it] ?: -1 } ?: 0
    "bucket" -> spans.indices.minByOrNull { spans[it] ?: Int.MAX_VALUE } ?: 0
    else -> 0
}

/** True when a decoded message is [spec]'s (parameter and level). */
fun GribMeta.matches(spec: GfsCropSpec) = category == spec.category && number == spec.number && levelType == spec.levelType && levelValue == spec.levelValue
