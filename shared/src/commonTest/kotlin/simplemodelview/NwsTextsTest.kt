package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The discussions come from api.weather.gov; the centers' own pages and Iowa State's archive are asked only when it cannot give them. */
class NwsTextsTest {
    private val now = epochOf(2026, 12, 30, 8, 0, 0)

    private fun spc(number: String, valid: String = "300354Z - 301000Z") = """
000
ACUS11 KWNS 300355
SWOMCD
SPC MCD 300354 
CAZ000-301000-

Mesoscale Discussion $number
NWS Storm Prediction Center Norman OK
0954 PM CST Tue Dec 29 2026

Areas affected...Much of the Sierra

Concerning...Heavy snow 

Valid $valid

SUMMARY...Snow rates up to 4 inches per hour may be observed.

DISCUSSION...Mesoanalysis depicts a plume.

..Forecaster.. 12/30/2026

LAT...LON   39502060 38501970 37401880 37001900 38502010 39502060
"""
    private val wpc = """
000
AWUS01 KWNH 300235
FFGMPD
CAZ000-300919-

Mesoscale Precipitation Discussion 0056
NWS Weather Prediction Center College Park MD
934 PM EST Tue Dec 29 2026

Areas affected...in and near Central CA

Concerning...Heavy rainfall...Flash flooding possible

Valid 300234Z - 300919Z

Summary...Rain with embedded showers.

LAT...LON   41132402 40832307 41072206 40742164 40352140 
            40182093 39672438
"""
    private val rain = "FOUS30 KWBC 300743\nQPFERD\n\nExcessive Rainfall Discussion\n\nDay 1\nValid 12Z Wed Dec 30 2026 - 12Z Thu Dec 31 2026\n\nA river of moisture shifts south through California today.\n"

    private class Product(val collective: String, val office: String, val issued: String, val text: String)

    /** The NWS with [products] by type, and whatever [other] answers for the rest. */
    private class Nws(val products: Map<String, List<Product>>, val down: Set<String> = emptySet(), val other: (String) -> String? = { null }) : Http {
        val asked = ArrayList<String>()
        override suspend fun get(url: String): HttpResult {
            asked += url
            val name = url.substringAfterLast('/')
            val text = when {
                name in down -> null
                "/products/types/" in url -> products[name]?.withIndex()?.joinToString(",", "{\"@graph\":[", "]}") { (i, p) ->
                    "{\"@id\":\"https://api.weather.gov/products/$name-$i\",\"wmoCollectiveId\":\"${p.collective}\",\"issuingOffice\":\"${p.office}\",\"issuanceTime\":\"${p.issued}\"}"
                }
                url.startsWith("https://api.weather.gov/products/") -> products[name.substringBefore('-')]?.get(name.substringAfter('-').toInt())?.let { "{\"productText\":${JsonPrimitive(it.text)}}" }
                else -> other(url)
            }
            return if (text == null) HttpResult(503, ByteArray(0)) else HttpResult(200, text.encodeToByteArray())
        }
        fun outside() = asked.filter { !it.startsWith("https://api.weather.gov/") }
    }

    private val outlook = Product("ACUS01", "KWNS", "2026-12-30T05:47:00+00:00", "an outlook")
    private val snow = Product("ACUS11", "KWNS", "2026-12-30T03:55:00+00:00", spc("2610"))
    private val flood = Product("AWUS01", "KWNH", "2026-12-30T02:35:00+00:00", wpc)
    private val guidance = Product("FOUS62", "KALR", "2026-12-30T06:00:00+00:00", "guidance")

    @Test fun bothCentersDiscussionsComeFromTheNws() = runTest {
        val old = Product("ACUS11", "KWNS", "2026-12-28T03:55:00+00:00", spc("2601"))
        val over = Product("ACUS11", "KWNS", "2026-12-29T23:00:00+00:00", spc("2609", "292300Z - 300200Z"))
        val http = Nws(mapOf("SWO" to listOf(outlook, snow, over, old), "FFG" to listOf(guidance, flood)))
        val missing = ArrayList<String>()
        val shapes = AlertsRepository(http).discussions(now, ProductTexts()) { missing += it }
        assertEquals(listOf("SPC MD 2610", "WPC MPD 56"), shapes.map { it.title }, "the ones in force")
        assertEquals(epochOf(2026, 12, 30, 10, 0, 0), shapes[0].expires)
        assertTrue(shapes[0].text!!.startsWith("Mesoscale Discussion 2610"), "without the lines of codes")
        assertEquals("https://www.spc.noaa.gov/products/md/mcd2610.png", shapes[0].imageUrl)
        assertEquals(7, shapes[1].rings.single().size / 2); assertEquals("Heavy rainfall...Flash flooding possible: in and near Central CA", shapes[1].summary)
        assertEquals(emptyList(), missing); assertEquals(emptyList(), http.outside())
        assertTrue(http.asked.none { it.endsWith("SWO-3") }, "one of two days ago is not read")
    }

    @Test fun aQuietDayIsNoneAndNotMissing() = runTest {
        val http = Nws(mapOf("SWO" to listOf(outlook), "FFG" to listOf(guidance))); val missing = ArrayList<String>()
        assertEquals(emptyList(), AlertsRepository(http).discussions(now, ProductTexts()) { missing += it })
        assertEquals(emptyList(), missing); assertEquals(emptyList(), http.outside())
    }

    @Test fun aCenterThatCannotBeReadIsNamedAndTheOtherShows() = runTest {
        // the list gone, an empty list, and one of its texts gone: none of them is a quiet day
        for (http in listOf(
            Nws(mapOf("SWO" to listOf(outlook, snow), "FFG" to listOf(flood)), down = setOf("FFG")),
            Nws(mapOf("SWO" to listOf(outlook, snow), "FFG" to emptyList())),
            Nws(mapOf("SWO" to listOf(outlook, snow), "FFG" to listOf(flood)), down = setOf("FFG-0")),
        )) {
            val missing = ArrayList<String>()
            assertEquals(listOf("SPC MD 2610"), AlertsRepository(http).discussions(now, ProductTexts()) { missing += it }.map { it.title })
            assertEquals(listOf("WPC"), missing)
        }
    }

    @Test fun theCentersOwnPagesStandInForTheNws() = runTest {
        val http = Nws(mapOf("FFG" to listOf(guidance)), other = { url -> if (url.endsWith("/products/md/")) "md2610.html" else if (url.endsWith("md2610.html")) "<pre>${spc("2610")}</pre>" else null })
        val missing = ArrayList<String>()
        assertEquals(listOf("SPC MD 2610"), AlertsRepository(http).discussions(now, ProductTexts()) { missing += it }.map { it.title })
        assertEquals(emptyList(), missing)
    }

    @Test fun aTextIsReadOnce() = runTest {
        val http = Nws(mapOf("SWO" to listOf(outlook, snow), "FFG" to listOf(flood))); val known = ProductTexts()
        repeat(3) { AlertsRepository(http).discussions(now, known) }
        assertEquals(1, http.asked.count { it.endsWith("SWO-1") }); assertEquals(3, http.asked.count { it.endsWith("/SWO") })
    }

    @Test fun todaysMesoscaleDiscussionsComeFromTheNwsThenTheArchive() = runTest {
        val nws = Nws(mapOf("SWO" to listOf(outlook, snow)))
        val read = SpcMesoscale.fetch(nws, now, ProductTexts()).single()
        assertEquals(2610, read.number); assertEquals("Heavy snow", read.concerning); assertEquals(emptyList(), nws.outside())
        val archive = Nws(emptyMap(), other = { url -> if ("SWOMCD" in url) spc("2610") + spc("2609") else null })
        assertEquals(listOf(2610, 2609), SpcMesoscale.fetch(archive, now, ProductTexts()).map { it.number })
        assertFailsWith<IllegalStateException> { SpcMesoscale.fetch(Nws(emptyMap()), now, ProductTexts()) }
        assertFailsWith<IllegalStateException> { SpcMesoscale.fetch(Nws(emptyMap(), other = { "busy" }), now, ProductTexts()) }
    }

    @Test fun theRainfallDiscussionComesFromTheNwsThenTheArchive() = runTest {
        val nws = Nws(mapOf("QPF" to listOf(Product("FOUS11", "KWBC", "2026-12-30T08:00:00+00:00", "snow"), Product("FOUS30", "KWBC", "2026-12-30T07:43:00+00:00", rain))))
        assertEquals(1..1, EroText.fetch(nws).single().days); assertEquals(emptyList(), nws.outside())
        for (gone in listOf(Nws(emptyMap(), other = { rain }), Nws(mapOf("QPF" to listOf(Product("FOUS30", "KWBC", "2026-12-30T07:43:00+00:00", "nothing of use"))), other = { rain })))
            assertEquals(1, EroText.fetch(gone).size)
        assertFailsWith<IllegalStateException> { EroText.fetch(Nws(emptyMap())) }
    }
}
