package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * The features of a GeoJSON answer. A server that is in trouble answers "200 OK" with a page of words, or a map service with `{"error": ...}`: that is a failed read and
 * an exception, never an empty list, which would be shown as "no warnings" or "no risk". A real answer with nothing in it has an empty list of features.
 */
internal fun mapFeatures(text: String): JsonArray =
    try { lenient.parseToJsonElement(text).jsonObject["features"]?.jsonArray } catch (e: Exception) { null }
        ?: throw RefsException("the server's answer was not a map file")
