package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsBackupTest {
    private val full = SettingsBackup(
        wifiOnlyLoop = true, cacheMegabytes = 300, contactEmail = "me@example.com",
        favorites = listOf("cref_max", "grefs-4hr/tor_prob"), places = listOf(BackupPlace("Norman, OK", 35.22, -97.44)),
        product = "uh25_04h_max_overlap_max", sector = "South Central",
    )

    @Test fun roundTrip() {
        val text = SettingsBackup.encode(full)
        assertTrue("\"app\": \"simplemodelview\"" in text && "\"format\": 2" in text)
        assertEquals(full, SettingsBackup.decode(text))
    }

    @Test fun defaultsRoundTripToo() = assertEquals(SettingsBackup(), SettingsBackup.decode(SettingsBackup.encode(SettingsBackup())))

    @Test fun notABackupIsRefused() {
        assertNull(SettingsBackup.decode("not json"))
        assertNull(SettingsBackup.decode("{}".replace("{}", "{\"app\":\"other\",\"format\":1}")))
        assertNull(SettingsBackup.decode("{\"app\":\"simplemodelview\",\"format\":3}"))      // from a newer version
        assertNull(SettingsBackup.decode("{\"app\":\"simplemodelview\",\"format\":0}"))
    }

    @Test fun unknownKeysAreIgnoredAndMissingOnesDefault() {
        val b = assertNotNull(SettingsBackup.decode("{\"app\":\"simplemodelview\",\"format\":1,\"future\":true,\"dataSaver\":true,\"wifiOnlyLoop\":true}"))      // (dataSaver: a setting since removed)
        assertEquals(true, b.wifiOnlyLoop)
        assertEquals(150, b.cacheMegabytes)
    }

    @Test fun valuesAreCleanedNotTrusted() {
        val dirty = SettingsBackup(
            cacheMegabytes = 5_000_000, contactEmail = "not an email", favorites = listOf("a", "a", "", "b"),
            places = listOf(BackupPlace("ok", 10.0, 20.0), BackupPlace("off globe", 95.0, 0.0), BackupPlace("", 1.0, 1.0), BackupPlace("ok", 1.0, 1.0)),
            sector = "Mordor", product = "x".repeat(500),
        )
        val clean = assertNotNull(SettingsBackup.decode(SettingsBackup.encode(dirty)))
        assertEquals(2000, clean.cacheMegabytes)
        assertEquals("", clean.contactEmail)
        assertEquals(listOf("a", "b"), clean.favorites)
        assertEquals(listOf("ok"), clean.places.map { it.name })
        assertEquals(10.0, clean.places.single().lat)       // the first "ok" wins
        assertNull(clean.sector)
        assertNull(clean.product)
    }

    @Test fun readsFilesWrittenWithTheOldSpelling() {
        val old = """{"app":"simplemodelview","format":1,"favourites":["cref","qpf_06h_acc_mean"]}"""
        assertEquals(listOf("cref", "qpf_06h_acc_mean"), SettingsBackup.decode(old)!!.favorites)
        assertTrue("\"favorites\"" in SettingsBackup.encode(SettingsBackup(favorites = listOf("x"))))   // new files use the new spelling
    }

    @Test fun uiAndSourcesAreKeptWhenValidAndDroppedWhenNot() {
        val text = """{"app":"simplemodelview","format":2,
            "ui":{"barb_density":24,"contours":false,"counties":9,"gfs_sector":"CONUS","unknown":1,"minimal_ui":"yes","video_size":"LARGE"},
            "sources":{"lightningcast_url":"https://example.org/x.txt","probsevere_url":"http://insecure","lightningcast":true,"gfs_crop":false,"extra":true}}"""
        val b = assertNotNull(SettingsBackup.decode(text))
        assertEquals(setOf("barb_density", "contours", "gfs_sector", "video_size"), b.ui.keys)             // counties out of range, minimal_ui not a boolean, unknown key
        assertEquals(setOf("lightningcast_url", "lightningcast", "gfs_crop"), b.sources.keys)               // the http link is refused
        assertEquals(b, SettingsBackup.decode(SettingsBackup.encode(b)))
        // a format 1 file has none of them
        assertTrue(assertNotNull(SettingsBackup.decode("""{"app":"simplemodelview","format":1}""")).ui.isEmpty())
    }

    @Test fun starredStationsAndNumbersTravel() {
        val text = """{"app":"simplemodelview","format":2,"ui":{
            "sounding_favorites":["KJLN\tJoplin Regional\t37.15\t-94.5","",7,"KOUN\tNorman\t35.2\t-97.4","KOUN\tNorman\t35.2\t-97.4"],
            "mrms_rot_min":6.5,"pan_lock":true,"today_meteo_hours":72,"gfs_vorticity":"yes"}}"""
        val b = assertNotNull(SettingsBackup.decode(text))
        assertEquals(setOf("sounding_favorites", "mrms_rot_min", "pan_lock", "today_meteo_hours"), b.ui.keys)
        assertEquals(2, (b.ui["sounding_favorites"] as kotlinx.serialization.json.JsonArray).size)       // blanks, non-text and repeats dropped
        assertEquals(b, SettingsBackup.decode(SettingsBackup.encode(b)))
    }

    @Test fun comparePanesAndPerProductChoicesTravel() {
        val text = """{"app":"simplemodelview","format":2,"ui":{
            "gfs_compare":"hw|500|speed","mrms_compare":"EchoTop_18_00.50","mrms_level_MergedZdr":4,"mrms_overlay_idx_MESH_00.50":2,
            "mrms_level_":3,"mrms_level_x":9999,"something_else":1}}"""
        val b = assertNotNull(SettingsBackup.decode(text))
        assertEquals(setOf("gfs_compare", "mrms_compare", "mrms_level_MergedZdr", "mrms_overlay_idx_MESH_00.50"), b.ui.keys)
        assertEquals(b, SettingsBackup.decode(SettingsBackup.encode(b)))
    }
}
