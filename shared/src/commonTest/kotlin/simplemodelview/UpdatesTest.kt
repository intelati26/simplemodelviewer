package simplemodelview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdatesTest {
    @Test fun versionCodes() {
        assertEquals(502_990, UpdateVersion.code("0.5.2"))
        assertEquals(502_990, UpdateVersion.code("v0.5.2"))
        assertEquals(10_000_990, UpdateVersion.code("1.0.0"))
        assertEquals(10_100_010, UpdateVersion.code("1.1.0-beta.1"))
        assertEquals(610_990, UpdateVersion.code("0.6.10"))
        assertEquals(610_991, UpdateVersion.code("v0.6.10.1"))
        assertTrue(UpdateVersion.code("0.6.10.1")!! > UpdateVersion.code("0.6.10")!! && UpdateVersion.code("0.6.10.1")!! < UpdateVersion.code("0.6.11-beta.1")!!)
        assertTrue(61_099 < UpdateVersion.code("0.6.10")!!)          // the code 0.6.10 shipped with, before the hotfix digit
        assertNull(UpdateVersion.code("0.6.10.10"))
        assertNull(UpdateVersion.code("alpha"))
        // a beta is above the stable before it and below its own stable; an old installed code (21) is below everything the sum gives
        assertTrue(UpdateVersion.code("1.1.0-beta.1")!! > UpdateVersion.code("1.0.0")!!)
        assertTrue(UpdateVersion.code("1.1.0-beta.9")!! < UpdateVersion.code("1.1.0")!!)
        assertTrue(21 < UpdateVersion.code("0.5.2")!!)
    }

    @Test fun latestJson() {
        val sha = "a".repeat(64)
        val text = """{"versionCode":1048,"versionName":"0.5.2-next","sha256":"$sha","commit":"abc","apk":"x.apk","changes":["GFS: a","Widgets: b"]}"""
        val info = assertNotNull(Updates.parseLatest(text, "https://x/y.apk", "y.apk"))
        assertEquals(1048, info.versionCode)
        assertEquals(listOf("GFS: a", "Widgets: b"), info.changes)
        assertEquals(sha, info.sha256)
        assertNull(Updates.parseLatest("not json", "u", "n"))
    }

    @Test fun sameNameNewerBuild() {
        val info = UpdateInfo(1048, "0.5.2-next", "u", "n", null, emptyList(), null)
        assertTrue(Updates.isNewer(1047, info))
        assertFalse(Updates.isNewer(1048, info))
        assertFalse(Updates.isNewer(1049, info))
    }

    @Test fun betaLinePicksTheNewestPublishedRelease() {
        val all = Json.parseToJsonElement("""[
            {"tag_name":"alpha","draft":false}, {"tag_name":"v0.5.2","draft":false}, {"tag_name":"v0.5.3","draft":true}, {"tag_name":"v0.5.1","draft":false}]""").jsonArray
        assertEquals("v0.5.2", Updates.newestRelease(all)!!["tag_name"].toString().trim('"'))
    }

    @Test fun gitHubsOwnDigestIsUsedWhenLatestJsonHasNoChecksum() = kotlinx.coroutines.test.runTest {
        val digest = "a".repeat(64)
        val release = """{"tag_name":"v0.6.12","assets":[{"name":"app.apk","browser_download_url":"https://x/app.apk","digest":"sha256:$digest"}]}"""
        val http = object : Http { override suspend fun get(url: String) = HttpResult(200, release.encodeToByteArray()) }
        val info = Updates.latest(http, UpdateChannel.ALPHA)
        assertNotNull(info)
        assertEquals(digest, info.sha256)
    }

    @Test fun whatCannotBeReadIsNotUpToDate() = kotlinx.coroutines.test.runTest {
        fun server(answer: (String) -> HttpResult) = object : Http { override suspend fun get(url: String) = answer(url) }
        suspend fun said(http: Http, channel: UpdateChannel = UpdateChannel.ALPHA) = try { Updates.latest(http, channel); "" } catch (e: IllegalStateException) { e.message }
        val release = """{"tag_name":"alpha","assets":[{"name":"app.apk","browser_download_url":"https://x/app.apk"},{"name":"latest.json","browser_download_url":"https://x/latest.json"}]}"""
        assertEquals("no answer from GitHub", said(server { HttpResult(0, ByteArray(0)) }))
        assertEquals("GitHub answered HTTP 403", said(server { HttpResult(403, ByteArray(0)) }, UpdateChannel.BETA))
        assertEquals("no answer from GitHub", said(server { if (it.endsWith("latest.json")) HttpResult(0, ByteArray(0)) else HttpResult(200, release.encodeToByteArray()) }))
        // the rolling release while its files are replaced one after the other
        assertEquals("the newest build is still being posted", said(server { HttpResult(200, """{"tag_name":"alpha","assets":[]}""".encodeToByteArray()) }))
        assertEquals("the newest build is still being posted", said(server { if (it.endsWith("latest.json")) HttpResult(404, ByteArray(0)) else HttpResult(200, release.encodeToByteArray()) }))
        assertNull(Updates.latest(server { HttpResult(404, ByteArray(0)) }, UpdateChannel.ALPHA))          // (no alpha line at all)
    }
}
