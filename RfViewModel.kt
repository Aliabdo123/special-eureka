package com.example.rfplanner

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Parses numbers typed with Arabic-Indic digits or a decimal comma. */
fun String.num(): Double? {
    val sb = StringBuilder()
    for (c in trim()) {
        sb.append(
            when (c) {
                in '٠'..'٩' -> '0' + (c - '٠')
                in '۰'..'۹' -> '0' + (c - '۰')
                ',', '٫' -> '.'
                '−' -> '-'
                else -> c
            }
        )
    }
    return sb.toString().toDoubleOrNull()
}

class Inputs {
    var freq by mutableStateOf("450")
    var power by mutableStateOf("5")
    var gTx by mutableStateOf("2")
    var gRx by mutableStateOf("2")
    var lTx by mutableStateOf("1")
    var lRx by mutableStateOf("1")
    var hTx by mutableStateOf("10")
    var hRx by mutableStateOf("2")
    var sens by mutableStateOf("-110")
    var dist by mutableStateOf("5")
    var envIdx by mutableStateOf(1)
}

/** A spot the user tapped on the map. */
data class Pick(val lat: Double, val lon: Double)

class RfViewModel(app: Application) : AndroidViewModel(app) {
    val inputs = Inputs()
    val store = SrtmStore(app)
    private val repo = SiteRepo(app)
    private val mapFile = File(app.filesDir, "maps/map.mbtiles")

    val sites = mutableStateListOf<Site>()
    var txId by mutableStateOf<Long?>(null)
    var rxId by mutableStateOf<Long?>(null)
    var selectedId by mutableStateOf<Long?>(null)
    var pick by mutableStateOf<Pick?>(null)

    var tiles by mutableStateOf(store.listTiles())

    // Map view state (normalised Mercator centre + continuous zoom)
    var mb by mutableStateOf<MbTiles?>(null)
    var mapCx by mutableStateOf(0.5)
    var mapCy by mutableStateOf(0.5)
    var mapZoom by mutableStateOf(2f)

    // Layers
    var showBase by mutableStateOf(true)
    var showRelief by mutableStateOf(true)
    var showCoverage by mutableStateOf(true)

    var coverage by mutableStateOf<CoverageResult?>(null)
    var covRadius by mutableStateOf("100")
    var covQuality by mutableStateOf(1)
    private var coverageSiteId: Long? = null

    var los by mutableStateOf<LosResult?>(null)

    var busy by mutableStateOf(false)
    var progress by mutableStateOf(0f)
    var message by mutableStateOf<String?>(null)

    init {
        sites.addAll(repo.load())
        loadMap()
        sites.firstOrNull()?.let { centerOn(it) }
    }

    // ---------- sites ----------

    fun siteById(id: Long?): Site? = sites.firstOrNull { it.id == id }

    fun newId(): Long = System.currentTimeMillis()

    fun centerOn(s: Site, zoom: Float? = null) {
        mapCx = Mercator.x(s.lon)
        mapCy = Mercator.y(s.lat)
        if (zoom != null) mapZoom = zoom
    }

    fun upsert(s: Site) {
        val i = sites.indexOfFirst { it.id == s.id }
        if (i >= 0) sites[i] = s else sites.add(s)
        afterSiteChange(s.id)
    }

    fun delete(id: Long) {
        sites.removeAll { it.id == id }
        if (txId == id) txId = null
        if (rxId == id) rxId = null
        if (selectedId == id) selectedId = null
        afterSiteChange(id)
    }

    private fun afterSiteChange(id: Long) {
        los = null
        if (coverageSiteId == id) coverage = null
        val snapshot = sites.toList()
        viewModelScope.launch(Dispatchers.IO) { repo.save(snapshot) }
    }

    // ---------- offline data ----------

    private fun loadMap() {
        if (!mapFile.exists()) {
            mb = null
            return
        }
        val m = try {
            MbTiles(mapFile.path)
        } catch (e: Exception) {
            null
        }
        mb = m
        if (m != null) {
            m.bounds?.let { b ->
                mapCx = Mercator.x((b[0] + b[2]) / 2)
                mapCy = Mercator.y((b[1] + b[3]) / 2)
            }
            mapZoom = ((m.minZoom + m.maxZoom) / 2).toFloat()
        }
    }

    /** Imports any mix of files: .hgt (many at once), .zip, .mbtiles, .tif (basic GeoTIFF). */
    fun importAny(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy = true
        message = "جارٍ الاستيراد…"
        viewModelScope.launch {
            val rep = withContext(Dispatchers.IO) {
                Importer.run(getApplication<Application>(), store, mapFile, uris) {
                    val old = mb
                    mb = null
                    old?.close()
                }
            }
            tiles = store.listTiles()
            if (rep.map) loadMap()
            busy = false
            val parts = ArrayList<String>()
            val tilesDone = rep.hgt + rep.converted
            if (tilesDone > 0) parts.add("ارتفاعات: $tilesDone مربع")
            if (rep.map) {
                parts.add(if (mb != null) "تم تحميل الخريطة الأساسية" else "ملف الخريطة غير صالح")
            }
            if (rep.failed.isNotEmpty()) parts.add("تعذّر: " + rep.failed.joinToString("؛ "))
            message = if (parts.isEmpty()) "لم يُستورد شيء." else parts.joinToString(" • ")
        }
    }

    // ---------- analysis ----------

    fun runLos() {
        val tx = siteById(txId)
        val rx = siteById(rxId)
        if (tx == null || rx == null) {
            message = "اختر المرسل والمستقبل أولاً."
            return
        }
        if (tx.id == rx.id) {
            message = "اختر نقطتين مختلفتين."
            return
        }
        val f = inputs.freq.num()
        val s = inputs.sens.num()
        if (f == null || f !in 70.0..7000.0 || s == null) {
            message = "تحقق من التردد (70–7000 MHz) والحساسية."
            return
        }
        message = null
        val env = Env.values()[inputs.envIdx]
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { Los.analyze(store, tx, rx, f, s, env) }
            los = r
            if (r == null) {
                message = "لا توجد بيانات ارتفاعات لإحدى النقطتين. الملفات المطلوبة: " +
                    "${SrtmStore.keyFor(tx.lat, tx.lon)}، ${SrtmStore.keyFor(rx.lat, rx.lon)}"
            }
        }
    }

    fun runCoverage() {
        val tx = siteById(txId)
        if (tx == null) {
            message = "اختر نقطة الإرسال أولاً."
            return
        }
        val i = inputs
        val f = i.freq.num()
        val s = i.sens.num()
        val gr = i.gRx.num()
        val lr = i.lRx.num()
        val hr = i.hRx.num()
        val r = covRadius.num()
        if (f == null || f !in 70.0..7000.0 || s == null || gr == null || lr == null ||
            hr == null || r == null || r !in 1.0..300.0
        ) {
            message = "تحقق من القيم: التردد 70–7000 MHz، نصف القطر 1–300 km."
            return
        }
        val p = CoverageParams(
            tx.lat, tx.lon, r, f, tx.powerW, tx.gainDbi, gr, tx.lossDb, lr,
            tx.heightM, hr, s, Env.values()[i.envIdx]
        )
        val missing = store.missingTiles(tx.lat, tx.lon, r)
        val size = when (covQuality) {
            0 -> 120
            1 -> 200
            else -> 300
        }
        busy = true
        progress = 0f
        message = null
        viewModelScope.launch {
            val res = try {
                Coverage.compute(store, p, size) { progress = it }
            } catch (e: Exception) {
                null
            }
            coverage = res
            coverageSiteId = tx.id
            busy = false
            if (res != null) showCoverage = true
            message = when {
                res == null ->
                    "لا توجد بيانات ارتفاعات لموقع الإرسال. الملف المطلوب: ${SrtmStore.keyFor(tx.lat, tx.lon)}"
                missing.isNotEmpty() ->
                    "ملفات ارتفاعات ناقصة (تظهر مناطقها رمادية): ${missing.joinToString(", ")}"
                else -> null
            }
        }
    }

    // ---------- export ----------

    private fun export(uri: Uri, ok: String, block: (java.io.OutputStream) -> Unit) {
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?.use { block(it) }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            message = if (done) ok else "فشل الحفظ."
        }
    }

    fun exportKmz(uri: Uri, withCoverage: Boolean) {
        val cov = if (withCoverage) coverage else null
        val list = sites.toList()
        export(uri, "تم حفظ ملف KMZ.") { Export.kmz(it, cov, list) }
    }

    fun exportGeoJson(uri: Uri) {
        val cov = coverage ?: return
        val list = sites.toList()
        export(uri, "تم حفظ ملف GeoJSON.") { Export.geoJson(it, cov, list) }
    }

    fun exportGeoTiff(uri: Uri) {
        val cov = coverage ?: return
        export(uri, "تم حفظ ملف GeoTIFF.") { Export.geoTiff(it, cov) }
    }
}
