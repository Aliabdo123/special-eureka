package com.example.rfplanner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class SiteType(val label: String, val colorHex: Long) {
    TX("مرسل", 0xFFD32F2F),
    RX("مستقبل", 0xFF1976D2),
    REPEATER("مكرر", 0xFF7B1FA2),
    TOWER("برج", 0xFFF57C00),
    BASE("محطة قاعدة", 0xFF388E3C),
    TEST("نقطة اختبار", 0xFF455A64),
    OTHER("أخرى", 0xFF795548)
}

data class Site(
    val id: Long,
    val name: String,
    val type: SiteType,
    val lat: Double,
    val lon: Double,
    val heightM: Double = 10.0,
    val powerW: Double = 5.0,
    val gainDbi: Double = 2.0,
    val lossDb: Double = 1.0
)

/** Keeps the saved points in a small JSON file inside the app's private storage. */
class SiteRepo(context: Context) {
    private val file = File(context.filesDir, "sites.json")

    fun load(): List<Site> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Site(
                id = o.getLong("id"),
                name = o.getString("name"),
                type = runCatching { SiteType.valueOf(o.getString("type")) }
                    .getOrDefault(SiteType.OTHER),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
                heightM = o.optDouble("h", 10.0),
                powerW = o.optDouble("p", 5.0),
                gainDbi = o.optDouble("g", 2.0),
                lossDb = o.optDouble("l", 1.0)
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(sites: List<Site>) {
        val arr = JSONArray()
        sites.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("type", s.type.name)
                    .put("lat", s.lat).put("lon", s.lon)
                    .put("h", s.heightM).put("p", s.powerW)
                    .put("g", s.gainDbi).put("l", s.lossDb)
            )
        }
        file.writeText(arr.toString())
    }
}
