package simplemodelview

/** One day's part of the Weather Prediction Center's Excessive Rainfall Discussion: its valid line, a shouted headline if any, and the paragraphs. */
data class EroSection(val days: IntRange, val valid: String?, val headline: String?, val paragraphs: List<String>)

/** The WPC's Excessive Rainfall Discussion (AFOS QPFERD): one product with a section for Day 1, Day 2, Day 3 and "Day 4 and Day 5". */
object EroText {
    /** The backup: the Iowa Environmental Mesonet's archive of the NWS's texts. */
    const val URL = "https://mesonet.agron.iastate.edu/cgi-bin/afos/retrieve.py?pil=QPFERD&limit=1&fmt=text"

    private val header = Regex("""^Day (\d)(?: and Day (\d))?\s*$""")

    /** The newest discussion: from api.weather.gov (filed under quantitative precipitation forecasts), and from the archive when that has none. */
    suspend fun fetch(http: Http): List<EroSection> {
        NwsProducts.newest(http, "QPF", "FOUS30")?.let { parse(it) }?.takeIf { it.isNotEmpty() }?.let { return it }
        val reply = http.get(URL)
        if (reply.status != 200) throw IllegalStateException("WPC's rainfall discussion could not be read (HTTP ${reply.status}).")
        return parse(reply.body.decodeToString()).ifEmpty { throw IllegalStateException("WPC has no rainfall discussion posted.") }
    }

    fun parse(raw: String): List<EroSection> {
        val lines = raw.replace("\r", "").lines().map { it.trimEnd() }
        val starts = lines.indices.filter { header.matches(lines[it]) }
        return starts.mapIndexed { n, at ->
            val m = header.matchEntire(lines[at])!!
            val first = m.groupValues[1].toInt()
            val last = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: first
            val end = starts.getOrNull(n + 1) ?: lines.size
            val body = lines.subList(at + 1, end)
            val valid = body.firstOrNull { it.startsWith("Valid ") }?.removePrefix("Valid ")
            val paragraphs = body.filter { !it.startsWith("Valid ") }.joinToString("\n").split(Regex("\n\\s*\n"))
                .map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }
                .filter { it.isNotEmpty() && it != "$$" && !(it.length < 25 && ' ' !in it) &&   // (the forecaster's name)
                     !Regex("""^Day \d threat area""").containsMatchIn(it) }
            val headline = paragraphs.firstOrNull()?.takeIf { it.startsWith("...") && it.endsWith("...") && "RISK" in it }
            EroSection(first..last, valid, headline?.trim('.')?.trim(), paragraphs.filter { it != headline })
        }
    }

    /** The section that covers [day], or null. */
    fun forDay(sections: List<EroSection>, day: Int) = sections.firstOrNull { day in it.days }
}
