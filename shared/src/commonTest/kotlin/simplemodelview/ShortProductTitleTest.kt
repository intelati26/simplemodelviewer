package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShortProductTitleTest {
    @Test fun abbreviatesTheCommonOnes() {
        assertEquals("Comp. Refl.", shortProductTitle("Composite Reflectivity"))
        assertEquals("Rot. 1 h", shortProductTitle("Rotation Track, 1 h (0-2 km)"))
        assertEquals("Rot. 1 h (3-6 km)", shortProductTitle("Rotation Track, 1 h (3-6 km)"))
        assertEquals("3D Refl. 3.0 km", shortProductTitle("3D Reflectivity (by height), 3.0 km (9.8 kft)"))
    }

    @Test fun keepsProductsApart() {
        val short = MrmsCatalog.all.map { shortProductTitle(it.title) }
        assertTrue(short.size == short.toSet().size, short.groupBy { it }.filter { it.value.size > 1 }.keys.toString())
    }
}
