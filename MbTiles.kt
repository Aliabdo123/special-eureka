package com.example.rfplanner

import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sinh

/** Web-Mercator projection to normalised world coordinates (0..1). */
object Mercator {
    fun x(lon: Double): Double = (lon + 180.0) / 360.0

    fun y(lat: Double): Double {
        val s = sin(Math.toRadians(lat.coerceIn(-85.0511, 85.0511)))
        return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
    }

    fun lon(x: Double): Double = x * 360.0 - 180.0

    fun lat(y: Double): Double = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
}

/** Reads raster tiles (PNG/JPG) from an MBTiles file stored on the device. */
class MbTiles(path: String) {
    private val db: SQLiteDatabase =
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
    private val meta = HashMap<String, String>()
    private val cache = LruCache<Long, ImageBitmap>(400)

    val minZoom: Int
    val maxZoom: Int
    val bounds: DoubleArray? // west, south, east, north

    init {
        try {
            db.rawQuery("SELECT name, value FROM metadata", null).use { c ->
                while (c.moveToNext()) meta[c.getString(0)] = c.getString(1) ?: ""
            }
        } catch (e: Exception) {
            // metadata is optional
        }
        var mn = meta["minzoom"]?.toIntOrNull()
        var mx = meta["maxzoom"]?.toIntOrNull()
        if (mn == null || mx == null) {
            db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                if (c.moveToFirst()) {
                    mn = c.getInt(0)
                    mx = c.getInt(1)
                }
            }
        }
        minZoom = mn ?: 0
        maxZoom = mx ?: 18
        bounds = meta["bounds"]?.split(",")
            ?.mapNotNull { it.trim().toDoubleOrNull() }
            ?.takeIf { it.size == 4 }
            ?.toDoubleArray()
    }

    private fun key(z: Int, x: Int, y: Int): Long =
        (z.toLong() shl 56) or (x.toLong() shl 28) or y.toLong()

    fun cached(z: Int, x: Int, y: Int): ImageBitmap? =
        synchronized(cache) { cache.get(key(z, x, y)) }

    /** Loads a tile into the cache (call from a background thread). */
    fun ensure(z: Int, x: Int, y: Int) {
        try {
            val n = 1 shl z
            if (x !in 0 until n || y !in 0 until n) return
            val k = key(z, x, y)
            if (synchronized(cache) { cache.get(k) } != null) return
            // MBTiles rows are stored in TMS order (flipped vertically).
            db.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?",
                arrayOf(z.toString(), x.toString(), (n - 1 - y).toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    val bytes = c.getBlob(0)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                        synchronized(cache) { cache.put(k, bmp.asImageBitmap()) }
                    }
                }
            }
        } catch (e: Exception) {
            // the file may have been closed while loading; ignore
        }
    }

    fun close() {
        try {
            db.close()
        } catch (e: Exception) {
        }
    }
}
