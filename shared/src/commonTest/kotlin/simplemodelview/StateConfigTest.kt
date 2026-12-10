package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StateConfigTest {
    @Test fun aLinkGoesThereAndBack() {
        val c = StateConfig(AppPage.GFS, product = "td2m", sector = "North Central", valid = 1765400400, lat = 35.2201, lon = -97.4423, view = StateConfig.VIEW_JET_DEW)
        assertEquals(c, StateConfig.parse(c.toUri()))
        assertEquals("simplemodelviewer://view?page=gfs&product=td2m&sector=North%20Central&valid=1765400400&lat=35.2201&lon=-97.4423&view=jetdew", c.toUri())
    }

    @Test fun placeNamesWithAnySignSurvive() {
        val c = StateConfig(AppPage.TODAY, place = "Ada & Co. = 100% été", hours = 48)
        assertEquals(c, StateConfig.parse(c.toUri()))
    }

    @Test fun theSpecsDayAliasesOpenTheOverviewDay() {
        val c = StateConfig.parse("simplemodelviewer://view?page=overview_outlook&valid=day3&product=spc_tornado&lat=35.2201&lon=-97.4423&zoom=8.0")!!
        assertEquals(AppPage.OVERVIEW, c.page)
        assertEquals(3, c.day)
        assertNull(c.valid)
        assertEquals(35.2201 to -97.4423, c.point)
        assertEquals(6, StateConfig.parse("simplemodelviewer://view?page=overview&valid=day6")!!.day)
        assertNull(StateConfig.parse("simplemodelviewer://view?page=overview&valid=now")!!.day)
    }

    @Test fun olderNamesAndExtrasAreRead() {
        val extras = mapOf("page" to "outlook")
        assertEquals(StateConfig(AppPage.OVERVIEW, day = 1), StateConfig.from(extras::get))
        val severe = mapOf("page" to "spc", "severe" to "1", "sector" to "Central", "valid" to "1765400400")
        assertEquals(StateConfig(AppPage.REFS, sector = "Central", valid = 1765400400, view = StateConfig.VIEW_SEVERE), StateConfig.from(severe::get))
        assertEquals(StateConfig.VIEW_JET_DEW, StateConfig.from(mapOf("page" to "gfs", "view" to "gfsSevere")::get).view)
        assertEquals(AppPage.MRMS, StateConfig.from(mapOf("page" to "analysis")::get).page)
    }

    @Test fun badValuesAreLeftOutAndOtherLinksRefused() {
        val c = StateConfig.parse("simplemodelviewer://view?page=nowhere&valid=soon&lat=north&hours=-3&day=0")!!
        assertEquals(StateConfig(), c)
        assertNull(StateConfig.parse("https://example.com/view?page=gfs"))
        assertNull(StateConfig.parse("simplemodelviewer://viewer?page=gfs"))
        assertNull(StateConfig(lat = 95.0, lon = 0.0).point)
    }
}
