package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AifsCatalogTest {
    @Test
    fun totalAddsTheStepsAfterTheStart() {
        val planes = listOf(floatArrayOf(Float.NaN, Float.NaN), floatArrayOf(1f, 2f), floatArrayOf(3f, Float.NaN), floatArrayOf(5f, 6f))
        assertEquals(listOf(0f, 0f), AifsCatalog.total(planes, 0).toList())
        assertEquals(listOf(1f, 2f), AifsCatalog.total(planes, 1).toList())
        assertEquals(4f, AifsCatalog.total(planes, 2)[0])
        assertTrue(AifsCatalog.total(planes, 3)[1].isNaN())
    }

    @Test
    fun rainRateBecomesInchesOverSixHours() {
        val six = GfsCatalog.surfaceById("apcp6_aifs")!!
        assertEquals(1f, six.convert(25.4f / 21600f), 0.0001f)
        assertEquals(68f, GfsCatalog.surfaceById("td2m_aifs")!!.convert(20f), 0.001f)
    }
}

class AifsOpenDataTest {
    private val index = """
        {"domain": "g", "date": "20261223", "levtype": "sfc", "param": "2t", "_offset": 0, "_length": 100}
        {"domain": "g", "levtype": "pl", "levelist": "500", "param": "gh", "_offset": 100, "_length": 40}
        {"domain": "g", "levtype": "pl", "levelist": "850", "param": "u", "_offset": 140, "_length": 41}
    """.trimIndent()

    @Test
    fun findsAGfsNamedMessage() {
        assertEquals(100L to 40L, AifsOpenData.find(index, GfsMessage("HGT", "500 mb")))
        assertEquals(140L to 41L, AifsOpenData.find(index, GfsMessage("UGRD", "850 mb")))
        assertEquals(0L to 100L, AifsOpenData.find(index, GfsMessage("TMP", "2 m above ground")))
        assertEquals(null, AifsOpenData.find(index, GfsMessage("VGRD", "850 mb")))
        assertEquals(null, AifsOpenData.find(index, GfsMessage("RH", "850 mb")))
    }

    @Test
    fun offersOnlyWhatIsThere() {
        assertTrue(AifsOpenData.has(WindProducts.STACK, "speed"))
        assertTrue(AifsOpenData.has(250, "tlev"))
        assertTrue(!AifsOpenData.has(30, "speed"))
        assertTrue(!AifsOpenData.has(500, "absv"))
    }

    @Test
    fun pathNamesTheRunAndHour() {
        assertEquals("20261223/06z/aifs-single/0p25/oper/20261223060000-48h-oper-fc", AifsOpenData.path(epochOf(2026, 12, 23, 6, 0, 0), 48))
    }
}
