package com.example.rfplanner

import org.json.JSONObject
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Coverage is exported as real map data, not just a marker:
 *  - KMZ and GeoJSON: polygons for every coverage class (works in nearly every map program)
 *  - GeoTIFF: a georeferenced image (QGIS, Global Mapper, ArcGIS)
 */
object Export {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun n5(v: Double) = String.format(Locale.US, "%.5f", v)
    private fun n6(v: Double) = String.format(Locale.US, "%.6f", v)

    private val classNames = mapOf(
        4 to "Good (>=10 dB)",
        3 to "Marginal (0-10 dB)",
        2 to "No coverage"
    )
    private val classIds = mapOf(4 to "good", 3 to "marginal", 2 to "none")

    private class Rect(val cls: Int, val c0: Int, val c1: Int, val r0: Int, val r1: Int)

    /** Merges equal cells into as few rectangles as possible (rows first, then vertically). */
    private fun rects(cov: CoverageResult): List<Rect> {
        val n = cov.size
        val out = ArrayList<Rect>()
        val active = HashMap<Long, Int>() // run key -> first row
        fun key(cl: Int, c0: Int, c1: Int): Long =
            (cl.toLong() shl 40) or (c0.toLong() shl 20) or c1.toLong()

        for (r in 0..n) {
            val current = HashSet<Long>()
            if (r < n) {
                var c = 0
                while (c < n) {
                    val cl = cov.cls[r * n + c].toInt()
                    if (cl < 2) {
                        c++
                        continue
                    }
                    var e = c + 1
                    while (e < n && cov.cls[r * n + e].toInt() == cl) e++
                    current.add(key(cl, c, e))
                    c = e
                }
            }
            val iter = active.entries.iterator()
            while (iter.hasNext()) {
                val en = iter.next()
                if (en.key !in current) {
                    val k = en.key
                    out.add(
                        Rect(
                            (k shr 40).toInt(),
                            ((k shr 20) and 0xFFFFF).toInt(),
                            (k and 0xFFFFF).toInt(),
                            en.value, r
                        )
                    )
                    iter.remove()
                }
            }
            for (k in current) if (!active.containsKey(k)) active[k] = r
        }
        return out
    }

    private fun lonAt(cov: CoverageResult, c: Int) =
        cov.west + (cov.east - cov.west) * c / cov.size

    private fun latAt(cov: CoverageResult, r: Int) =
        cov.north - (cov.north - cov.south) * r / cov.size

    private fun kml(cov: CoverageResult?, sites: List<Site>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>RF Planner</name>\n")
        // KML colours are aabbggrr
        sb.append("<Style id=\"c4\"><PolyStyle><color>9953c800</color><outline>0</outline></PolyStyle></Style>\n")
        sb.append("<Style id=\"c3\"><PolyStyle><color>9900d6ff</color><outline>0</outline></PolyStyle></Style>\n")
        sb.append("<Style id=\"c2\"><PolyStyle><color>990000d5</color><outline>0</outline></PolyStyle></Style>\n")
        if (cov != null) {
            val rs = rects(cov)
            sb.append("<Folder><name>Coverage</name>\n")
            for (cl in intArrayOf(4, 3, 2)) {
                val list = rs.filter { it.cls == cl }
                if (list.isEmpty()) continue
                sb.append("<Placemark><name>${classNames[cl]}</name><styleUrl>#c$cl</styleUrl><MultiGeometry>")
                for (r in list) {
                    val w = n5(lonAt(cov, r.c0))
                    val e = n5(lonAt(cov, r.c1))
                    val nn = n5(latAt(cov, r.r0))
                    val s = n5(latAt(cov, r.r1))
                    sb.append("<Polygon><outerBoundaryIs><LinearRing><coordinates>")
                    sb.append("$w,$s,0 $e,$s,0 $e,$nn,0 $w,$nn,0 $w,$s,0")
                    sb.append("</coordinates></LinearRing></outerBoundaryIs></Polygon>")
                }
                sb.append("</MultiGeometry></Placemark>\n")
            }
            sb.append("</Folder>\n")
        }
        sites.forEach { s ->
            val desc = "${s.type.label} | h=${s.heightM} m | P=${s.powerW} W | " +
                "G=${s.gainDbi} dBi | L=${s.lossDb} dB"
            sb.append("<Placemark><name>${esc(s.name)}</name>")
            sb.append("<description>${esc(desc)}</description>")
            sb.append("<Point><coordinates>${n6(s.lon)},${n6(s.lat)},0</coordinates></Point>")
            sb.append("</Placemark>\n")
        }
        sb.append("</Document></kml>")
        return sb.toString()
    }

    /** KMZ with the coverage polygons (when given) and all saved points. */
    fun kmz(out: OutputStream, cov: CoverageResult?, sites: List<Site>) {
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("doc.kml"))
            z.write(kml(cov, sites).toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
    }

    fun geoJson(out: OutputStream, cov: CoverageResult?, sites: List<Site>) {
        val sb = StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[")
        var first = true
        fun sep() {
            if (!first) sb.append(',')
            first = false
        }
        if (cov != null) {
            val rs = rects(cov)
            for (cl in intArrayOf(4, 3, 2)) {
                val list = rs.filter { it.cls == cl }
                if (list.isEmpty()) continue
                sep()
                sb.append("{\"type\":\"Feature\",\"properties\":{\"class\":\"${classIds[cl]}\",")
                sb.append("\"label\":\"${classNames[cl]}\"},")
                sb.append("\"geometry\":{\"type\":\"MultiPolygon\",\"coordinates\":[")
                list.forEachIndexed { idx, r ->
                    if (idx > 0) sb.append(',')
                    val w = n5(lonAt(cov, r.c0))
                    val e = n5(lonAt(cov, r.c1))
                    val nn = n5(latAt(cov, r.r0))
                    val s = n5(latAt(cov, r.r1))
                    sb.append("[[[$w,$s],[$e,$s],[$e,$nn],[$w,$nn],[$w,$s]]]")
                }
                sb.append("]}}")
            }
        }
        sites.forEach { s ->
            sep()
            val props = JSONObject().put("name", s.name).put("type", s.type.label)
                .put("height_m", s.heightM).put("power_w", s.powerW)
                .put("gain_dbi", s.gainDbi).put("loss_db", s.lossDb)
            sb.append("{\"type\":\"Feature\",\"properties\":").append(props.toString())
            sb.append(",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
            sb.append(n6(s.lon)).append(',').append(n6(s.lat)).append("]}}")
        }
        sb.append("]}")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** Uncompressed RGBA GeoTIFF in WGS84 (EPSG:4326). */
    fun geoTiff(out: OutputStream, cov: CoverageResult) {
        val w = cov.size
        val h = cov.size
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            val c = cov.argb[i]
            rgba[4 * i] = ((c shr 16) and 255).toByte()
            rgba[4 * i + 1] = ((c shr 8) and 255).toByte()
            rgba[4 * i + 2] = (c and 255).toByte()
            rgba[4 * i + 3] = ((c ushr 24) and 255).toByte()
        }
        val entries = 14
        val imgOff = 8
        val bpsOff = imgOff + rgba.size
        val scaleOff = bpsOff + 8
        val tieOff = scaleOff + 24
        val keyOff = tieOff + 48
        val ifdOff = keyOff + 32
        val total = ifdOff + 2 + entries * 12 + 4

        val bb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        bb.put('I'.code.toByte()).put('I'.code.toByte())
        bb.putShort(42)
        bb.putInt(ifdOff)
        bb.put(rgba)
        for (i in 0 until 4) bb.putShort(8) // bits per sample
        val px = (cov.east - cov.west) / w
        val py = (cov.north - cov.south) / h
        bb.putDouble(px).putDouble(py).putDouble(0.0)
        bb.putDouble(0.0).putDouble(0.0).putDouble(0.0)
        bb.putDouble(cov.west).putDouble(cov.north).putDouble(0.0)
        // GeoKeyDirectory: geographic CRS, pixel-is-area, EPSG:4326
        val keys = shortArrayOf(
            1, 1, 0, 3,
            1024, 0, 1, 2,
            1025, 0, 1, 1,
            2048, 0, 1, 4326
        )
        keys.forEach { bb.putShort(it) }

        bb.putShort(entries.toShort())
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            bb.putShort(tag.toShort()).putShort(type.toShort()).putInt(count).putInt(value)
        }
        entry(256, 4, 1, w)
        entry(257, 4, 1, h)
        entry(258, 3, 4, bpsOff)
        entry(259, 3, 1, 1)
        entry(262, 3, 1, 2)
        entry(273, 4, 1, imgOff)
        entry(277, 3, 1, 4)
        entry(278, 4, 1, h)
        entry(279, 4, 1, rgba.size)
        entry(284, 3, 1, 1)
        entry(338, 3, 1, 2)
        entry(33550, 12, 3, scaleOff)
        entry(33922, 12, 6, tieOff)
        entry(34735, 3, 16, keyOff)
        bb.putInt(0)
        out.write(bb.array())
    }
}
