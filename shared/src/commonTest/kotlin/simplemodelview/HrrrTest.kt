package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HrrrTest {
    private val idx = """
        1:0:d=2026120900:REFC:entire atmosphere:6 hour fcst:
        5:1189506:d=2026120900:VIS:surface:6 hour fcst:
        71:44770717:d=2026120900:TMP:2 m above ground:6 hour fcst:
        74:48742309:d=2026120900:DPT:2 m above ground:6 hour fcst:
        84:61609909:d=2026120900:APCP:surface:0-6 hour acc fcst:
        90:62115723:d=2026120900:APCP:surface:5-6 hour acc fcst:
        108:76167939:d=2026120900:CAPE:surface:6 hour fcst:
    """.trimIndent()

    @Test fun runNamesFollowTheBucket() {
        val run = HrrrRun(1_796_774_400L)          // 2026-12-09 00Z
        assertEquals("20261209", run.day)
        assertEquals(0, run.hour)
        assertEquals("hrrr.20261209/conus/hrrr.t00z.wrfsfcf06.grib2", run.key(6))
        assertEquals(48, run.maxLead)
        assertEquals(18, HrrrRun(run.epoch + 5 * 3600).maxLead)       // an hourly run goes out to 18 hours
        assertEquals(run.epoch + 6 * 3600, run.valid(6))
        assertEquals(run, HrrrRun.atOrBefore(run.epoch + 3599))
    }

    @Test fun messagesAreFoundByTheirIndexWords() {
        val entries = parseGribIndex(idx)
        assertEquals(44770717L to 48742308L, findGribMessage(entries, HrrrFields.byId.getValue("temp").field, 6))
        assertEquals(62115723L to 76167938L, findGribMessage(entries, HrrrFields.byId.getValue("precip").field, 6))    // the hour's rain, not the total since the start
        assertEquals(0L to 1189505L, findGribMessage(entries, HrrrFields.byId.getValue("refc").field, 6))
        assertNull(findGribMessage(entries, HrrrFields.byId.getValue("temp").field, 7))
        assertNotNull(findGribMessage(entries, HrrrFields.byId.getValue("cape").field, 6))
    }

    @Test fun listingGivesTheHoursOfARun() {
        val xml = "<ListBucketResult><Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf00.grib2</Key><Size>140000000</Size></Contents>" +
            "<Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf00.grib2.idx</Key><Size>20000</Size></Contents>" +
            "<Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf01.grib2</Key><Size>150000000</Size></Contents></ListBucketResult>"
        assertEquals(listOf(0 to 140000000L, 1 to 150000000L), parseHrrrLeads(xml))
    }

    @Test fun unitsAreThoseShown() {
        assertEquals(32f, HrrrFields.byId.getValue("temp").field.convert(273.15f), 1e-3f)
        assertEquals(1f, HrrrFields.byId.getValue("precip").field.convert(25.4f), 1e-5f)
        assertEquals(1000f, HrrrFields.byId.getValue("mslp").field.convert(100000f), 1e-3f)
    }
}
