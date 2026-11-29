package simplemodelview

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

    /** The text of a product, or null when the reply is not one. */
    fun text(product: String): String? = try {
        Json.parseToJsonElement(product).jsonObject["productText"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }
}
