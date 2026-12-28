package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The version code of a release name, worked out the way the build does it (androidApp/build.gradle.kts, `versionCodeOf`; keep them alike, the test pins values):
 * (major * 1,000,000 + minor * 10,000 + patch * 100 + stage) * 10 + hotfix, the stage being 99 for a plain release and N for "-beta.N", the hotfix the fourth number ("0.6.10.1": 1; none is 0).
 * 0.6.10 is 610,990; 0.6.10.1 is 610,991; 1.1.0-beta.1 is 10,100,010.
 */
object UpdateVersion {
    fun code(name: String): Int? {
        val clean = name.removePrefix("v")
        val nums = clean.substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
        if (nums.size !in 3..4 || (nums.getOrElse(3) { 0 }) !in 0..9) return null
        val stage = Regex("""-beta\.(\d+)""").find(clean)?.groupValues?.get(1)?.toIntOrNull() ?: 99
        return (nums[0] * 1_000_000 + nums[1] * 10_000 + nums[2] * 100 + stage) * 10 + nums.getOrElse(3) { 0 }
    }
}

/** A build the updater found on GitHub: its number (what is compared), the name to show, the APK's address and checksum, and the one-line-per-family changes. */
data class UpdateInfo(val versionCode: Int, val versionName: String, val apkUrl: String, val apkName: String, val sha256: String?, val changes: List<String>, val commit: String?)

/** Where an app finds its updates: the releases of the project, either one fixed tag (the rolling alpha) or the newest "v" release (the beta line). */
data class UpdateChannel(val title: String, val tag: String?) {
    companion object {
        const val REPO = "intelati26/simplemodelviewer"
        val ALPHA = UpdateChannel("alpha", "alpha")
        val BETA = UpdateChannel("beta", null)
        fun forPackage(packageName: String) = if (packageName.endsWith(".alpha")) ALPHA else BETA
    }
}

object Updates {
    private val json = Json { ignoreUnknownKeys = true }

    private fun unread(status: Int): Nothing = error(if (status == 0) "no answer from GitHub" else "GitHub answered HTTP $status")

    /** The newest build of [channel], or null when there is none. What cannot be read (no answer, a build that is just being posted) throws: it is not "up to date". */
    suspend fun latest(http: Http, channel: UpdateChannel): UpdateInfo? {
        val release: JsonObject = if (channel.tag != null) {
            val r = http.get("https://api.github.com/repos/${UpdateChannel.REPO}/releases/tags/${channel.tag}")
            if (r.status == 404) return null
            if (r.status != 200) unread(r.status)
            json.parseToJsonElement(r.body.decodeToString()).jsonObject
        } else {
            val r = http.get("https://api.github.com/repos/${UpdateChannel.REPO}/releases?per_page=15")
            if (r.status != 200) unread(r.status)
            val all = json.parseToJsonElement(r.body.decodeToString()).jsonArray
            newestRelease(all) ?: return null
        }
        val assets = (release["assets"] as? JsonArray).orEmpty().map { it.jsonObject }
        fun asset(match: (String) -> Boolean) = assets.firstOrNull { match(it["name"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
        val posting = "the newest build is still being posted"
        val apk = asset { it.endsWith(".apk") } ?: error(posting)
        val apkUrl = apk["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: error(posting)
        val apkName = apk["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val info = asset { it == "latest.json" }?.get("browser_download_url")?.jsonPrimitive?.contentOrNull?.let { url ->
            val r = http.get(url)
            if (r.status == 200) parseLatest(r.body.decodeToString(), apkUrl, apkName) else if (r.status == 404) null else unread(r.status)
        }
        // GitHub works out a SHA-256 for every release asset itself ("digest": "sha256:..."): used when latest.json has none (a release made before it did)
        val digest = apk["digest"]?.jsonPrimitive?.contentOrNull?.removePrefix("sha256:")?.takeIf { it.length == 64 }
        // a release made before latest.json existed: the number is worked out from the tag
        return info?.let { if (it.sha256 == null) it.copy(sha256 = digest) else it }
            ?: UpdateVersion.code(tag)?.let { UpdateInfo(it, tag.removePrefix("v"), apkUrl, apkName, digest, emptyList(), null) }
            ?: error(posting)          // (the rolling release without its latest.json: the two files are replaced one after the other)
    }

    /** The release of the beta line to offer: the newest by version code among the published (not draft) "v" releases. */
    internal fun newestRelease(all: JsonArray): JsonObject? = all.map { it.jsonObject }
        .filter { it["draft"]?.jsonPrimitive?.contentOrNull != "true" && it["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().startsWith("v") }
        .maxByOrNull { UpdateVersion.code(it["tag_name"]!!.jsonPrimitive.content) ?: -1 }

    internal fun parseLatest(text: String, apkUrl: String, apkName: String): UpdateInfo? = try {
        val o = json.parseToJsonElement(text).jsonObject
        UpdateInfo(
            o["versionCode"]!!.jsonPrimitive.int, o["versionName"]!!.jsonPrimitive.content, apkUrl, apkName,
            o["sha256"]?.jsonPrimitive?.contentOrNull?.takeIf { it.length == 64 }, (o["changes"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content },
            o["commit"]?.jsonPrimitive?.contentOrNull,
        )
    } catch (_: Exception) { null }

    /** True when [info] is a newer build than the installed one (compared by number: two alphas are both "0.5.2-next"). */
    fun isNewer(installedCode: Int, info: UpdateInfo) = info.versionCode > installedCode
}
