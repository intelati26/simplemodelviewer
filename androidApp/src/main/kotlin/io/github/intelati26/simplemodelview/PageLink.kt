package io.github.intelati26.simplemodelview

/** What carries from one model page to the next when the page menu switches between them: the valid time on show and the area (by name; a page without that area keeps its own). */
class PageLink(val valid: Long, val sector: String) {
    companion object {
        /** The model pages that take part (REFS, GFS, NBM, HRRR/RRFS). */
        val pages = setOf("spc", "gfs", "nbm", "hourly")
    }
}
