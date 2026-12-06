package com.thanhle.bandoviet

import org.json.JSONObject

data class Step(
    val lat: Double, val lon: Double,      // vị trí điểm rẽ
    val text: String,                      // câu hướng dẫn tiếng Việt
    var warnedFar: Boolean = false,
    var warnedNear: Boolean = false
)

data class Route(
    val coords: List<DoubleArray>,         // [lon, lat]
    val steps: MutableList<Step>,
    val distance: Double,                  // m
    val duration: Double                   // giây
)

/** Tìm đường qua máy chủ OSRM công khai (cần mạng). */
object Router {
    fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route {
        val url = "https://router.project-osrm.org/route/v1/driving/" +
                "$fromLon,$fromLat;$toLon,$toLat?overview=full&geometries=geojson&steps=true"
        val root = JSONObject(Http.get(url))
        if (root.optString("code") != "Ok") throw RuntimeException(root.optString("message", "Không tìm được đường"))
        val r = root.getJSONArray("routes").getJSONObject(0)
        val geo = r.getJSONObject("geometry").getJSONArray("coordinates")
        val coords = ArrayList<DoubleArray>(geo.length())
        for (i in 0 until geo.length()) {
            val p = geo.getJSONArray(i); coords.add(doubleArrayOf(p.getDouble(0), p.getDouble(1)))
        }
        val steps = ArrayList<Step>()
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val st = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until st.length()) {
                val s = st.getJSONObject(i)
                val m = s.getJSONObject("maneuver")
                val loc = m.getJSONArray("location")
                val type = m.optString("type")
                if (type == "depart") continue
                steps.add(Step(loc.getDouble(1), loc.getDouble(0), instruction(m, s.optString("name"))))
            }
        }
        return Route(coords, steps, r.getDouble("distance"), r.getDouble("duration"))
    }

    private fun dir(mod: String): String = when (mod) {
        "left" -> "rẽ trái"
        "right" -> "rẽ phải"
        "slight left" -> "chếch sang trái"
        "slight right" -> "chếch sang phải"
        "sharp left" -> "rẽ gấp sang trái"
        "sharp right" -> "rẽ gấp sang phải"
        "uturn" -> "quay đầu"
        "straight" -> "đi thẳng"
        else -> "đi tiếp"
    }

    fun instruction(m: JSONObject, name: String): String {
        val type = m.optString("type")
        val mod = m.optString("modifier")
        val road = if (name.isNotBlank()) " vào $name" else ""
        return when (type) {
            "arrive" -> "Đã đến nơi"
            "roundabout", "rotary" -> {
                val exit = m.optInt("exit", 0)
                if (exit > 0) "Vào vòng xuyến, đi lối ra thứ $exit$road" else "Vào vòng xuyến$road"
            }
            "exit roundabout", "exit rotary" -> "Ra khỏi vòng xuyến$road"
            "on ramp" -> "Đi vào đường dẫn$road"
            "off ramp" -> "${dir(mod).replaceFirstChar { it.uppercase() }} để ra khỏi đường$road"
            "fork" -> if (mod.contains("left")) "Đi nhánh trái$road" else "Đi nhánh phải$road"
            "merge" -> "Nhập làn$road"
            "end of road" -> "Hết đường, ${dir(mod)}$road"
            "continue", "new name" -> if (mod == "straight" || mod.isEmpty()) "Đi thẳng$road" else dir(mod).replaceFirstChar { it.uppercase() } + road
            else -> dir(mod).replaceFirstChar { it.uppercase() } + road
        }
    }
}

data class Place(val name: String, val lat: Double, val lon: Double)

/** Tìm địa điểm qua Nominatim (OpenStreetMap), giới hạn trong Việt Nam. */
object Search {
    fun search(q: String, nearLat: Double?, nearLon: Double?): List<Place> {
        val enc = java.net.URLEncoder.encode(q, "UTF-8")
        var url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=12&countrycodes=vn&accept-language=vi&q=$enc"
        if (nearLat != null && nearLon != null) {
            url += "&viewbox=${nearLon - 1},${nearLat + 1},${nearLon + 1},${nearLat - 1}"
        }
        val arr = org.json.JSONArray(Http.get(url))
        val out = ArrayList<Place>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Place(o.optString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble()))
        }
        return out
    }
}
