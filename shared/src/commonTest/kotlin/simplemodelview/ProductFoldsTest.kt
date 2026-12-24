package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProductFoldsTest {
    /** The arrays of a REFS 12Z run (2026-12-18) that could be products. */
    private val ids = """
        bliz_prob_t<0p250_t>035_t>0p010
        bliz_prob_t<0p500_t>030_t>0p010
        cld_high_mean
        cld_low_mean
        cld_mid_mean
        cref
        cref_max
        cref_nmep_r013_t040
        cref_pb_t040
        fosberg_max
        fosberg_mean
        fosberg_min
        fosberg_prob_t>050
        fosberg_prob_t>075
        frzr_fram_03h_acc_mean
        frzr_fram_24h_acc_overlap12h_mean
        frzr_qpf_03h_acc_max
        frzr_qpf_03h_acc_mean
        frzr_qpf_03h_acc_prob_t>0p060
        frzr_qpf_24h_acc_overlap12h_max
        frzr_qpf_24h_acc_overlap12h_mean
        frzr_qpf_24h_acc_overlap12h_prob_t>0p060
        gust_max
        gust_mean
        gust_min
        lr75_mean
        maxref1km_04h_max_overlap_max
        maxref1km_24h_max_overlap12h_max
        maxref1km_mucape_04h_max_overlap_nmep_r013_t>040
        maxref1km_mucape_04h_max_overlap_pb_t>040
        maxref1km_mucape_24h_max_overlap12h_nmep_r013_t>040
        maxref1km_mucape_24h_max_overlap12h_pb_t>040
        mucape_mean
        percentile
        pmsl_mean
        ptype_consensus
        pwat_mean
        pwat_prob_t>0p500_t<0p800
        qpf_01h_acc_mean
        qpf_01h_acc_prob_t>001
        qpf_01h_acc_prob_t>0p010
        qpf_03h_acc_max
        qpf_03h_acc_mean
        qpf_03h_acc_nmep_r013_t>001
        qpf_03h_acc_nmep_r013_t>003
        qpf_03h_acc_pmmean
        qpf_06h_acc
        qpf_06h_acc_max
        qpf_06h_acc_mean
        qpf_06h_acc_nmep_r013_t>0p100
        qpf_06h_acc_nmep_r013_t>0p250
        qpf_06h_acc_pmmean
        qpf_06h_acc_prob_t>001
        qpf_06h_acc_prob_t>002
        qpf_06h_acc_prob_t>003
        qpf_06h_acc_prob_t>0p010
        qpf_24h_acc_overlap12h
        qpf_24h_acc_overlap12h_max
        qpf_24h_acc_overlap12h_mean
        qpf_24h_acc_overlap12h_pmmean
        qpf_48h_acc_overlap12h_max
        qpf_48h_acc_overlap12h_mean
        qpf_48h_acc_overlap12h_pmmean
        rh2m_max
        rh2m_mean
        rh2m_min
        rh2m_s10m_prob_t<010_t>030
        rh2m_s10m_prob_t<015_t>015
        rh2m_s10m_prob_t<015_t>020
        rh2m_s10m_prob_t<015_t>025
        rh2m_s10m_prob_t<020_t>015
        rh2m_s10m_prob_t<020_t>020
        rh2m_s10m_prob_t<020_t>025
        rh2m_s10m_prob_t<025_t>015
        rh2m_s10m_prob_t<025_t>020
        rh2m_s10m_prob_t<025_t>025
        rh2m_s10m_prob_t<030_t>015
        rh2m_s10m_prob_t<030_t>020
        rh2m_s10m_prob_t<035_t>010
        rh2m_s10m_prob_t<035_t>015
        s10m_01h_max_max
        s10m_01h_max_mean
        s10m_01h_max_min
        s10m_04h_max_overlap_max
        s10m_04h_max_overlap_nmep_r013_t030
        s10m_04h_max_overlap_nmep_r013_t050
        s10m_04h_max_overlap_pb_t030
        s10m_24h_max_overlap12h_max
        s10m_24h_max_overlap12h_nmep_r013_t030
        s10m_24h_max_overlap12h_nmep_r013_t050
        s10m_24h_max_overlap12h_pb_t030
        sbcape_max
        sbcape_mean
        sbcape_min
        sbcape_prob_t>1000
        sbcape_prob_t>2000
        sbcape_prob_t>500
        sbcape_smooth_mean
        sbcinh_mean
        shrmag06_mean
        snow_01h_acc_mean
        snow_01h_acc_prob_t>001
        snow_01h_acc_prob_t>002
        snow_12h_acc_max
        snow_12h_acc_mean
        snow_12h_acc_pmmean
        snow_12h_acc_prob_t>004
        snow_12h_acc_prob_t>008
        snow_12h_acc_prob_t>012
        snow_24h_acc_overlap12h_max
        snow_24h_acc_overlap12h_mean
        snow_24h_acc_overlap12h_pmmean
        snow_24h_acc_overlap12h_prob_t>004
        snow_24h_acc_overlap12h_prob_t>008
        snow_24h_acc_overlap12h_prob_t>012
        srh01_mean
        srh03_mean
        step
        stp_fixed_24h_max_overlap12h_mean
        stp_fixed_mean
        stp_fixed_prob_t>001
        stp_fixed_prob_t>003
        t2m_mean
        t500_mean
        t700_mean
        t850_mean
        td2m_mean
        u10m_mean
        u500_mean
        u700_mean
        u850_mean
        uh03_04h_max_overlap
        uh25_01h_max_max
        uh25_04h_max_overlap
        uh25_04h_max_overlap_max
        uh25_04h_max_overlap_nmep_r013_t>99.85p
        uh25_04h_max_overlap_nmep_r013_t>99.95p
        uh25_04h_max_overlap_pb_t>99.85p
        uh25_04h_max_overlap_pb_t>99.95p
        uh25_24h_max_overlap12h
        uh25_24h_max_overlap12h_max
        uh25_24h_max_overlap12h_nmep_r013_t>99.85p
        uh25_24h_max_overlap12h_nmep_r013_t>99.95p
        uh25_24h_max_overlap12h_pb_t>99.85p
        uh25_24h_max_overlap12h_pb_t>99.95p
        uh25min_04h_min_overlap
        uh25min_04h_min_overlap_min
        uh25min_04h_min_overlap_nmep_r013_t<-35
        uh25min_04h_min_overlap_nmep_r013_t<-70
        uh25min_24h_min_overlap12h
        uh25min_24h_min_overlap12h_min
        uh25min_24h_min_overlap12h_nmep_r013_t<-35
        uh25min_24h_min_overlap12h_nmep_r013_t<-70
        ushr06_mean
        v10m_mean
        v500_mean
        v700_mean
        v850_mean
        vshr06_mean
        wmax_04h_max_overlap_max
        wmax_04h_max_overlap_nmep_r013_t020
        wmax_04h_max_overlap_nmep_r013_t030
        wmax_04h_max_overlap_pb_t020
        wmax_24h_max_overlap12h_max
        wmax_24h_max_overlap12h_nmep_r013_t020
        wmax_24h_max_overlap12h_nmep_r013_t030
        wmax_24h_max_overlap12h_pb_t020
        z500_mean
        z700_mean
        z850_mean
    """.trimIndent().lines().map { it.trim() }.filter { it.isNotEmpty() }

    @Test fun everyFoldedIdRoundTripsAndTheChipsReachEveryProduct() {
        val folded = ids.mapNotNull { Folds.parse(it) }
        assertTrue(folded.size > 80, "folded ${folded.size}")
        for (f in folded) {
            assertEquals(f.entry.axes.size, f.values.size, f.id)
            for (k in f.entry.axes.indices) {
                val options = Folds.choices(f, k, folded)
                assertTrue(f.values[k] in options, "${f.id} axis $k")
                // choosing its own setting gives itself back
                assertEquals(f.id, Folds.change(f, k, f.values[k], folded)?.id, f.id)
                // every other choice gives a product of the same entry
                for (o in options) assertEquals(f.entry, Folds.change(f, k, o, folded)?.entry, f.id)
            }
        }
        // no two products are the same settings of one entry
        for (e in folded.groupBy { it.entry }) assertEquals(e.value.size, e.value.map { it.values }.distinct().size, e.key.id)
    }

    @Test fun theDefinitionsReadTheNames() {
        fun v(id: String) = Folds.parse(id)!!.let { it.entry.id to it.values }
        assertEquals("fold-qpf-prob" to listOf("prob", "1", "0p010"), v("qpf_01h_acc_prob_t>0p010"))
        assertEquals("fold-qpf-prob" to listOf("nmep", "6", "0p250"), v("qpf_06h_acc_nmep_r013_t>0p250"))
        assertEquals("fold-qpf-amount" to listOf("member", "24"), v("qpf_24h_acc_overlap12h"))
        assertEquals("fold-qpf-amount" to listOf("pmmean", "48"), v("qpf_48h_acc_overlap12h_pmmean"))
        assertEquals("fold-cref" to listOf("max"), v("cref_max"))
        assertEquals("fold-cref-prob" to listOf("lines"), v("pbl_cref"))
        assertEquals("fold-uh25" to listOf("pb", "24", "99.85p"), v("uh25_24h_max_overlap12h_pb_t>99.85p"))
        assertEquals("fold-uh25" to listOf("max", "1", ""), v("uh25_01h_max_max"))
        assertEquals("fold-uh25" to listOf("member", "4", ""), v("uh25_04h_max_overlap"))
        assertEquals("fold-uh25min" to listOf("nmep", "24", "-35"), v("uh25min_24h_min_overlap12h_nmep_r013_t<-35"))
        assertEquals("fold-wmax" to listOf("nmep", "4", "030"), v("wmax_04h_max_overlap_nmep_r013_t030"))
        assertEquals("fold-maxref" to listOf("pb", "24"), v("maxref1km_mucape_24h_max_overlap12h_pb_t>040"))
        assertEquals("fold-cloud" to listOf("total"), v("cld_total_mean"))
        assertEquals("fold-sbcape" to listOf("prob", "1000"), v("sbcape_prob_t>1000"))
        assertEquals("fold-rhwind" to listOf("20", "15"), v("rh2m_s10m_prob_t<020_t>015"))
        assertEquals("fold-sbcape" to listOf("smooth", ""), v("sbcape_smooth_mean"))
        assertEquals("fold-stp" to listOf("max24", ""), v("stp_fixed_24h_max_overlap12h_mean"))
        assertEquals("fold-uh25" to listOf("lines", "4", "99.85p"), v("pbl_uh25"))
        assertEquals("fold-uh25" to listOf("lines", "24", "99.95p"), v("pbl_uh25_24_p9995"))
        assertEquals("fold-bliz" to listOf("0p500|030|0p010"), v("bliz_prob_t<0p500_t>030_t>0p010"))
        assertEquals("fold-gust" to listOf("wind", "max"), v("s10m_01h_max_max"))
        assertEquals("fold-srh" to listOf("03"), v("srh03_mean"))
        assertEquals("fold-pwat" to listOf("prob"), v("pwat_prob_t>0p500_t<0p800"))
        assertEquals(setOf("fold-gust"), Folds.foldIds(setOf("fold-s10m-1h", "gust_max")))
        assertNull(Folds.parse("t2m_mean")); assertNull(Folds.parse("lr75_mean"))
    }

    @Test fun aChangeKeepsWhatItCanAndTakesTheNearestOtherwise() {
        val all = ids.mapNotNull { Folds.parse(it) }
        // the neighborhood probabilities are made for 3 and 6 hours only: 1 h is not offered under them, and from 3 h the nearest value is taken
        val now = Folds.parse("qpf_06h_acc_nmep_r013_t>0p250")!!
        assertEquals(listOf("3", "6"), Folds.choices(now, 1, all))
        assertNull(Folds.change(now, 1, "1", all))
        assertEquals("qpf_03h_acc_nmep_r013_t>001", Folds.change(now, 1, "3", all)?.id)          // (0.25 in is not made for 3 h: the nearest it has is 1 in)
        // UH: from the 4 h paintball at 99.95 to 24 h keeps the paintball and the percentile
        val uh = Folds.parse("uh25_04h_max_overlap_pb_t>99.95p")!!
        assertEquals("uh25_24h_max_overlap12h_pb_t>99.95p", Folds.change(uh, 1, "24", all)?.id)
        // to the member, which has no threshold
        assertEquals("uh25_04h_max_overlap", Folds.change(uh, 0, "member", all)?.id)
    }

    @Test fun thePickerListsOneRowForEachFoldedEntry() {
        val products = ids.map { Product(it, it, "g", Style(), false, null, Grid.REFS) }
        val rows = Folds.foldPicker(products)
        val entries = rows.filter { it.id.startsWith("fold-") }
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertTrue(rows.size < ids.size / 2 + 20, "rows ${rows.size} of ${ids.size}")
        assertEquals(setOf("fold-cref", "fold-gust"), Folds.foldIds(setOf("cref_max", "gust_min")))
    }

    @Test fun anEntryOpensTheLastUsedProductOrItsDefault() {
        val entry = Folds.entryOf("fold-qpf-amount")!!
        assertEquals("qpf_06h_acc_mean", Folds.open(entry, ids))
        assertEquals("qpf_24h_acc_overlap12h_max", Folds.open(entry, ids, "qpf_24h_acc_overlap12h_max"))
        assertEquals("qpf_01h_acc_mean", Folds.open(entry, listOf("qpf_01h_acc_mean", "qpf_03h_acc_max")))
        assertNull(Folds.open(entry, listOf("t2m_mean")))
    }

    @Test fun totalCloudCoverIsTheRandomOverlapOfTheThreeLayers() {
        val t = CloudTotal.total(floatArrayOf(50f, 0f, 100f, Float.NaN), floatArrayOf(50f, 0f, 0f, 10f), floatArrayOf(0f, 0f, 0f, 10f))
        assertEquals(75f, t[0], 0.01f); assertEquals(0f, t[1]); assertEquals(100f, t[2]); assertTrue(t[3].isNaN())
    }
}
