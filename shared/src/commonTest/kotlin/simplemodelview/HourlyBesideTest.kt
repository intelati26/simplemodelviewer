package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HourlyBesideTest {
    @Test
    fun everyRefsCounterpartBelongsToAProductOfThePage() {
        val page = HourlyCatalog.products(HourlyModel.HRRR).map { it.id }
        val withRefs = page.filter { HourlyBeside.refsProduct(it) != null }
        for (id in listOf("refc_gfs", HourlyCatalog.COMPOSITE_UH, HourlyCatalog.UH25, "t2m_gfs", "td2m_gfs", "pmsl_gfs", "pwat_gfs", "cape_gfs", "cin_gfs", "apcp1_hourly", "srh3_hourly", "srh1_hourly"))
            assertTrue(id in withRefs, "$id is on the page and has a REFS field")
    }

    @Test
    fun windsKeepTheirIdWhereRefsHasTheLevel() {
        val speed = WindProducts.colors.first()
        assertEquals(WindProducts.id(500, speed), HourlyBeside.refsProduct(WindProducts.id(500, speed)))
        assertNull(HourlyBeside.refsProduct(WindProducts.id(925, speed)))
    }

    @Test
    fun noCounterpartWhereTheQuantityDiffers() {
        for (id in listOf("gust_hourly", HourlyCatalog.WIND10, "asnow_hourly", "apcptot_gfs", "uh03_hourly")) assertNull(HourlyBeside.refsProduct(id), id)
    }
}
