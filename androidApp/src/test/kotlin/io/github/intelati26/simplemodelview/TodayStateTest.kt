package io.github.intelati26.simplemodelview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import simplemodelview.Place
import java.time.ZoneId

/** What stays on Today and Extended when another place is picked: the reader's own choices, never the last place's numbers. */
class TodayStateTest {
    private val norman = Place("Norman", 35.2, -97.4); private val boston = Place("Boston", 42.4, -71.1)
    private val outlook = PlaceOutlook(3, "Enhanced Risk", tornado = 10, wind = 15, hail = 15, severeChance = null, top = null)
    private val full = TodayState(place = norman, places = listOf(norman, boston), day = 2, busy = false, error = "x", outlook = outlook, mesoNote = "x", thunder = ThunderData("r", emptyList(), emptyMap(), Chance(1.0, null), Chance(1.0, null), Chance(1.0, null)),
        line = 30, wind = WindData("r", emptyList()), gustLine = 50, point = PointForecast("", "Norman", ZoneId.of("UTC"), emptyList(), "r"), precip = PrecipData("", "Norman", ZoneId.of("UTC"), "r", emptyList()), meteoHours = 72,
        dayRisks = listOf("Enhanced Risk"), dayRisksRead = true, dayGefs = listOf(5.0), meteoClassic = true, now = NowData(read = 1), updated = 5)

    @Test fun anotherPlaceKeepsNothingReadForTheLast() =
        assertEquals(TodayState(place = boston, places = full.places, day = 2, line = 30, gustLine = 50, meteoHours = 72, meteoClassic = true), full.at(boston))

    @Test fun theSamePlaceKeepsItAll() = assertEquals(full, full.at(norman))

    @Test fun anotherDayDropsTheLastDaysOutlookOnly() {
        assertNull(full.on(3).outlook)
        assertEquals(full, full.on(3).copy(day = 2, outlook = outlook))
        assertEquals(full, full.on(2))
    }

    @Test fun extendedKeepsOnlyThePlaces() =
        assertEquals(PointState(places = full.places, placeIndex = 1), PointState(places = full.places, placeIndex = 1, station = "KOUN", stationName = "Norman", zone = "America/Chicago", sources = "NBS", selected = 3, error = "x").forNewPlace())

    @Test fun anOldForecastSaysItsDay() {
        val utc = ZoneId.of("UTC"); val monday = 1798444800L          // 2026-12-28 08:00Z
        assertEquals("updated 8:00 am", updatedLabel(monday, monday + 3600, utc))
        assertEquals("updated Mon 8:00 am", updatedLabel(monday, monday + 86400, utc))
    }
}
