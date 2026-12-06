package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class StormReportsTest {
    private val text = """
        Time,F_Scale,Location,County,State,Lat,Lon,Comments
        2303,UNK,2 W Burkburnett,Wichita,TX,34.1,-98.6,Livestream video. (OUN)
        Time,Speed,Location,County,State,Lat,Lon,Comments
        2039,60,8 SE Appleby,Nacogdoches,TX,31.66,-94.49,Homes damaged, trees down. (SHV)
        Time,Size,Location,County,State,Lat,Lon,Comments
        0035,175,Ravia,Johnston,OK,34.24,-96.75,(OUN)
        damaged line
    """.trimIndent()

    @Test fun readsTheThreeTables() {
        val day = reportDayStart(1_796_518_800L)      // 2026-12-06 01:00Z
        val reports = parseStormReports(text, day)
        assertEquals(listOf(ReportKind.Tornado, ReportKind.Wind, ReportKind.Hail), reports.map { it.kind })
        assertEquals(listOf("", "60 mph", "1.75 in"), reports.map { it.magnitude })
        assertEquals("Homes damaged, trees down. (SHV)", reports[1].comment)
        assertEquals("23:03Z", formatClock(reports[0].time))
    }

    @Test fun timesBeforeNoonBelongToTheNextDate() {
        val day = reportDayStart(1_796_518_800L)
        val reports = parseStormReports(text, day)
        assertEquals(day + 11 * 3600 + 3 * 60, reports[0].time)
        assertEquals(day + 12 * 3600 + 35 * 60, reports[2].time)
    }

    @Test fun cities() {
        val cities = parseCities("OK, Norman, 35.2, -97.4,120000\nNY, New York, 40.6, -73.9,8175133\nbad")
        assertEquals(listOf("New York", "Norman"), cities.map { it.name })
    }
}
