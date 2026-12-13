package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RefsAmountsTest {
    private val ids = curatedList.map { it.first }.filter { Amounts.parse(it) != null }
    private val all = Amounts.among(ids)

    @Test
    fun everyWinterIdParsesAndBuildsItselfBack() {
        assertEquals(23, ids.size, ids.toString())        // 15 snowfall, 6 freezing rain QPF (with the 24-h chance), 2 ice accretion
        for (id in ids) assertEquals(id, Amounts.parse(id)!!.id)
        assertNull(Amounts.parse("sbcape_mean"))
        assertNull(Amounts.parse("snowdepth"))
    }

    @Test
    fun theFamiliesFoldToFiveEntriesBesideTheOtherProducts() {
        fun p(id: String) = Product(id, id, Groups.WINTER, Style(Kind.Banded), hasMembers = false, timeDimension = null)
        val folded = Amounts.foldPicker((ids + "cref").map(::p)).map { it.id }
        assertEquals(setOf("amt-snow-prob", "amt-snow-amount", "amt-freezingrain-prob", "amt-freezingrain-amount", "amt-ice-amount", "cref"), folded.toSet())
        assertEquals(6, folded.size)
        assertEquals(setOf("amt-snow-prob", "cref"), Amounts.foldIds(setOf("snow_12h_acc_prob_t>008", "snow_24h_acc_overlap12h_prob_t>012", "cref")))
    }

    @Test
    fun aProbabilityOpensAtTwelveHoursOnTheMiddleValueOrWhatWasUsedLast() {
        assertEquals("snow_12h_acc_prob_t>008", Amounts.open(AmountFamily.Snow, true, all)!!.id)
        assertEquals("snow_12h_acc_mean", Amounts.open(AmountFamily.Snow, false, all)!!.id)
        assertEquals("snow_24h_acc_overlap12h_prob_t>004", Amounts.open(AmountFamily.Snow, true, all, "snow_24h_acc_overlap12h_prob_t>004")!!.id)
        assertEquals("frzr_fram_03h_acc_mean", Amounts.open(AmountFamily.Ice, false, all)!!.id)       // (no 12-hour one: the shortest)
        assertNull(Amounts.open(AmountFamily.Ice, true, all))
    }

    @Test
    fun chipsOfferOnlyWhatExists() {
        val one = Amounts.parse("snow_01h_acc_prob_t>002")!!
        assertEquals(listOf(1, 12, 24), Amounts.durations(one, all))
        assertEquals(listOf("1", "2"), Amounts.values(one, all).map { it.valueLabel })
        val pm = Amounts.parse("snow_12h_acc_pmmean")!!
        assertEquals(listOf(AmountStat.Mean, AmountStat.PmMean, AmountStat.Max), Amounts.stats(pm, all))
        assertEquals(listOf(12, 24), Amounts.durations(pm, all))                // PM mean has no 1-hour
        assertEquals(listOf("0.06"), Amounts.values(Amounts.parse("frzr_qpf_03h_acc_prob_t>0p060")!!, all).map { it.valueLabel })
    }

    @Test
    fun switchingKeepsWhatItCanAndTakesTheNearestOtherwise() {
        val eight = Amounts.parse("snow_12h_acc_prob_t>008")!!
        assertEquals("snow_24h_acc_overlap12h_prob_t>008", Amounts.withHours(eight, 24, all)!!.id)
        assertEquals("snow_01h_acc_prob_t>002", Amounts.withHours(eight, 1, all)!!.id)           // 1 h has 1 and 2 in: 2 is nearest to 8
        val pm = Amounts.parse("snow_12h_acc_pmmean")!!
        assertEquals("snow_12h_acc_max", Amounts.withStat(pm, AmountStat.Max, all)!!.id)
        assertEquals("snow_01h_acc_mean", Amounts.withStat(Amounts.parse("snow_01h_acc_mean")!!, AmountStat.Mean, all)!!.id)
        assertNotNull(Amounts.withHours(pm, 24, all))
        assertNull(Amounts.withHours(pm, 1, all))
    }

    @Test
    fun eachProductReadsAsASentence() {
        assertEquals("Chance of 8 in or more of snowfall in 12 hours", Amounts.parse("snow_12h_acc_prob_t>008")!!.sentence)
        assertEquals("Chance of 0.06 in or more of freezing rain in 3 hours", Amounts.parse("frzr_qpf_03h_acc_prob_t>0p060")!!.sentence)
        assertEquals("Ensemble mean snowfall over 1 hour", Amounts.parse("snow_01h_acc_mean")!!.sentence)
        assertEquals("Heaviest member's ice accretion over 24 hours", Amounts.parse("frzr_fram_24h_acc_overlap12h_max")!!.sentence)
    }
}
