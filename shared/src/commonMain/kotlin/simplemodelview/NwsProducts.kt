package simplemodelview

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The NWS text products of api.weather.gov (`/products/types/<TYPE>`: newest first, then one product by its link). */
object NwsProducts {
    fun typeUrl(type: String) = "https://api.weather.gov/products/types/$type"

    /** The link of the newest product in a type's list whose WMO collective (ACUS01 ...) is [collective], or null. */
    fun newestLink(list: String, collective: String): String? = try {
        Json.parseToJsonElement(list).jsonObject["@graph"]?.jsonArray?.firstOrNull { it.jsonObject["wmoCollectiveId"]?.jsonPrimitive?.content == collective }
            ?.jsonObject?.get("@id")?.jsonPrimitive?.content
    } catch (e: Exception) { null }

    /**
     * The links of a type's list issued by [office] under [collective] since [since] (epoch seconds), newest first; null when [list] is not a list of products (one
     * without any product at all is an answer gone wrong: these types always have some days of them).
     */
    fun recentLinks(list: String, collective: String, office: String, since: Long): List<String>? = try {
        Json.parseToJsonElement(list).jsonObject["@graph"]?.jsonArray?.takeIf { it.isNotEmpty() }?.map { it.jsonObject }?.filter {
            it["wmoCollectiveId"]?.jsonPrimitive?.content == collective && it["issuingOffice"]?.jsonPrimitive?.content == office &&
                (parseIsoWithOffset(it.getValue("issuanceTime").jsonPrimitive.content) ?: 0L) >= since
        }?.map { it.getValue("@id").jsonPrimitive.content }
    } catch (e: Exception) { null }

    /** When the newest product under [collective] was sent out (epoch seconds), or null when the list has none or is no list. */
    fun newestIssued(list: String, collective: String): Long? = try {
        Json.parseToJsonElement(list).jsonObject["@graph"]?.jsonArray?.map { it.jsonObject }?.filter { it["wmoCollectiveId"]?.jsonPrimitive?.content == collective }
            ?.mapNotNull { parseIsoWithOffset(it.getValue("issuanceTime").jsonPrimitive.content) }?.maxOrNull()
    } catch (e: Exception) { null }

    /** The text of the newest product of [type] under [collective], or null when it cannot be had. */
    suspend fun newest(http: Http, type: String, collective: String): String? = try {
        http.get(typeUrl(type)).takeIf { it.status == 200 }?.let { newestLink(it.body.decodeToString(), collective) }
            ?.let { http.get(it) }?.takeIf { it.status == 200 }?.let { text(it.body.decodeToString()) }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    /** The text of a product, or null when the reply is not one. */
    fun text(product: String): String? = try {
        Json.parseToJsonElement(product).jsonObject["productText"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }
}

/** The short-lived discussions the NWS sends out as text, with their outlines in it: SPC's mesoscale ones and WPC's precipitation ones (which it files under flash flood guidance). */
enum class DiscussionFeed(val center: String, private val type: String, private val collective: String, private val office: String) {
    Spc("SPC", "SWO", "ACUS11", "KWNS"), Wpc("WPC", "FFG", "AWUS01", "KWNH");

    /** The texts of the ones issued in the last [WINDOW] seconds, newest first; null when one of them (or the list) cannot be read, so that a gap does not pass for a quiet day. */
    suspend fun texts(http: Http, now: Long, known: ProductTexts = ProductTexts.shared): List<String>? = try {
        val list = http.get(NwsProducts.typeUrl(type))
        val links = if (list.status == 200) NwsProducts.recentLinks(list.body.decodeToString(), collective, office, now - WINDOW) else null
        links?.let { all ->
            val gate = Semaphore(4)
            coroutineScope { all.map { link -> async { gate.withPermit { known.get(http, link) } } }.awaitAll() }.let { found -> found.filterNotNull().takeIf { it.size == found.size } }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    companion object {
        /** Longer than any of them is valid. */
        const val WINDOW = 13 * 3600L
    }
}

/** Product texts read before: a product never changes, and every page asks for the same few. */
class ProductTexts {
    private val texts = SyncCache<String, String>(60, accessOrder = true)

    suspend fun get(http: Http, link: String): String? =
        texts.get(link) ?: http.get(link).takeIf { it.status == 200 }?.let { NwsProducts.text(it.body.decodeToString()) }?.also { texts.put(link, it) }

    companion object { val shared = ProductTexts() }
}
