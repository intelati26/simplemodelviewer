package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrecipTimingTest {
    private val t0 = 1_800_000_000L

    /** Hours t0+1h, t0+2h ... with the given chances and amounts (1/100 inch); rain unless [snow]. */
    private fun hours(chances: List<Int>, amounts: List<Int> = chances.map { 0 }, snow: Boolean = false, tenths: List<Int> = chances.map { 0 }) =
        chances.indices.map { HourPrecip(t0 + (it + 1) * 3600L, chances[it], amounts[it], tenths[it], if (snow) 0 else 90, if (snow) 90 else 0, 0) }

    private fun clock(t: Long) = "h${(t - t0) / 3600}"

    @Test fun a_dry_run_has_no_window_and_says_when_the_chance_peaks() {
        val h = hours(listOf(0, 2, 8, 5, 1))
        assertTrue(PrecipTiming.windows(h).isEmpty())
        assertEquals("No rain expected through h5 (highest chance 8% around h3)", PrecipTiming.headline(h, PrecipTiming.windows(h), t0, ::clock))
    }

    @Test fun consecutive_hours_at_the_line_make_a_window_with_its_peak_and_amount() {
        val h = hours(listOf(5, 20, 40, 70, 80, 50, 10, 2), listOf(0, 0, 5, 20, 30, 10, 0, 0))
        val w = PrecipTiming.windows(h)
        assertEquals(1, w.size)
        assertEquals(t0 + 2 * 3600L, w[0].start)      // the first hour at the line ends at h3: the window starts when that hour begins, h2
        assertEquals(t0 + 6 * 3600L, w[0].end)
        assertEquals(80, w[0].peak)
        assertEquals(0.65, w[0].inches, 1e-9)
        assertEquals("rain", w[0].kind)
    }

    @Test fun a_single_hour_under_the_line_does_not_split_a_window_but_two_do() {
        val one = PrecipTiming.windows(hours(listOf(60, 20, 60, 0, 0, 0)))
        assertEquals(1, one.size)
        val two = PrecipTiming.windows(hours(listOf(60, 20, 20, 60, 0, 0)))
        assertEquals(2, two.size)
    }

    @Test fun a_trailing_dip_is_not_part_of_the_window() {
        val w = PrecipTiming.windows(hours(listOf(0, 60, 60, 20, 0)))
        assertEquals(1, w.size)
        assertEquals(t0 + 3 * 3600L, w[0].end)
    }

    @Test fun the_headline_says_likely_or_possible_with_the_hours_and_the_amount() {
        val h = hours(listOf(0, 0, 35, 40, 0), listOf(0, 0, 3, 6, 0))
        assertEquals("Rain possible h2 to h4, about 0.09 in", PrecipTiming.headline(h, PrecipTiming.windows(h), t0, ::clock))
        val g = hours(listOf(0, 80, 90, 0), listOf(0, 12, 30, 0))
        assertEquals("Rain likely h1 to h3, about 0.42 in", PrecipTiming.headline(g, PrecipTiming.windows(g), t0, ::clock))
    }

    @Test fun a_window_already_under_way_says_now_and_one_hour_says_around() {
        val under = hours(listOf(70, 70, 0), listOf(10, 10, 0))
        assertEquals("Rain likely now until about h2, about 0.20 in", PrecipTiming.headline(under, PrecipTiming.windows(under), t0 + 1800, ::clock))
        val one = hours(listOf(0, 0, 65, 0))
        assertEquals("Rain likely around h3, light", PrecipTiming.headline(one, PrecipTiming.windows(one), t0, ::clock))
    }

    @Test fun snow_is_told_by_the_snow_amount_and_a_mix_by_its_share() {
        val s = hours(listOf(70, 80, 0), listOf(5, 8, 0), snow = true, tenths = listOf(8, 14, 0))
        val w = PrecipTiming.windows(s)
        assertEquals("snow", w[0].kind)
        assertEquals("Snow likely h0 to h2, about 2.2 in of snow", PrecipTiming.headline(s, w, t0 - 1, ::clock))
        val mixed = listOf(HourPrecip(t0 + 3600, 70, 10, 0, 20, 10, 60))
        assertEquals("mix", PrecipTiming.kindOf(mixed))
    }

    @Test fun amounts_are_written_in_the_cards_style() {
        assertEquals("a trace", PrecipTiming.amount(0.004))
        assertEquals("0.05 in", PrecipTiming.amount(0.05))
        assertEquals("0.45 in", PrecipTiming.amount(0.45))
        assertEquals("1.2 in", PrecipTiming.amount(1.24))
    }

    @Test fun the_next_hours_start_after_now() {
        val h = hours(listOf(1, 2, 3, 4))
        assertEquals(listOf(2, 3, 4), PrecipTiming.upcoming(h, t0 + 3600L).map { it.chance })
        assertEquals(2, PrecipTiming.upcoming(h, t0, 2).size)
        assertNull(PrecipTiming.windows(h).firstOrNull())
    }
}

class PrecipDryTest {
    private fun h(t: Long, chance: Int) = HourPrecip(t, chance, 0, 0, 0, 0, 0)
    @Test fun literalZeroIsOneSentence() {
        val hours = listOf(h(3600, 0), h(7200, 0))
        assertTrue(PrecipTiming.dry(hours))
        assertEquals("No rain or snow through X: 0% every hour", PrecipTiming.headline(hours, emptyList(), 0) { "X" })
        assertTrue(!PrecipTiming.dry(listOf(h(3600, 0), h(7200, 3))))
    }
}
