package simplemodelview

/** HTTP status, body and the server's Last-Modified time (when the file was uploaded). [status] 0 means no response (network error). */
/** [size]: the whole file's size in bytes when the server said (Content-Range of a range answer, else Content-Length); [lastModified]: epoch seconds. */
class HttpResult(val status: Int, val body: ByteArray, val lastModified: Long? = null, val size: Long? = null)

/** The platform's HTTP client (OkHttp on Android). Implementations should cache and send a descriptive User-Agent. */
interface Http {
    suspend fun get(url: String): HttpResult

    /** Bytes [first]..[lastInclusive] of a file (a GRIB message of a large file); status 0 (no response) when the platform's client cannot. */
    suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult = HttpResult(0, ByteArray(0))

    /** The last [count] bytes of a file; status 0 when the platform's client cannot. */
    suspend fun getTail(url: String, count: Int): HttpResult = HttpResult(0, ByteArray(0))
}

suspend fun Http.exists(url: String): Boolean = get(url).status == 200

/** A deliberately simple check: something@something.tld, no spaces. */
fun isValidEmail(text: String): Boolean {
    val t = text.trim()
    val at = t.indexOf('@')
    if (at < 1 || t.length > 100 || t.any { it.isWhitespace() || it.code > 0x7E } || t.indexOf('@', at + 1) >= 0) return false
    val domain = t.substring(at + 1)
    val dot = domain.lastIndexOf('.')
    return dot > 0 && dot < domain.length - 1
}

/**
 * The User-Agent the app sends: it names the app and project and, when the user has set one, a contact address so a data provider
 * can reach the person if the app ever causes trouble. Headers must be printable ASCII, so anything else is dropped.
 */
fun userAgent(base: String, contact: String): String {
    val clean = contact.filter { it.code in 0x21..0x7E && it != ';' && it != '(' && it != ')' }.take(100)
    return if (clean.isEmpty()) base else "$base contact: $clean"
}

/** The weather services' own domains, and the open data buckets they publish through: a new source is added here before it is told the contact address. */
private val weatherDomains = listOf("noaa.gov", "weather.gov", "aviationweather.gov", "ecmwf.int", "dynamical.org", "iastate.edu", "ssec.wisc.edu")
private val weatherBucket = Regex("(noaa|ecmwf)-[a-z0-9-]+\\.s3(\\.[a-z0-9-]+)?\\.amazonaws\\.com")

/** Whether [host] is a weather data provider: only these are told the user's contact address (not GitHub, asked for app updates, nor any host not listed). */
fun isWeatherProvider(host: String): Boolean {
    val h = host.lowercase()
    return weatherDomains.any { h == it || h.endsWith(".$it") } || weatherBucket.matches(h)
}

/** The User-Agent for a request to [host]: with [contact] for a weather provider, [base] alone for anyone else. */
fun userAgentFor(host: String, base: String, contact: String): String = if (isWeatherProvider(host)) userAgent(base, contact) else base
