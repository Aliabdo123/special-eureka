package com.example.rfplanner

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.cos
import kotlin.math.sqrt

/** A rendered patch of coloured, shaded terrain with its place in normalised Mercator space. */
class ReliefLayer(
    val image: ImageBitmap,
    val x0: Double,
    val x1: Double,
    val y0: Double,
    val y1: Double,
    val min: Double,
    val max: Double
)

object Relief {
    // elevation colour ramp: low = green ... high = white
    val stops = doubleArrayOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0)
    val colors = intArrayOf(0x2E7D32, 0x7CB342, 0xF9E24D, 0xD98B2B, 0x8D5524, 0xFFFFFF)

    fun rgbAt(t0: Double): Int {
        val t = t0.coerceIn(0.0, 1.0)
        var i = 0
        while (i < stops.size - 2 && t > stops[i + 1]) i++
        val f = ((t - stops[i]) / (stops[i + 1] - stops[i])).coerceIn(0.0, 1.0)
        val a = colors[i]
        val b = colors[i + 1]
        fun ch(shift: Int): Int {
            val ca = (a shr shift) and 255
            val cb = (b shr shift) and 255
            return (ca + (cb - ca) * f).toInt()
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * Renders an area 1.5x the screen size around the view centre.
     * The colour range is taken from the data inside that area.
     */
    fun render(
        store: SrtmStore, cx: Double, cy: Double, worldPx: Double, vw: Int, vh: Int
    ): ReliefLayer? {
        val step = 8
        val cols = (vw * 1.5).toInt() / step
        val rows = (vh * 1.5).toInt() / step
        if (cols < 3 || rows < 3) return null
        val dx = step / worldPx
        val x0 = cx - cols * dx / 2
        val y0 = cy - rows * dx / 2

        val elev = FloatArray(cols * rows) { Float.NaN }
        var mn = Float.MAX_VALUE
        var mx = -Float.MAX_VALUE
        for (r in 0 until rows) {
            val ny = y0 + (r + 0.5) * dx
            if (ny < 0.0 || ny > 1.0) continue
            val lat = Mercator.lat(ny)
            for (c in 0 until cols) {
                val nx = x0 + (c + 0.5) * dx
                if (nx < 0.0 || nx > 1.0) continue
                val e = store.elevation(lat, Mercator.lon(nx)) ?: continue
                val f = e.toFloat()
                elev[r * cols + c] = f
                if (f < mn) mn = f
                if (f > mx) mx = f
            }
        }
        if (mx < mn) return null
        if (mx - mn < 1f) mx = mn + 1f

        val cellM = step * 40075016.686 * cos(Math.toRadians(Mercator.lat(cy))) / worldPx
        val px = IntArray(cols * rows)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val e = elev[r * cols + c]
                if (e.isNaN()) continue
                fun at(rr: Int, cc: Int): Double {
                    val v = elev[rr.coerceIn(0, rows - 1) * cols + cc.coerceIn(0, cols - 1)]
                    return (if (v.isNaN()) e else v).toDouble()
                }
                // terrain exaggerated x2 so the relief is easy to read
                val dzdx = (at(r, c + 1) - at(r, c - 1)) / (2 * cellM) * 2.0
                val dzdyN = -(at(r + 1, c) - at(r - 1, c)) / (2 * cellM) * 2.0
                // light from the north-west
                val dot = (0.5 * dzdx - 0.5 * dzdyN + 0.7071) / sqrt(dzdx * dzdx + dzdyN * dzdyN + 1.0)
                val shade = (0.45 + 0.55 * dot / 0.7071).coerceIn(0.35, 1.3)
                val rgb = rgbAt(((e - mn) / (mx - mn)).toDouble())
                val rr = (((rgb shr 16) and 255) * shade).toInt().coerceAtMost(255)
                val gg = (((rgb shr 8) and 255) * shade).toInt().coerceAtMost(255)
                val bb = ((rgb and 255) * shade).toInt().coerceAtMost(255)
                px[r * cols + c] = (0xB4 shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        val bmp = Bitmap.createBitmap(px, cols, rows, Bitmap.Config.ARGB_8888)
        return ReliefLayer(
            bmp.asImageBitmap(), x0, x0 + cols * dx, y0, y0 + rows * dx,
            mn.toDouble(), mx.toDouble()
        )
    }
}
