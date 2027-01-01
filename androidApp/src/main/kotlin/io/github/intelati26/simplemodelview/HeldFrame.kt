package io.github.intelati26.simplemodelview

/**
 * The frame a page holds, with the product it was read for. A page's product changes the moment it is picked, its frame only when the new one has arrived: a redraw in between (a drag,
 * a new screen size, the theme) must not take the old product's numbers for the new one's. They can have another meaning and another size (an upper-air stack has eight planes:
 * traced as a paintball they ran the app out of memory).
 */
internal class HeldFrame {
    private var held: Pair<String, FloatArray>? = null

    fun put(productId: String, values: FloatArray) { held = productId to values }

    /** The frame, when it is [productId]'s; null while that product's own is still on its way. */
    fun of(productId: String?): FloatArray? = held?.takeIf { it.first == productId }?.second
}
