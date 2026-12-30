package simplemodelview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * SPC's severe weather outlooks and WPC's excessive rainfall outlooks as the National Weather Service's map server gives them: the same areas as in the centers' own
 * files, but it can run behind them after a new issue, and a hazard without an area is an answer with nothing in it, not even a date. So a map from here counts as
 * [Read.current] only when it is as new as the newest outlook text the NWS has sent out.
 */
class NwsOutlooks(private val http: Http) {
    class Read(val data: OutlookData, val current: Boolean)

    /** The outlook of [choice] (SPC's Days 1 to 3, WPC's 1 to 5) in force or to come at [now]; null when it cannot be had here. */
    suspend fun load(choice: OutlookChoice, now: Long): Read? = try {
        coroutineScope {
            val rain = choice.type == OutlookType.Rainfall
            val told = async { newestText(if (rain) "QPF" else "SWO", if (rain) "FOUS30" else "ACUS0${choice.day}") }
            val data = if (rain) layer(WPC, choice.day - 1, ::parseEroGeoJson).takeIf { it.shapes.isNotEmpty() } else severe(choice)
            val text = told.await()
            val issued = data?.issued; val expires = data?.expires
            if (data == null || issued == null || expires == null || expires <= now) null
            // (the rain map for today goes over to the next day here hours before that day begins: until then WPC's own file is asked first)
            else Read(data, text != null && issued >= text - SLACK && (!rain || choice.day > 1 || (data.valid ?: Long.MAX_VALUE) <= now))
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private suspend fun severe(choice: OutlookChoice): OutlookData? = coroutineScope {
        val layers = layers(choice) ?: return@coroutineScope null
        val parts = layers.map { async { layer(SPC, it, ::parseOutlookGeoJson) } }.awaitAll()
        val shapes = parts.flatMap { it.shapes }.sortedBy { it.rank }
        // (no area of this hazard: the day's categorical map, sent out with it, has the times)
        val times = parts.firstOrNull { it.issued != null } ?: layer(SPC, category(choice.day), ::parseOutlookGeoJson)
        OutlookData(shapes, times.issued, times.valid, times.expires)
    }

    /**
     * The Days 4-8 chance valid from [target], for when SPC's own files cannot be read (they come first: only they say "Predictability Too Low"). A day with no area
     * has a speck without times, whose file name has the date it was issued.
     */
    suspend fun later(target: Long): OutlookData? {
        for (day in 4..8) try {
            val text = body(url(SPC, 17 + day))
            val found = parseOutlookGeoJson(withoutSpecks(text))
            val valid = found.valid ?: fileDate(text)?.let { it + (day - 1) * 86400L + 12 * 3600L }
            if (valid == target) return OutlookData(found.shapes, found.issued, valid, found.expires ?: (valid + 86400L))
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        return null
    }

    private suspend fun body(url: String): String =
        http.get(url).takeIf { it.status == 200 }?.body?.decodeToString() ?: throw RefsException("the NWS map server did not answer")

    private suspend fun layer(service: String, layer: Int, parse: (String) -> OutlookData): OutlookData = parse(withoutSpecks(body(url(service, layer))))

    /** When the newest text of the outlook was sent out, or null when that is not known. */
    private suspend fun newestText(type: String, collective: String): Long? = try {
        http.get(NwsProducts.typeUrl(type)).takeIf { it.status == 200 }?.let { NwsProducts.newestIssued(it.body.decodeToString(), collective) }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    companion object {
        private const val VECTOR = "https://mapservices.weather.noaa.gov/vector/rest/services"
        const val SPC = "$VECTOR/outlooks/SPC_wx_outlks/MapServer"
        const val WPC = "$VECTOR/hazards/wpc_precip_hazards/MapServer"

        /** The text goes out some minutes after the time written in the map; the next issue is hours later. */
        const val SLACK = 45 * 60L

        fun url(service: String, layer: Int) = "$service/$layer/query?where=${urlEncode("1=1")}&outFields=*&outSR=4326&f=geojson"

        private fun category(day: Int) = when (day) { 1 -> 1; 2 -> 9; else -> 17 }

        /** The layers of an SPC outlook: the categorical one, or a hazard's intensity groups and its chances. */
        fun layers(choice: OutlookChoice): List<Int>? {
            val base = when (choice.day) { 1 -> 0; 2 -> 8; 3 -> return when (choice.type) { OutlookType.Categorical -> listOf(17); OutlookType.Probability -> listOf(18, 19); else -> null }; else -> return null }
            return when (choice.type) {
                OutlookType.Categorical -> listOf(base + 1)
                OutlookType.Tornado -> listOf(base + 2, base + 3)
                OutlookType.Hail -> listOf(base + 4, base + 5)
                OutlookType.Wind -> listOf(base + 6, base + 7)
                else -> null
            }
        }

        private fun field(feature: JsonObject, name: String): String? = feature["properties"]?.jsonObject?.get(name)?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

        /** The map without the specks that stand for "no area" (level 0, no name). */
        private fun withoutSpecks(text: String): String {
            val all = mapFeatures(text)
            val kept = all.filterNot { f -> f.jsonObject.let { field(it, "dn")?.toDoubleOrNull() == 0.0 && field(it, "label") == null } }
            return if (kept.size == all.size) text else JsonObject(mapOf("features" to kotlinx.serialization.json.JsonArray(kept))).toString()
        }

        /** 00Z of the date in the name of the file a layer was made from ("day4otlk_20261229_2130_prob"). */
        private fun fileDate(text: String): Long? = mapFeatures(text).firstNotNullOfOrNull { field(it.jsonObject, "idp_source") }
            ?.let { Regex("""_(\d{8})_\d{4}""").find(it) }?.let { outlookTime(it.groupValues[1] + "0000") }
    }
}
