package com.example.rfplanner

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

class ImportReport {
    var hgt = 0
    var converted = 0
    var map = false
    val failed = ArrayList<String>()
}

/** Imports any mix of picked files: .hgt, .zip (with hgt / tif / mbtiles inside), .mbtiles, .tif. */
object Importer {

    private class NoClose(s: InputStream) : FilterInputStream(s) {
        override fun close() {}
    }

    fun run(
        app: Application,
        store: SrtmStore,
        mapFile: File,
        uris: List<Uri>,
        beforeMapWrite: () -> Unit
    ): ImportReport {
        val rep = ImportReport()
        val cr = app.contentResolver
        for (uri in uris) {
            val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "ملف"
            try {
                val ins = cr.openInputStream(uri) ?: throw Exception("تعذّر فتح الملف")
                ins.use { handle(app, store, mapFile, name, it, rep, beforeMapWrite, false) }
            } catch (e: Exception) {
                rep.failed.add("$name: ${e.message ?: "خطأ"}")
            }
        }
        store.reset()
        return rep
    }

    private fun handle(
        app: Application,
        store: SrtmStore,
        mapFile: File,
        name: String,
        input: InputStream,
        rep: ImportReport,
        before: () -> Unit,
        inZip: Boolean
    ) {
        val lower = name.lowercase()
        when {
            lower.endsWith(".zip") -> {
                ZipInputStream(input).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        if (!e.isDirectory) {
                            val entryName = e.name.substringAfterLast('/')
                            try {
                                handle(app, store, mapFile, entryName, NoClose(z), rep, before, true)
                            } catch (ex: Exception) {
                                rep.failed.add("$entryName: ${ex.message ?: "خطأ"}")
                            }
                        }
                        e = z.nextEntry
                    }
                }
            }

            lower.endsWith(".hgt") -> {
                if (store.saveHgt(name, input)) rep.hgt++
                else throw Exception("اسم الملف أو حجمه غير صالح (المتوقع مثل N15E044.hgt)")
            }

            lower.endsWith(".mbtiles") -> {
                before()
                mapFile.parentFile?.mkdirs()
                mapFile.outputStream().use { input.copyTo(it) }
                rep.map = true
            }

            lower.endsWith(".tif") || lower.endsWith(".tiff") -> {
                val tmp = File(app.cacheDir, "import.tif")
                tmp.outputStream().use { input.copyTo(it) }
                try {
                    val n = TiffDem.convert(tmp, store)
                    if (n == 0) throw Exception("لا توجد قيم ارتفاع صالحة في الملف")
                    rep.converted += n
                } finally {
                    tmp.delete()
                }
            }

            else -> if (!inZip) throw Exception("صيغة غير مدعومة (المدعوم: HGT, ZIP, MBTiles, GeoTIFF)")
        }
    }
}
