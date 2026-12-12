package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class SnowMeanScaleTest {
    private fun stops(id: String) = Catalog.styleFor(id, "inch").let { siteStyle(id, it) }.stops.map { it.value }

    @Test fun meansUseTheFineScale() {
        for (id in listOf("snow_01h_acc_mean", "snow_12h_acc_mean", "snow_12h_acc_pmmean", "snow_24h_acc_overlap12h_mean", "snow_24h_acc_overlap12h_pmmean"))
            assertEquals(listOf(0.1, 0.25, 0.5, 0.75), stops(id).take(4), id)
    }

    @Test fun maximumsKeepTheirScale() {
        assertEquals(listOf(1.0, 2.0, 4.0), stops("snow_12h_acc_max").take(3))
    }
}
