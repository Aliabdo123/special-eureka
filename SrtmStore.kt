package com.example.rfplanner

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/**
 * Elevation data as 1-degree .hgt tiles (SRTM3 = 1201x1201, SRTM1 = 3601x3601) kept in the
 * app's private folder. Tiles are memory-mapped, so lookups are fast and RAM use stays low.
 */
class SrtmStore(context: Context) {

    val dir = File(context.filesDir, "srtm").apply { mkdirs() }

    private class Tile(val buf: ShortBuffer, val n: Int)

    private val empty = Tile(ShortBuffer.allocate(0), 0)
    private val cache = ConcurrentHashMap<Int, Tile>()

    companion object {
        private const val VOID = -32768
        const val N3 = 1201
        const val N1 = 3601
        private val nameRe = Regex("([NSns])(\\d{2})([EWew])(\\d{3})")

        fun key(latI: Int, lonI: Int): String = String.format(
            Locale.US, "%s%02d%s%03d",
            if (latI >= 0) "N" else "S", abs(latI),
            if (lonI >= 0) "E" else "W", abs(lonI)
        )

        /** Tile name that covers a coordinate, e.g. N15E044. */
        fun keyFor(lat: Double, lon: Double): String =
            key(floor(lat).toInt(), floor(lon).toInt())

        fun keyFromName(name: String): String? = nameRe.find(name)?.let { m ->
            m.groupValues[1].uppercase() + m.groupValues[2] +
                m.groupValues[3].uppercase() + m.groupValues[4]
        }

        private fun ik(latI: Int, lonI: Int): Int = (latI + 90) * 400 + (lonI + 180)
    }

    fun tileFile(k: String): File = File(dir, "$k.hgt")

    /** Forget mapped tiles (call after files on disk changed). */
    fun reset() = cache.clear()

    fun listTiles(): List<String> =
        dir.list()?.filter { it.endsWith(".hgt") }?.map { it.removeSuffix(".hgt") }?.sorted()
            ?: emptyList()

    private fun load(k: String): Tile {
        val f = tileFile(k)
        if (!f.exists()) return empty
        val len = f.length()
        val n = when (len) {
            N3.toLong() * N3 * 2 -> N3
            N1.toLong() * N1 * 2 -> N1
            else -> return empty
        }
        RandomAccessFile(f, "r").use { raf ->
            val mb = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, len)
            return Tile(mb.asShortBuffer(), n) // big-endian, as in .hgt files
        }
    }

    private fun tile(latI: Int, lonI: Int): Tile {
        val i = ik(latI, lonI)
        return cache[i] ?: load(key(latI, lonI)).also { cache[i] = it }
    }

    private fun hasTile(latI: Int, lonI: Int): Boolean = tile(latI, lonI).n != 0

    /** Elevation in metres (bilinear), or null when there is no data for the point. */
    fun elevation(lat: Double, lon: Double): Double? {
        val latI = floor(lat).toInt()
        val lonI = floor(lon).toInt()
        val t = tile(latI, lonI)
        if (t.n == 0) return null
        val n = t.n
        val y = (latI + 1 - lat) * (n - 1) // row 0 is the northern edge
        val x = (lon - lonI) * (n - 1)
        val x0 = x.toInt().coerceIn(0, n - 2)
        val y0 = y.toInt().coerceIn(0, n - 2)
        val fx = (x - x0).coerceIn(0.0, 1.0)
        val fy = (y - y0).coerceIn(0.0, 1.0)
        val a = t.buf.get(y0 * n + x0).toInt()
        val b = t.buf.get(y0 * n + x0 + 1).toInt()
        val c = t.buf.get((y0 + 1) * n + x0).toInt()
        val d = t.buf.get((y0 + 1) * n + x0 + 1).toInt()
        if (a == VOID || b == VOID || c == VOID || d == VOID) return null
        return a * (1 - fx) * (1 - fy) + b * fx * (1 - fy) + c * (1 - fx) * fy + d * fx * fy
    }

    /** Names of the tiles needed for the circle around a point that have not been imported. */
    fun missingTiles(lat: Double, lon: Double, radiusKm: Double): List<String> {
        val dLat = radiusKm / 111.32
        val dLon = radiusKm / (111.32 * cos(Math.toRadians(lat)).coerceAtLeast(0.1))
        val out = ArrayList<String>()
        for (la in floor(lat - dLat).toInt()..floor(lat + dLat).toInt()) {
            for (lo in floor(lon - dLon).toInt()..floor(lon + dLon).toInt()) {
                if (!hasTile(la, lo)) out.add(key(la, lo))
            }
        }
        return out
    }

    /** Saves one .hgt stream under its canonical tile name. Returns false if it is not a valid tile. */
    fun saveHgt(name: String, input: InputStream): Boolean {
        val k = keyFromName(name) ?: return false
        val tmp = File(dir, "$k.tmp")
        tmp.outputStream().use { input.copyTo(it) }
        val len = tmp.length()
        if (len != N3.toLong() * N3 * 2 && len != N1.toLong() * N1 * 2) {
            tmp.delete()
            return false
        }
        return commit(tmp, k)
    }

    /** Replaces a tile with a finished temporary file (the old mapping stays valid until released). */
    fun commit(tmp: File, k: String): Boolean {
        val dst = tileFile(k)
        if (tmp.renameTo(dst)) return true
        return try {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
            true
        } catch (e: Exception) {
            false
        }
    }
}
