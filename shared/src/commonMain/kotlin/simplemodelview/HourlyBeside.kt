package simplemodelview

/** What a comparison on the HRRR/RRFS page puts under the model on show, at the same valid time. */
enum class HourlyBeside {
    /** The other model ([HourlyModel.beside]). */
    MODEL,
    /** The same model's run before, to see whether the forecast is holding or moving. */
    EARLIER,
    /** SPC's REFS: the ensemble's field of the same quantity, or its members' storms. */
    REFS;

    /** How the menu and the pane name it, beside [model]. */
    fun title(model: HourlyModel): String = when (this) {
        MODEL -> model.beside.title
        EARLIER -> "the earlier run"
        REFS -> "REFS"
    }

    companion object {
        /**
         * The REFS field that goes with a product of the hourly page, by the hourly product's id. Only where the two are the same quantity over the same period: the mean of
         * a field that is smooth, and for storms the members' reflectivity over 40 dBZ (a mean would wash them out and a maximum would draw every member's storm as one).
         * The page has no counterpart for the rest (the gust, the 10 m wind, the snow, the totals since the run began).
         */
        private val refs = mapOf(
            "refc_gfs" to "cref_pb_t040",
            HourlyCatalog.COMPOSITE_UH to "cref_pb_t040",
            HourlyCatalog.UH25 to "uh25_01h_max_max",
            "t2m_gfs" to "t2m_mean",
            "td2m_gfs" to "td2m_mean",
            "pmsl_gfs" to "pmsl_mean",
            "pwat_gfs" to "pwat_mean",
            "cape_gfs" to "sbcape_mean",
            "cin_gfs" to "sbcinh_mean",
            "apcp1_hourly" to "qpf_01h_acc_mean",
            "srh3_hourly" to "srh03_mean",
            "srh1_hourly" to "srh01_mean",
        )

        /** The levels REFS has heights and winds at (the hourly page has more). */
        private val refsLevels = setOf(850, 700, 500, WindProducts.STACK)

        /** The id of the REFS product beside the hourly product [id], or null when REFS has none. The heights and winds have one id on both pages. */
        fun refsProduct(id: String): String? = refs[id] ?: id.takeIf { WindProducts.planeLevel(it) in refsLevels }
    }
}
