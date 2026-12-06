package com.thanhle.bandoviet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class WPoint(
    val id: String,
    val type: String,      // camera | csgt | curve | rail | hazard | saved
    val lat: Double,
    val lon: Double,
    val name: String,
    val maxspeed: Int = 0,
    val user: Boolean = false
)

object WTypes {
    val labels = linkedMapOf(
        "camera" to "Camera phạt nguội / bắn tốc độ",
        "csgt" to "Chốt CSGT",
        "curve" to "Cua nguy hiểm",
        "rail" to "Giao cắt đường sắt",
        "hazard" to "Đường xấu / nguy hiểm khác",
        "saved" to "Điểm đã lưu (kho, nhà...)"
    )
    val short = mapOf(
        "camera" to "CAM", "csgt" to "CSGT", "curve" to "CUA",
        "rail" to "ĐS", "hazard" to "!", "saved" to "★"
    )
    val colors = mapOf(
        "camera" to "#F85149", "csgt" to "#58A6FF", "curve" to "#D29922",
        "rail" to "#E3B341", "hazard" to "#DB6D28", "saved" to "#3FB950"
    )

    fun spoken(type: String): String = when (type) {
        "camera" -> "camera phạt nguội"
        "csgt" -> "chốt cảnh sát giao thông"
        "curve" -> "cua nguy hiểm"
        "rail" -> "giao cắt đường sắt"
        "hazard" -> "đoạn đường nguy hiểm"
        else -> "điểm cảnh báo"
    }
}

/** Kho điểm cảnh báo: dữ liệu OSM đóng gói sẵn + điểm anh tự thêm. */
class WarningStore(private val ctx: Context) {
    val osm = ArrayList<WPoint>()
    val mine = ArrayList<WPoint>()
    private val prefs = ctx.getSharedPreferences("warnings", Context.MODE_PRIVATE)

    fun load() {
        osm.clear(); mine.clear()
        try {
            val arr = JSONArray(ctx.assets.open("warnings.json").bufferedReader().use { it.readText() })
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                osm.add(WPoint("osm${o.optLong("id")}", o.getString("t"), o.getDouble("la"), o.getDouble("lo"),
                    o.optString("n"), o.optInt("v", 0)))
            }
        } catch (_: Exception) { }
        try {
            val arr = JSONArray(prefs.getString("mine", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                mine.add(WPoint(o.getString("id"), o.getString("t"), o.getDouble("la"), o.getDouble("lo"),
                    o.optString("n"), o.optInt("v", 0), true))
            }
        } catch (_: Exception) { }
    }

    private fun save() {
        val arr = JSONArray()
        for (p in mine) arr.put(JSONObject().put("id", p.id).put("t", p.type).put("la", p.lat)
            .put("lo", p.lon).put("n", p.name).put("v", p.maxspeed))
        prefs.edit().putString("mine", arr.toString()).apply()
    }

    fun add(type: String, lat: Double, lon: Double, name: String) {
        mine.add(WPoint("u" + System.currentTimeMillis(), type, lat, lon, name, 0, true)); save()
    }

    fun remove(id: String) { mine.removeAll { it.id == id }; save() }

    fun all(): List<WPoint> = osm + mine
}
