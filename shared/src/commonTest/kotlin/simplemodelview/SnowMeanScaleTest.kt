package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class SnowMeanScaleTest {
    @Test fun meansUseTheFineScale() {
        for (id in listOf("snow_01h_acc_mean", "snow_12h_acc_mean", "snow_12h_acc_pmmean", "snow_24h_acc_overlap12h_mean")) {
            val s = Catalog.styleFor(id, "inch")
            assertEquals(listOf(0.1, 0.25, 0.5, 0.75), s.stops.take(4).map { it.value }, id)
            assertEquals(0.1, s.hideBelow, id)
        }
    }

    @Test fun otherSnowKeepsItsScale() {
        assertEquals(0.5, Catalog.styleFor("snow_12h_acc_max", "inch").stops[1].value)
    }
}
