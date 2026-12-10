package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A WSR-88D radar as the NWS API's radar stations list gives it: its id ("KINX"), name, place, the RDA's status ("Operate" when it is scanning) and when its
 * last Level II data arrived (epoch seconds).
 */
class RadarSite(val id: String, val name: String, val lat: Double, val lon: Double, val status: String?, val lastLevel2: Long?) {
    /** Scanning and sending: the RDA operates and Level II data came in the last [STALE_MINUTES] minutes. */
    fun active(now: Long): Boolean = status == "Operate" && lastLevel2 != null && now - lastLevel2 <= STALE_MINUTES * 60

    companion object {
        const val STALE_MINUTES = 15
        /** The NWS API's list of the WSR-88Ds with their status. */
        const val URL = "https://api.weather.gov/radar/stations?stationType=WSR-88D"
    }
}

/** The radars of the NWS API's `/radar/stations` answer (GeoJSON). Damaged text gives fewer sites, never an exception. */
fun parseRadarSites(text: String): List<RadarSite> = try {
    Json.parseToJsonElement(text).jsonObject["features"]?.jsonArray.orEmpty().mapNotNull { feature ->
        try {
            val f = feature.jsonObject
            val p = f["properties"] as JsonObject
            val c = f["geometry"]!!.jsonObject["coordinates"]!!.jsonArray
            fun text(o: JsonObject?, name: String) = (o?.get(name) as? JsonPrimitive)?.content
            val rda = (p["rda"] as? JsonObject)?.get("properties") as? JsonObject
            val latency = p["latency"] as? JsonObject
            RadarSite(text(p, "id") ?: return@mapNotNull null, text(p, "name").orEmpty(), (c[1] as JsonPrimitive).content.toDouble(), (c[0] as JsonPrimitive).content.toDouble(),
                text(rda, "status"), text(latency, "levelTwoLastReceivedTime")?.let { isoToEpoch(it) })
        } catch (_: Exception) { null }
    }
} catch (_: Exception) { emptyList() }

/** Great-circle distance in km. */
fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = PI / 180.0
    val a = sin((lat2 - lat1) * r / 2).let { it * it } + cos(lat1 * r) * cos(lat2 * r) * sin((lon2 - lon1) * r / 2).let { it * it }
    return 2 * 6371.0 * asin(sqrt(a))
}

/** A storm to check on its radar's velocity: the storm, the closest working radar and how far it is. */
class VelocityCheck(val storm: StormTrack, val site: RadarSite, val km: Double)

/**
 * The storms whose ProbSevere tornado chance is [minProbTor] % or more, highest first, each with the closest radar that is scanning now ([RadarSite.active]):
 * the Screen step of the NWS's warning method done here, the velocity itself looked at in a radar program (wX). A storm with no working radar is left out.
 */
fun velocityChecks(storms: List<StormTrack>, sites: List<RadarSite>, minProbTor: Int, now: Long): List<VelocityCheck> {
    if (minProbTor <= 0) return emptyList()
    val working = sites.filter { it.active(now) }
    return storms.filter { (it.probTor ?: 0) >= minProbTor }.sortedByDescending { it.probTor }.mapNotNull { s ->
        working.minByOrNull { distanceKm(s.lat, s.lon, it.lat, it.lon) }?.let { VelocityCheck(s, it, distanceKm(s.lat, s.lon, it.lat, it.lon)) }
    }
}

/** The flagged storms one radar covers: what to open is the radar, so the list is one row a radar, however many storms it has. */
class RadarGroup(val site: RadarSite, val checks: List<VelocityCheck>) {
    val topProbTor: Int get() = checks.maxOf { it.storm.probTor ?: 0 }
}

/** [checks] by their radar, the radar with the highest ProbTor first, each radar's storms highest first. */
fun radarGroups(checks: List<VelocityCheck>): List<RadarGroup> =
    checks.groupBy { it.site.id }.values.map { RadarGroup(it.first().site, it.sortedByDescending { c -> c.storm.probTor ?: 0 }) }.sortedByDescending { it.topProbTor }
