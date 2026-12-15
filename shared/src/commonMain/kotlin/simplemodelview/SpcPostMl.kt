package simplemodelview

/** One file of SPC's machine-learning severe probabilities from GEFS: [product] (e.g. "severe_std") for the 24 hours ending [lead] hours after the run [run]. */
class SpcPostFile(val url: String, val run: Long, val lead: Int, val product: String) {
    /** The end of the 24-hour period the file covers, epoch seconds. */
    val end: Long get() = run + lead * 3600L
}

/**
 * SPC's `gefs_mlp` files on NOMADS (`spc_post/prod/spc_post.<date>/gefs_mlp/spc_post.t00z.gefsmlp_severe_std.f084.grib2`): the chance of severe weather (standard and significant)
 * in a 24-hour period, a day of the outlook (12Z to 12Z) per file, out to about 8.5 days. A small GRIB2 file (about 5 kB) on a latitude / longitude grid. Checked 2026-12-15:
 * `severe` has leads 084 to 204 of the 00Z run (072 to 192 of the 12Z run) in steps of 24 hours.
 */
object SpcPostMl {
    const val BASE = "https://nomads.ncep.noaa.gov/pub/data/nccf/com/spc_post/prod"

    fun directory(date: String) = "$BASE/spc_post.$date/gefs_mlp/"

    /** The files of [product] in the listing (HTML) of a day's directory, [date] as yyyymmdd. */
    fun parse(listing: String, date: String, product: String): List<SpcPostFile> {
        val year = date.substring(0, 4).toInt(); val month = date.substring(4, 6).toInt(); val day = date.substring(6, 8).toInt()
        val pattern = Regex("""spc_post\.t(\d\d)z\.gefsmlp_${Regex.escape(product)}\.f(\d{3})\.grib2""")
        return pattern.findAll(listing).map { it.groupValues }.distinct().map { (name, hour, lead) ->
            SpcPostFile(directory(date) + name, epochOf(year, month, day, hour.toInt(), 0, 0), lead.toInt(), product)
        }.toList()
    }

    /** The newest run's file whose 24 hours end at [dayEnd] (within an hour), or null. */
    fun pick(files: List<SpcPostFile>, dayEnd: Long): SpcPostFile? =
        files.filter { kotlin.math.abs(it.end - dayEnd) <= 3600L }.maxByOrNull { it.run }

    /** The scale of the probabilities (percent, from, color): SPC's usual outlook colors, with two light first bands (1 and 2%: the owner finds 2% interesting): the chances run low (a December day tops out near 2%). */
    val scale = listOf(1 to 0xDCEFDC, 2 to 0xA8D5A8, 5 to 0x8B4726, 10 to 0xFFC800, 15 to 0xFF0000, 30 to 0xFF00FF, 45 to 0x912CEE)
}
