package simplemodelview

/**
 * Where the app opens: the page and, where the page has them, its product, area, time, point and place. Every way into the app is one of these: a widget tap, a notification,
 * the emulator scripts (`--es page mrms`) and a link (`simplemodelviewer://view?page=gfs&product=td2m&sector=Central&valid=1765400400`). Unknown or malformed values are
 * left out, never an error: a link opens what it can.
 */
data class StateConfig(
    val page: AppPage = AppPage.TODAY,
    /** The page's product id, as the page names it (REFS "cref", GFS "td2m", ...). */
    val product: String? = null,
    /** The region's name ("CONUS", "Central", ...). */
    val sector: String? = null,
    /** The valid time, epoch seconds. */
    val valid: Long? = null,
    /** The Overview's day: 1 to 3 their own tabs, 4 to 8 a day of the Days 4-8 tab. */
    val day: Int? = null,
    /** A point to put the crosshair on (with [lat]). */
    val lat: Double? = null,
    val lon: Double? = null,
    /** A saved place by name (the Today page and its forecast graph), and the graph's length in hours. */
    val place: String? = null,
    val hours: Int? = null,
    /** A special view of the page: [VIEW_SEVERE] (REFS: the severe set up), [VIEW_JET_DEW] (GFS: the 500 mb height and three winds over the dewpoint). */
    val view: String? = null,
) {
    /** The link form: only what is set. */
    fun toUri(): String {
        val q = buildList {
            add("page" to page.id)
            product?.let { add("product" to it) }
            sector?.let { add("sector" to it) }
            valid?.let { add("valid" to it.toString()) }
            day?.let { add("day" to it.toString()) }
            lat?.let { add("lat" to it.toString()) }
            lon?.let { add("lon" to it.toString()) }
            place?.let { add("place" to it) }
            hours?.let { add("hours" to it.toString()) }
            view?.let { add("view" to it) }
        }
        return "$SCHEME://view?" + q.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
    }

    /** A point when both halves are there and on the Earth. */
    val point: Pair<Double, Double>? get() = if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..360.0) lat to lon else null

    companion object {
        const val SCHEME = "simplemodelviewer"
        /** The longest forecast graph span a link may ask for (the graph's own longest is 10 days). */
        const val MAX_HOURS = 240
        const val VIEW_SEVERE = "severe"
        const val VIEW_JET_DEW = "jetdew"

        /** A link ([SCHEME] or `simplemodelview`, host `view`); null when it is not one of the app's. */
        fun parse(uri: String): StateConfig? {
            val rest = uri.trim().let { u ->
                listOf("$SCHEME://view", "simplemodelview://view").firstNotNullOfOrNull { p -> if (u.startsWith(p, ignoreCase = true)) u.substring(p.length) else null }
            } ?: return null
            if (rest.isNotEmpty() && !rest.startsWith("?") && !rest.startsWith("/")) return null
            val params = rest.substringAfter('?', "").substringBefore('#').split('&').mapNotNull { kv ->
                val k = kv.substringBefore('=', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                k.lowercase() to decode(kv.substringAfter('='))
            }.toMap()
            return from(params::get)
        }

        /**
         * From named values (an intent's extras, a link's query): `page`, `product`, `sector`, `valid` (epoch seconds; `now`; `day2` to `day8`, the Overview's day), `day`, `lat`,
         * `lon`, `place`, `hours`, `view`. Older names are read too: the page `analysis` (the radar page) and `outlook` (the Overview), the view `gfsSevere`, `severe=1`.
         */
        fun from(get: (String) -> String?): StateConfig {
            val pageName = get("page")
            val page = AppPage.named(pageName) ?: AppPage.TODAY
            val validText = get("valid")?.trim()
            val dayFromValid = validText?.lowercase()?.removePrefix("day")?.takeIf { validText.lowercase().startsWith("day") }?.toIntOrNull()
            val day = (get("day")?.toIntOrNull() ?: dayFromValid ?: if (pageName == "outlook") 1 else null)?.takeIf { it in 1..8 }
            val view = when (val v = get("view")) {
                "gfsSevere", VIEW_JET_DEW -> VIEW_JET_DEW
                VIEW_SEVERE -> VIEW_SEVERE
                null -> if (get("severe") == "1") VIEW_SEVERE else null
                else -> v.takeIf { it.isNotBlank() }
            }
            return StateConfig(
                page = page,
                product = get("product")?.takeIf { it.isNotBlank() },
                sector = get("sector")?.takeIf { it.isNotBlank() },
                valid = validText?.toLongOrNull()?.takeIf { it > 0 },
                day = day,
                lat = get("lat")?.toDoubleOrNull(),
                lon = get("lon")?.toDoubleOrNull(),
                place = get("place")?.takeIf { it.isNotBlank() },
                hours = get("hours")?.toIntOrNull()?.takeIf { it in 1..MAX_HOURS },          // (a link from any app or web page: the forecast graph's span is saved and drawn from it)
                view = view,
            )
        }

        private const val SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~"
        internal fun encode(s: String): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = (b.toInt() and 0xFF).toChar()
                if (c in SAFE) append(c) else { append('%'); append("0123456789ABCDEF"[(b.toInt() shr 4) and 15]); append("0123456789ABCDEF"[b.toInt() and 15]) }
            }
        }
        internal fun decode(s: String): String {
            val out = ArrayList<Byte>(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { out += v.toByte(); i += 3; continue }
                }
                if (c == '+') out += ' '.code.toByte() else out.addAll(c.toString().encodeToByteArray().toList())
                i += 1
            }
            return out.toByteArray().decodeToString()
        }
    }
}

/** The app's pages, by the names the app keeps them under. */
enum class AppPage(val id: String) {
    TODAY("today"), OVERVIEW("overview"), REFS("spc"), MRMS("mrms"), NBM("nbm"), GFS("gfs"), HOURLY("hourly"), POINT("point"), COMPARE("compare");

    companion object {
        /** A page by its name, or an older or friendlier one: `refs` the REFS page, `analysis` the radar page, `outlook` the Overview, `hrrr` / `rrfs` the hourly page. */
        fun named(name: String?): AppPage? {
            val n = name?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.id == n } ?: when (n) {
                "refs" -> REFS; "analysis", "radar" -> MRMS; "outlook", "overview_outlook" -> OVERVIEW; "hrrr", "rrfs" -> HOURLY; "extended" -> POINT
                else -> null
            }
        }
    }
}
