package io.github.intelati26.simplemodelview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.core.graphics.createBitmap

/** One name for the GPU map: [x] and [y] are where the place is, as fractions of the picture (y down); [dx], [dy] move it by screen pixels, and [align] is -1 (text starts at the point), 0 (centered) or 1 (text ends at it). */
class GpuLabel(val text: String, val x: Float, val y: Float, val dx: Float = 0f, val dy: Float = 0f, val align: Int = 0, val z: Float = 0f)

/** The names drawn by the GPU: each is a dot and the text centered above it (with [dots] off, only the text, centered on the point: a contour's label), [sizePx] high on the screen at any zoom, in [ink] with a [halo] around it. */
class GpuTextLayer(val labels: List<GpuLabel>, val sizePx: Float, val ink: Int, val halo: Int, val dots: Boolean = true, val dotScale: Float = 1f,
    /** The labels are places on the globe: [GpuLabel.x], [GpuLabel.y] and [GpuLabel.z] are the unit vector, and the live camera puts them on the screen. */
    val sphere: Boolean = false)

/**
 * Glyphs drawn once with Android's own text drawing into one texture: the red channel is the glyph, the green channel the glyph with an outline around it (the halo
 * the bitmap path draws behind its text). The map draws a name as one small quad a glyph, so a name keeps its size and sharpness at every zoom.
 */
internal class GlyphAtlas(val sizePx: Float) {
    class Glyph(val u0: Float, val v0: Float, val u1: Float, val v1: Float, val advance: Float)

    val pad = Math.ceil(sizePx * 0.25).toInt()
    val cell = Math.ceil(sizePx * 1.35).toInt() + 2 * pad
    val ascent: Float
    val glyphs = HashMap<Char, Glyph>()
    val width: Int
    val height: Int
    val rgba: ByteBuffer

    companion object {
        const val DOT = '\u0001'
        val chars: List<Char> = (32..126).map { it.toChar() } + (160..255).map { it.toChar() } + '\u2033' + DOT
    }

    init {
        val columns = 16
        val rows = (chars.size + columns - 1) / columns
        width = columns * cell; height = rows * cell
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sizePx; typeface = Typeface.DEFAULT; color = 0xFFFFFFFF.toInt() }
        ascent = -text.ascent()
        val fill = createBitmap(width, height)
        val outline = createBitmap(width, height)
        val fc = Canvas(fill); val oc = Canvas(outline)
        val stroke = Paint(text).apply { style = Paint.Style.STROKE; strokeWidth = sizePx / 5f; strokeJoin = Paint.Join.ROUND }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        for ((i, ch) in chars.withIndex()) {
            val x0 = (i % columns) * cell; val y0 = (i / columns) * cell
            val baseX = x0 + pad.toFloat(); val baseY = y0 + pad + ascent
            if (ch == DOT) {
                val cx = x0 + cell / 2f; val cy = y0 + cell / 2f
                oc.drawCircle(cx, cy, sizePx * 0.28f, dot); fc.drawCircle(cx, cy, sizePx * 0.18f, dot)
            } else {
                val s = ch.toString()
                oc.drawText(s, baseX, baseY, stroke); oc.drawText(s, baseX, baseY, text); fc.drawText(s, baseX, baseY, text)
            }
            glyphs[ch] = Glyph(x0.toFloat() / width, y0.toFloat() / height, (x0 + cell).toFloat() / width, (y0 + cell).toFloat() / height, if (ch == DOT) 0f else text.measureText(ch.toString()))
        }
        val a = IntArray(width * height); val b = IntArray(width * height)
        fill.getPixels(a, 0, width, 0, 0, width, height); outline.getPixels(b, 0, width, 0, 0, width, height)
        rgba = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        for (k in a.indices) { rgba.put((a[k] ushr 24).toByte()); rgba.put((b[k] ushr 24).toByte()); rgba.put(0); rgba.put(0) }
        rgba.rewind()
        fill.recycle(); outline.recycle()
    }

    fun widthOf(s: String): Float = s.sumOf { (glyphs[it]?.advance ?: glyphs['?']!!.advance).toDouble() }.toFloat()

    /**
     * The instances of a layer: per glyph 11 floats (anchor x, y; offset x, y of the quad's corner in pixels; quad width, height; u0, v0, u1, v1; anchor z, for the globe). The atlas is drawn at
     * one size and a layer of another size scales its quads (and so its offsets and advances) by that ratio.
     */
    fun instances(layer: GpuTextLayer): FloatArray {
        val k = layer.sizePx / sizePx
        val out = ArrayList<Float>(layer.labels.size * 12 * 11)
        fun put(l: GpuLabel, g: Glyph, ox: Float, oy: Float, w: Float, h: Float) { out += listOf(l.x, l.y, ox + l.dx, oy + l.dy, w, h, g.u0, g.v0, g.u1, g.v1, l.z) }
        for (l in layer.labels) {
            if (layer.dots) glyphs[DOT]?.let { val c = cell * k * layer.dotScale; put(l, it, -c / 2f, -c / 2f, c, c) }
            val width = widthOf(l.text) * k
            var pen = when (l.align) { -1 -> 0f; 1 -> -width; else -> -width / 2f }
            val baseline = if (layer.dots) -layer.sizePx * 0.45f else layer.sizePx * 0.33f
            for (ch in l.text) {
                val g = glyphs[ch] ?: glyphs['?']!!
                put(l, g, pen - pad * k, baseline - (ascent + pad) * k, cell * k, cell * k)
                pen += g.advance * k
            }
        }
        return out.toFloatArray()
    }
}
