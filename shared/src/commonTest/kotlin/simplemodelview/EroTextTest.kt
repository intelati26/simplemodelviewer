package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EroTextTest {
    private val raw = """
FOUS30 KWBC 090745
QPFERD

Excessive Rainfall Discussion
245 AM EST Wed Dec 9 2026

Day 1
Valid 12Z Wed Dec 09 2026 - 12Z Thu Dec 10 2026

The probability of rainfall exceeding flash flood guidance is less
than 5 percent.

Kleebauer
 

Day 2
Valid 12Z Thu Dec 10 2026 - 12Z Fri Dec 11 2026

...THERE IS A MARGINAL RISK OF EXCESSIVE RAINFALL ACROSS THE
OLYMPIC PENINSULA IN WASHINGTON STATE...

Atmospheric River will continue.

Day 4 and Day 5
Valid 12Z Sat Dec 12 2026 - 12Z Mon Dec 14 2026

For Day 4, monitoring.

Pereira
 

Day 1 threat area: https://www.wpc.ncep.noaa.gov/qpf/94epoints.txt

${'$'}${'$'}
"""

    @Test fun sectionsByDay() {
        val all = EroText.parse(raw)
        assertEquals(3, all.size)
        val d2 = EroText.forDay(all, 2)!!
        assertEquals("THERE IS A MARGINAL RISK OF EXCESSIVE RAINFALL ACROSS THE OLYMPIC PENINSULA IN WASHINGTON STATE", d2.headline)
        assertEquals("12Z Thu Dec 10 2026 - 12Z Fri Dec 11 2026", d2.valid)
        assertEquals(listOf("Atmospheric River will continue."), d2.paragraphs)
        assertEquals(4..5, EroText.forDay(all, 5)!!.days)
        assertEquals(listOf("For Day 4, monitoring."), EroText.forDay(all, 4)!!.paragraphs)
        assertNull(EroText.forDay(all, 3))
    }
}
