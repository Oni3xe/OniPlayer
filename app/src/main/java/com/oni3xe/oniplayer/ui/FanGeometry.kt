package com.oni3xe.oniplayer.ui

import kotlin.math.abs
import kotlin.math.sqrt

/** One spectrum band as a centre line from its start (under the art) to its end (the right frame edge), [stroke] wide. */
data class FanBand(val sx: Float, val sy: Float, val ex: Float, val ey: Float, val stroke: Float)

/**
 * Geometry of the Now Playing spectrum fan, in px of the band area.
 *
 * [artLeft]..[artBottom] is the album art square, [cornerX] the right frame edge and [cornerY] the tab bar's bottom
 * (the top of the band area). The bands radiate from one origin hidden under the art. At the art's right edge the
 * envelope runs from the art top to the art bottom, and the outer edge of the top band ends at the corner.
 * [originX]/[originY] is where the band centre lines meet.
 */
class FanGeometry(
    val originX: Float,
    val originY: Float,
    val bands: List<FanBand>,
    val artLeft: Float,
    val artTop: Float,
    val artRight: Float,
    val artBottom: Float,
    val cornerX: Float,
    val cornerY: Float,
    /** Width of the widest thing drawn for a band (stroke, or the glow when it is drawn), divided by the stroke. */
    val renderedScale: Float = 1f,
) {
    /** Vertical span of the rendered band envelope (stroke and glow) where it meets the art's right edge. */
    fun leftExtent(): Pair<Float, Float> {
        val first = bands.first()
        val last = bands.last()
        return edgeY(first, artRight, -1f, renderedScale) to edgeY(last, artRight, 1f, renderedScale)
    }

    /** The outer (upper) end corner of the top band as rendered (stroke and glow). */
    fun topBandEnd(): Pair<Float, Float> = endCorner(bands.first(), -1f, renderedScale)

    /** The envelope as a polygon (top-left, top-right, bottom-right, bottom-left), for clipping the glow. */
    fun envelope(): List<Pair<Float, Float>> {
        val f = bands.first()
        val l = bands.last()
        return listOf(
            f.sx to edgeY(f, f.sx, -1f, renderedScale), cornerX to cornerY,
            cornerX to edgeY(l, cornerX, 1f, renderedScale), l.sx to edgeY(l, l.sx, 1f, renderedScale),
        )
    }

    companion object {
        /** Where the bands start, as a fraction of the art width: inside the art, so the origin stays hidden under it. */
        const val START_FRACTION = 0.45f

        fun compute(
            artLeft: Float, artTop: Float, artSize: Float, cornerX: Float, cornerY: Float, count: Int, startFraction: Float = START_FRACTION, renderedScale: Float = 1f,
        ): FanGeometry {
            val n = count.coerceAtLeast(1)
            val artRight = artLeft + artSize
            val artBottom = artTop + artSize
            val cy = artTop + artSize / 2
            val rise = (artTop - cornerY).coerceAtLeast(0f)
            val run = (cornerX - artRight).coerceAtLeast(1f)
            val slope = rise / run // how far the envelope opens per px to the right
            val startX = artLeft + artSize * startFraction
            // Envelope half height at the start and at the right edge; it grows linearly, so the edges meet at one origin.
            val halfStart = artSize / 2 - slope * (artRight - startX)
            val halfEnd = artSize / 2 + slope * (cornerX - artRight)
            val pitchStart = 2 * halfStart / n
            val sw = (pitchStart * 0.56f).coerceAtLeast(1f)
            val bands = (0 until n).map { i ->
                val f = if (n == 1) 0f else (2f * i / (n - 1) - 1f) // -1 top .. 1 bottom
                // centre lines sit half a stroke inside the envelope; the stroke's vertical reach is sw/2 * cos(angle)
                val inset = sw * renderedScale / 2 * sqrt(1 + (abs(f) * slope) * (abs(f) * slope))
                val cs = halfStart - inset
                val ce = halfEnd - inset
                FanBand(startX, cy + f * cs, cornerX, cy + f * ce, sw)
            }
            val originX = if (slope > 1e-6f) artRight - (artSize / 2) / slope else startX
            // The top band's rendered outer end corner is its centre end plus half the rendered width along the
            // upward normal: move the centre end so that corner lands exactly on (cornerX, cornerY).
            val fixed = bands.toMutableList()
            run {
                val b = fixed[0]
                val dx = b.ex - b.sx
                val dy = b.ey - b.sy
                val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
                val ux = dx / len
                val uy = dy / len
                var nx = -uy
                var ny = ux
                if (ny < 0) { nx = -nx; ny = -ny }
                // downward normal (nx, ny); the upward one is its negative
                fixed[0] = b.copy(ex = cornerX + nx * b.stroke * renderedScale / 2, ey = cornerY + ny * b.stroke * renderedScale / 2)
            }
            return FanGeometry(originX.coerceAtLeast(startX), cy, fixed, artLeft, artTop, artRight, artBottom, cornerX, cornerY, renderedScale)
        }

        /** y of the upper ([side] < 0) or lower edge of [b] at [x]. */
        private fun edgeY(b: FanBand, x: Float, side: Float, scale: Float): Float {
            val dx = b.ex - b.sx
            val dy = b.ey - b.sy
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            val ux = dx / len
            val uy = dy / len
            // normal pointing down: (-uy, ux) rotated so that its y is positive
            var nx = -uy
            var ny = ux
            if (ny < 0) { nx = -nx; ny = -ny }
            val yc = b.sy + (x - b.sx) * dy / dx
            // the edge crosses the vertical line x shifted by the normal; solve along the normal from the centre line
            val shift = (b.stroke * scale / 2) / ny.coerceAtLeast(1e-6f)
            return yc + side * shift
        }

        private fun endCorner(b: FanBand, side: Float, scale: Float): Pair<Float, Float> {
            val dx = b.ex - b.sx
            val dy = b.ey - b.sy
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            val ux = dx / len
            val uy = dy / len
            var nx = -uy
            var ny = ux
            if (ny < 0) { nx = -nx; ny = -ny }
            return (b.ex + side * nx * b.stroke * scale / 2) to (b.ey + side * ny * b.stroke * scale / 2)
        }
    }
}
