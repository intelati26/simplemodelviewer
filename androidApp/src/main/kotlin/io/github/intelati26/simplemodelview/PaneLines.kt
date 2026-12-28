package io.github.intelati26.simplemodelview

import simplemodelview.View

/** Lines laid out for one picture ([view], by identity), with their labels. */
internal class LaidLines(val view: View, val layers: List<GpuLayer>, val labels: List<GpuTextLayer> = emptyList())

/**
 * What a page's own picture has drawn over its field, a slot for each kind, and which of it goes on which pane. Two rules, both broken once (December 2026):
 * a kind is only ever replaced by its own kind (clearing the helicity lines took the probability lines with them), and a compare's second pane gets
 * what it is given and never the first pane's. No Android and no GPU here, so the plain tests check it (PaneLinesTest).
 */
internal class PaneLines {
    var contours: LaidLines? = null
    /** Other fields' lines over the picture: the updraft helicity's, the dewpoint's. */
    var field: LaidLines? = null
    /** The member-probability lines of a REFS paintball product. */
    var probability: LaidLines? = null
    var barbs: LaidLines? = null
    /** Warnings and outlooks: the time's, not a product's, so both panes have them. */
    var outlines: LaidLines? = null

    private fun LaidLines?.on(v: View) = this?.takeIf { it.view === v }
    private fun List<LaidLines?>.layersOn(v: View) = flatMap { it.on(v)?.layers ?: emptyList() }

    /** The page's own picture [v]: every slot laid out for it, the barbs on top. */
    fun first(v: View): List<GpuLayer> = listOf(contours, field, probability, outlines, barbs).layersOn(v)

    /** A compare's second pane on [v]: its own lines as given, and the outlines. */
    fun second(v: View, contours: LaidLines?, field: LaidLines?, barbs: LaidLines?): List<GpuLayer> = listOf(contours, field, outlines, barbs).layersOn(v)

    /** The labels on the page's own picture. */
    fun labels(v: View): List<GpuTextLayer> = listOf(contours, field, probability).flatMap { it.on(v)?.labels ?: emptyList() }

    fun clear() { contours = null; field = null; probability = null; barbs = null; outlines = null }
}
