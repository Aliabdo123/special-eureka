package com.example.rfplanner

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Converts a basic GeoTIFF elevation model into 1-degree HGT tiles (3 arc-second grid).
 * Supported: uncompressed, stripped, one band of 16-bit or 32-bit values, in degrees (EPSG:4326).
 */
object TiffDem {
    private const val OUT = SrtmStore.N3
    private const val VOID: Short = -32768

    /** Returns the number of tiles written; throws an Exception with a readable reason otherwise. */
    fun convert(file: File, store: SrtmStore): Int {
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(8)
            raf.readFully(head)
            val order = when {
                head[0] == 'I'.code.toByte() && head[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
                head[0] == 'M'.code.toByte() && head[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
                else -> throw Exception("ليس ملف TIFF صالحاً")
            }
            val hb = ByteBuffer.wrap(head).order(order)
            if (hb.getShort(2).toInt() != 42) throw Exception("BigTIFF غير مدعوم")
            raf.seek(hb.getInt(4).toLong() and 0xFFFFFFFFL)

            val cntBytes = ByteArray(2)
            raf.readFully(cntBytes)
            val n = ByteBuffer.wrap(cntBytes).order(order).short.toInt() and 0xFFFF
            val entBytes = ByteArray(n * 12)
            raf.readFully(entBytes)
            val e = ByteBuffer.wrap(entBytes).order(order)

            val tags = HashMap<Int, DoubleArray>()
            for (i in 0 until n) {
                val tag = e.short.toInt() and 0xFFFF
                val type = e.short.toInt() and 0xFFFF
                val count = e.int
                val vf = ByteArray(4)
                e.get(vf)
                val size = when (type) {
                    3 -> 2
                    4 -> 4
                    12 -> 8
                    else -> 0
                }
                if (size == 0 || count <= 0) continue
                val total = size.toLong() * count
                val raw: ByteBuffer = if (total <= 4) {
                    ByteBuffer.wrap(vf)
                } else {
                    val b = ByteArray(total.toInt())
                    raf.seek(ByteBuffer.wrap(vf).order(order).int.toLong() and 0xFFFFFFFFL)
                    raf.readFully(b)
                    ByteBuffer.wrap(b)
                }
                raw.order(order)
                tags[tag] = DoubleArray(count) {
                    when (type) {
                        3 -> (raw.short.toInt() and 0xFFFF).toDouble()
                        4 -> (raw.int.toLong() and 0xFFFFFFFFL).toDouble()
                        else -> raw.double
                    }
                }
            }

            val width = tags[256]?.get(0)?.toInt() ?: throw Exception("بيانات TIFF ناقصة")
            val height = tags[257]?.get(0)?.toInt() ?: throw Exception("بيانات TIFF ناقصة")
            val bps = tags[258]?.get(0)?.toInt() ?: 8
            val comp = tags[259]?.get(0)?.toInt() ?: 1
            val spp = tags[277]?.get(0)?.toInt() ?: 1
            val rps = tags[278]?.get(0)?.toInt() ?: height
            val sampleFormat = tags[339]?.get(0)?.toInt() ?: 1
            val offsets = tags[273]
            val scale = tags[33550]
            val tie = tags[33922]

            if (tags.containsKey(322)) {
                throw Exception("TIFF مقسّم إلى بلاطات (Tiled) غير مدعوم. صدّره بدون ضغط أو استخدم HGT")
            }
            if (comp != 1) throw Exception("TIFF مضغوط غير مدعوم. صدّره بدون ضغط أو استخدم HGT")
            if (spp != 1 || (bps != 16 && bps != 32) || offsets == null) {
                throw Exception("نوع البيانات غير مدعوم (المطلوب ارتفاع بقناة واحدة 16 أو 32 بت)")
            }
            if (scale == null || tie == null || scale.size < 2 || tie.size < 6) {
                throw Exception("الملف بلا إسناد جغرافي (ليس GeoTIFF)")
            }
            val dx = scale[0]
            val dy = scale[1]
            if (dx <= 0 || dy <= 0 || dx > 1.0) {
                throw Exception("الإحداثيات ليست بالدرجات. أعد تصديره بنظام WGS84 (EPSG:4326)")
            }
            val west = tie[3] - tie[0] * dx
            val north = tie[4] + tie[1] * dy
            val east = west + width * dx
            val south = north - height * dy
            if (north > 90.5 || south < -90.5 || west < -180.5 || east > 180.5) {
                throw Exception("نطاق الإحداثيات غير منطقي")
            }

            val bytesPerSample = bps / 8
            val rowBuf = ByteArray(width * bytesPerSample)
            val rowVals = FloatArray(width)
            var cachedRow = -1
            fun readRow(r: Int) {
                if (r == cachedRow) return
                val strip = r / rps
                val off = offsets[strip].toLong() + (r % rps).toLong() * rowBuf.size
                raf.seek(off)
                raf.readFully(rowBuf)
                val bb = ByteBuffer.wrap(rowBuf).order(order)
                for (c in 0 until width) {
                    rowVals[c] = when {
                        bps == 16 -> bb.short.toFloat()
                        sampleFormat == 3 -> bb.float
                        else -> bb.int.toFloat()
                    }
                }
                cachedRow = r
            }

            val lonMin = floor(west).toInt()
            val lonMax = floor(east - 1e-9).toInt()
            val latMin = floor(south).toInt()
            val latMax = floor(north - 1e-9).toInt()
            if ((lonMax - lonMin + 1).toLong() * (latMax - latMin + 1) > 400) {
                throw Exception("المنطقة كبيرة جداً (أكثر من 400 مربع). قسّمها إلى ملفات أصغر")
            }

            var written = 0
            val out = ShortArray(OUT * OUT)
            for (latI in latMin..latMax) {
                for (lonI in lonMin..lonMax) {
                    java.util.Arrays.fill(out, VOID)
                    val k = SrtmStore.key(latI, lonI)
                    val existing = store.tileFile(k)
                    if (existing.exists()) {
                        if (existing.length() == OUT.toLong() * OUT * 2) {
                            ByteBuffer.wrap(existing.readBytes()).order(ByteOrder.BIG_ENDIAN)
                                .asShortBuffer().get(out)
                        } else {
                            continue // a finer tile is already imported: keep it
                        }
                    }
                    var valid = 0
                    cachedRow = -1
                    for (i in 0 until OUT) {
                        val lat = latI + 1 - i / (OUT - 1.0)
                        val r = floor((north - lat) / dy).toInt()
                        if (r < 0 || r >= height) continue
                        readRow(r)
                        for (j in 0 until OUT) {
                            val lon = lonI + j / (OUT - 1.0)
                            val c = floor((lon - west) / dx).toInt()
                            if (c < 0 || c >= width) continue
                            val v = rowVals[c]
                            if (v > -9000f && v < 9000f) {
                                out[i * OUT + j] = v.roundToInt().toShort()
                                valid++
                            }
                        }
                    }
                    if (valid > 0) {
                        val bb = ByteBuffer.allocate(out.size * 2).order(ByteOrder.BIG_ENDIAN)
                        bb.asShortBuffer().put(out)
                        val tmp = File(store.dir, "$k.tmp")
                        tmp.writeBytes(bb.array())
                        if (store.commit(tmp, k)) written++
                    }
                }
            }
            return written
        }
    }
}
