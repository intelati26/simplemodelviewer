package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class PlacesTest {
    @Test fun roundTrip() {
        val places = listOf(Place("Norman, OK", 35.22, -97.44), Place("a|b", -1.5, 10.0))
        val back = decodePlaces(encodePlaces(places))
        assertEquals(listOf("Norman, OK", "a/b"), back.map { it.name })
        assertEquals(35.22, back[0].lat)
        assertEquals(emptyList(), decodePlaces(""))
        assertEquals(emptyList(), decodePlaces("broken|line"))
    }

    @Test fun labels() = assertEquals("35.22N 97.44W", placeLabel(35.22, -97.44))

    @Test fun aPlaceMovesUpAndDownTheListAndStopsAtTheEnds() {
        val a = Place("A", 1.0, 1.0); val b = Place("B", 2.0, 2.0); val c = Place("C", 3.0, 3.0)
        val list = listOf(a, b, c)
        assertEquals(listOf(b, a, c), movePlace(list, a, 1))
        assertEquals(listOf(a, c, b), movePlace(list, c, -1))
        assertEquals(list, movePlace(list, a, -1))                  // already first
        assertEquals(list, movePlace(list, c, 1))                   // already last
        assertEquals(list, movePlace(list, Place("Z", 0.0, 0.0), 1))
        assertEquals(listOf(b, c, a), movePlace(list, a, 5))        // far down stops at the end
    }
}
