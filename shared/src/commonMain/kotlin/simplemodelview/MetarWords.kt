package simplemodelview

import kotlin.math.roundToInt

private val FALLING = mapOf(
    "RA" to "rain", "DZ" to "drizzle", "SN" to "snow", "SG" to "snow grains", "IC" to "ice crystals", "PL" to "sleet", "GR" to "hail",
    "GS" to "small hail", "UP" to "unknown precipitation",
)
private val IN_THE_AIR = mapOf(
    "BR" to "mist", "FG" to "fog", "FU" to "smoke", "VA" to "volcanic ash", "DU" to "dust", "SA" to "sand", "HZ" to "haze", "PY" to "spray",
    "PO" to "dust whirls", "SQ" to "squalls", "FC" to "funnel cloud", "SS" to "sandstorm", "DS" to "dust storm",
)
private val DESCRIPTORS = setOf("MI", "PR", "BC", "DR", "BL", "SH", "TS", "FZ")

/** Present weather in plain words ("FZFG" is "Freezing fog", "-SN BR" is "Light snow, mist"); a group that is not known stays as sent. Null when there is none. */
fun weatherWords(weather: String?): String? = weather?.split(' ')?.filter { g -> g.any { it.isLetter() } }?.takeIf { it.isNotEmpty() }
    ?.joinToString(", ") { groupWords(it) ?: it }?.replaceFirstChar { it.uppercase() }

/** One group of present weather in words, or null when a part of it is not known. */
private fun groupWords(group: String): String? {
    var rest = group
    val recent = rest.startsWith("RE").also { if (it) rest = rest.drop(2) }
    val sign = rest.firstOrNull()?.takeIf { it == '-' || it == '+' }?.also { rest = rest.drop(1) }
    val near = rest.startsWith("VC").also { if (it) rest = rest.drop(2) }
    if (rest.isEmpty() || rest.length % 2 != 0) return null
    val parts = rest.chunked(2)
    val descriptor = parts.first().takeIf { it in DESCRIPTORS }
    val kinds = if (descriptor == null) parts else parts.drop(1)
    val names = kinds.map { FALLING[it] ?: IN_THE_AIR[it] ?: return null }
    val what = names.joinToString(" and ")
    val strength = when (sign) { '-' -> "light "; '+' -> "heavy "; else -> "" }
    val words = when {
        descriptor == "TS" -> if (names.isEmpty()) "thunderstorm" else "thunderstorm with $strength$what"
        descriptor == "SH" -> strength + if (names.isEmpty()) "showers" else "$what showers"
        names.isEmpty() -> return null
        descriptor == "FZ" -> "${strength}freezing $what"
        descriptor == "BL" -> "${strength}blowing $what"
        descriptor == "DR" -> "low drifting $what"
        descriptor == "MI" -> "shallow $what"
        descriptor == "BC" -> "patches of $what"
        descriptor == "PR" -> "$what over part of the airport"
        sign == '+' && kinds == listOf("FC") -> "tornado or waterspout"
        else -> strength + what
    }
    return (if (recent) "recent " else "") + words + if (near) " nearby" else ""
}

/** The report itself: without the remarks and without the forecast some countries add. */
private fun reportBody(raw: String): String = raw.split(Regex("\\s(RMK|TEMPO|BECMG|NOSIG)\\b"), limit = 2).first()

// (a few stations write "<1/4SM" for M1/4SM, and some in the Pacific whole kilometers)
private val MILES = Regex("(?:^|\\s)(?:(\\d+)\\s)?([MP<>])?(\\d+(?:/\\d+)?)SM(?=\\s|$)")
private val KILOMETERS = Regex("(?:^|\\s)(\\d+)KM(?=\\s|$)")
private val METERS = Regex("(?:^|\\s)(\\d{4})(?:NDV)?(?=\\s|$)")

/** The visibility of a raw report in words, in the units it was sent in (miles or meters), or null. */
fun visibilityWords(raw: String): String? {
    val body = reportBody(raw)
    MILES.find(body)?.let { found ->
        val (whole, limit, number) = found.destructured
        val miles = if (whole.isEmpty()) number else "$whole $number"
        val unit = if (miles == "1" || (whole.isEmpty() && '/' in number)) "mile" else "miles"
        return "Visibility " + when {
            limit == "M" || limit == "<" -> "under $miles $unit"
            limit == "P" || limit == ">" -> "over $miles $unit"
            miles == "10" -> "10 miles or more"
            else -> "$miles $unit"
        }
    }
    if (Regex("\\sCAVOK\\b") in body) return "Visibility 10 km or more"
    KILOMETERS.find(body)?.let { return "Visibility ${it.groupValues[1]} km" }
    val meters = METERS.find(body)?.groupValues?.get(1)?.toInt() ?: return null
    return "Visibility " + when {
        meters == 9999 -> "10 km or more"
        meters < 50 -> "under 50 m"
        meters < 1000 -> "$meters m"
        else -> "${meters / 1000}" + (if (meters % 1000 >= 100) ".${meters % 1000 / 100}" else "") + " km"
    }
}

private val LAYER = Regex("(?:^|\\s)(FEW|SCT|BKN|OVC|VV)(\\d{3})(CB|TCU)?")

private fun feet(hundreds: String): String {
    val ft = hundreds.toInt() * 100
    return (if (ft >= 1000) "${ft / 1000},${(ft % 1000).toString().padStart(3, '0')}" else "$ft") + " ft"
}

/** The clouds of a raw report in words, lowest first as sent (heights are above the ground), or null when it has none. */
fun cloudWords(raw: String): String? {
    val body = reportBody(raw)
    val layers = LAYER.findAll(body).map { found ->
        val (amount, height, tower) = found.destructured
        val at = feet(height)
        when (amount) {
            "FEW" -> "few clouds at $at"
            "SCT" -> "scattered clouds at $at"
            "BKN" -> "mostly cloudy at $at"
            "OVC" -> "overcast at $at"
            else -> if (height == "000") "sky hidden down to the ground" else "sky hidden above $at"
        } + when (tower) { "CB" -> " (thunderstorm cloud)"; "TCU" -> " (towering clouds)"; else -> "" }
    }.toList()
    if (layers.isNotEmpty()) return layers.joinToString(", ").replaceFirstChar { it.uppercase() }
    val tokens = body.split(' ')
    return when {
        "SKC" in tokens -> "Clear sky"
        "CLR" in tokens -> "No clouds below 12,000 ft"     // (as high as the automatic stations look)
        "NCD" in tokens -> "No clouds detected"
        "NSC" in tokens || "CAVOK" in tokens -> "No significant clouds"
        else -> null
    }
}

private val COMPASS = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")

private fun windWords(m: Metar): String? {
    val kt = m.windKt ?: return null
    if (kt == 0) return "Calm"
    fun mph(v: Int) = (v * 1.15078).roundToInt()
    val from = m.windDir?.let { "Wind from the " + COMPASS[((it + 22.5) / 45).toInt() % 8] } ?: "Wind"
    return "$from at ${mph(kt)} mph" + (m.gustKt?.let { ", gusting ${mph(it)}" } ?: "")
}

/** The whole report in plain words, one line each: weather, visibility, clouds, wind, temperature. What was not reported is left out. */
fun metarWords(m: Metar, celsius: Boolean): List<String> {
    val unit = if (celsius) "°C" else "°F"
    val temp = metarTemp(m.tempC, celsius)?.let { t -> "$t$unit" + (metarTemp(m.dewC, celsius)?.let { ", dewpoint $it$unit" } ?: "") }
    return listOfNotNull(weatherWords(m.weather), visibilityWords(m.raw), cloudWords(m.raw), windWords(m), temp)
}
