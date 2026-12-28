package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CpcTest {
    private val sample = """{"type":"FeatureCollection","features":[
      {"type":"Feature","geometry":{"type":"MultiPolygon","coordinates":[[[[-100,30],[-90,30],[-90,40],[-100,40],[-100,30]]]]},
       "properties":{"prob":40,"cat":"Above","fcst_date":1797379200000,"start_date":1797897600000,"end_date":1798243200000}},
      {"type":"Feature","geometry":{"type":"MultiPolygon","coordinates":[[[[-120,40],[-110,40],[-110,45],[-120,45],[-120,40]]]]},
       "properties":{"prob":36,"cat":"Normal","fcst_date":1797379200000,"start_date":1797897600000,"end_date":1798243200000}},
      {"type":"Feature","geometry":null,"properties":{"prob":33,"cat":"Below"}}]}"""

    @Test fun parseReadsLeanAndDates() {
        val d = Cpc.parse(sample, OutlookType.CpcTemp)
        assertEquals(2, d.shapes.size)
        assertEquals("Leaning near normal", d.shapes[0].title)       // the weakest first
        assertEquals("40-50% above normal", d.shapes[1].title)
        assertEquals(1797379200L, d.issued); assertEquals(1797897600L, d.valid); assertEquals(1798243200L + 86400L, d.expires)
        assertTrue(d.shapes.all { it.shaded })
        assertNotNull(outlookAt(d.shapes, 35.0, -95.0)); assertEquals(null, outlookAt(d.shapes, 10.0, -95.0))
    }

    @Test fun damagedTextIsAFailedRead() { kotlin.test.assertFailsWith<RefsException> { Cpc.parse("not json", OutlookType.CpcPrecip) } }

    @Test fun periodsAndChoices() {
        val now = 1797379200L + 20 * 3600L
        assertEquals(6, outlookChoiceFor(OutlookType.CpcTemp, now + 6 * 86400L, now)?.day)
        assertEquals(8, outlookChoiceFor(OutlookType.CpcPrecip, now + 12 * 86400L, now)?.day)
        assertEquals(null, outlookChoiceFor(OutlookType.CpcTemp, now + 3 * 86400L, now))
        assertEquals("8-14 day precipitation outlook", OutlookChoice(8, OutlookType.CpcPrecip).label)
        assertTrue(Cpc.url(6, OutlookType.CpcPrecip).contains("cpc_6_10_day_outlk/MapServer/1/query"))
        assertTrue(OutlookChoice.byId("6:CpcTemp") != null)
        assertEquals("CPC 6-10 day temperature outlook: equal chances here", outlookReadout(OutlookChoice(6, OutlookType.CpcTemp), null).replace("CPC 6-10", "CPC 6-10"))
    }
}
