package com.thanhle.bandoviet

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as PF
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity(), LocationListener, TextToSpeech.OnInitListener {

    companion object {
        const val MAP_URL = "https://github.com/thanhlv1186-coder/ban-do-viet/releases/download/map-data/vietnam.pmtiles"
        const val REQ_LOC = 11
        val ROAD_LAYERS = arrayOf(
            "roads_highway", "roads_major", "roads_minor", "roads_link", "roads_other", "roads_minor_service",
            "roads_bridges_highway", "roads_bridges_major", "roads_bridges_minor", "roads_bridges_link",
            "roads_tunnels_highway", "roads_tunnels_major", "roads_tunnels_minor", "roads_tunnels_link"
        )
        const val C_BG = "#0D1117"
        const val C_PANEL = "#161B22"
        const val C_GREEN = "#2EA043"
    }

    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var store: WarningStore
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tone by lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }

    // UI
    private lateinit var speedText: TextView
    private lateinit var limitText: TextView
    private lateinit var navBanner: TextView
    private lateinit var warnBanner: TextView
    private lateinit var infoBar: TextView
    private lateinit var stopNavBtn: Button

    // Trạng thái
    private var lastLoc: Location? = null
    private var course = 0.0
    private var speedKmh = 0.0
    private var limit = 0
    private var limitIsEstimate = true
    private var lastLimitQuery = 0L
    private var lastOverBeep = 0L
    private var lastOverSpeak = 0L
    private var follow = true
    private val alerted = HashSet<String>()
    private var route: Route? = null
    private var stepIdx = 0
    private var offRouteCount = 0
    private var lastReroute = 0L
    private var dest: Place? = null
    private var downloadId = -1L

    private val mapFile get() = File(getExternalFilesDir(null), "vietnam.pmtiles")
    private val partFile get() = File(getExternalFilesDir(null), "vietnam.pmtiles.part")

    // ---------------------------------------------------------------- vòng đời
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor(C_BG)
        prefs = getSharedPreferences("app", Context.MODE_PRIVATE)
        store = WarningStore(this).also { it.load() }
        tts = TextToSpeech(this, this)

        mapView = MapView(this)
        mapView.onCreate(savedInstanceState)
        setContentView(buildUi())
        copyAssetsIfNeeded()
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            val lat = prefs.getFloat("camLat", 21.03f).toDouble()
            val lon = prefs.getFloat("camLon", 105.85f).toDouble()
            val z = prefs.getFloat("camZ", 6f).toDouble()
            m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(z).build()
            m.addOnMapLongClickListener { onLongPress(it); true }
            m.addOnMapClickListener { onMapClick(it) }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    follow = false
                    m.locationComponent.takeIf { it.isLocationComponentActivated }?.cameraMode = CameraMode.NONE
                }
            }
            loadStyle()
        }
        if (!mapFile.exists()) ui.postDelayed({ askDownload() }, 1200)
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume(); startGps() }
    override fun onPause() {
        super.onPause(); mapView.onPause()
        map?.cameraPosition?.let {
            prefs.edit().putFloat("camLat", it.target!!.latitude.toFloat())
                .putFloat("camLon", it.target!!.longitude.toFloat())
                .putFloat("camZ", it.zoom.toFloat()).apply()
        }
    }
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState) }
    override fun onDestroy() {
        super.onDestroy()
        (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(this)
        tts?.shutdown()
        mapView.onDestroy()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val r = tts?.setLanguage(Locale("vi", "VN"))
            ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    private fun speak(s: String) {
        if (!prefs.getBoolean("voice", true)) return
        if (ttsReady) tts?.speak(s, TextToSpeech.QUEUE_ADD, null, "u" + System.nanoTime())
        else tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
    }

    // ---------------------------------------------------------------- giao diện
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun roundBg(color: String, radius: Int, stroke: String? = null, sw: Int = 0) = GradientDrawable().apply {
        setColor(Color.parseColor(color)); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(sw), Color.parseColor(stroke))
    }

    private fun barButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 13f; isAllCaps = false
        background = roundBg(C_PANEL, 12, "#30363D", 1)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
    }

    private fun buildUi(): View {
        val root = FrameLayout(this)
        root.addView(mapView)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), 0)
        }
        infoBar = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundBg("#1F6FEB", 10); visibility = View.GONE
            setOnClickListener { askDownload() }
        }
        navBanner = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(12), dp(14), dp(12)); background = roundBg("#0B5D1E", 12)
            visibility = View.GONE
        }
        warnBanner = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(10), dp(14), dp(10)); background = roundBg("#B62324", 12)
            visibility = View.GONE
        }
        for (v in listOf(infoBar, navBanner, warnBanner)) {
            top.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Đồng hồ tốc độ + biển giới hạn
        val speedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        }
        speedText = TextView(this).apply {
            gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 30f; typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.parseColor(C_PANEL))
                setStroke(dp(3), Color.parseColor("#30363D"))
            }
            text = "0"
        }
        val unit = TextView(this).apply { text = "km/h"; setTextColor(Color.parseColor("#8B949E")); textSize = 11f }
        limitText = TextView(this).apply {
            gravity = Gravity.CENTER; setTextColor(Color.BLACK); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(5), Color.parseColor("#D1242F"))
            }
            setOnClickListener { showSettings() }
        }
        speedBox.addView(speedText, LinearLayout.LayoutParams(dp(84), dp(84)))
        speedBox.addView(unit)
        speedBox.addView(limitText, LinearLayout.LayoutParams(dp(56), dp(56)).apply { topMargin = dp(6) })
        root.addView(speedBox, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(12); bottomMargin = dp(80)
        })

        val recenter = Button(this).apply {
            text = "◎"; textSize = 22f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(C_PANEL)) }
            setOnClickListener { recenter() }
        }
        root.addView(recenter, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(12); bottomMargin = dp(84)
        })

        themeBtn = Button(this).apply {
            text = if (isStreet()) "🌙" else "☀"; textSize = 20f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(C_PANEL)) }
            setOnClickListener { toggleTheme() }
        }
        root.addView(themeBtn, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(12); bottomMargin = dp(150)
        })

        stopNavBtn = Button(this).apply {
            text = "Dừng dẫn đường"; setTextColor(Color.WHITE); isAllCaps = false
            background = roundBg("#B62324", 12); visibility = View.GONE
            setOnClickListener { stopNav() }
        }
        root.addView(stopNavBtn, FrameLayout.LayoutParams(-2, dp(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(84)
        })

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(8), dp(6), dp(10))
            setBackgroundColor(Color.parseColor("#E60D1117"))
            addView(barButton("🔍 Tìm") { showSearch() })
            addView(barButton("📷 Camera") { showCameras() })
            addView(barButton("⚠ Cảnh báo") { showWarningsMenu() })
            addView(barButton("⚙ Cài đặt") { showSettings() })
        }
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        updateLimitView()
        return root
    }

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- bản đồ
    private fun copyAssetsIfNeeded() {
        @Suppress("DEPRECATION")
        val ver = packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
        val dir = File(filesDir, "mapassets")
        if (prefs.getLong("assetsVer", -1) == ver && dir.exists()) return
        dir.deleteRecursively()
        fun copy(path: String, out: File) {
            val list = assets.list(path) ?: emptyArray()
            if (list.isEmpty()) {
                out.parentFile?.mkdirs()
                assets.open(path).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            } else {
                out.mkdirs()
                for (n in list) copy("$path/$n", File(out, n))
            }
        }
        copy("mapassets", dir)
        prefs.edit().putLong("assetsVer", ver).apply()
    }

    private var themeBtn: Button? = null
    /** Kiểu bản đồ: "street" = đường phố (sáng, kiểu OpenStreetMap), "dark" = nền tối ban đêm */
    private fun isStreet() = prefs.getString("mapTheme", "street") != "dark"
    private fun toggleTheme() {
        prefs.edit().putString("mapTheme", if (isStreet()) "dark" else "street").apply()
        loadStyle()
        toast(if (isStreet()) "Bản đồ đường phố" else "Bản đồ tối")
    }

    private fun loadStyle() {
        val m = map ?: return
        val dir = File(filesDir, "mapassets").absolutePath
        val tiles = if (mapFile.exists()) "pmtiles://file://" + mapFile.absolutePath else "pmtiles://$MAP_URL"
        infoBar.visibility = if (mapFile.exists()) View.GONE else View.VISIBLE
        if (!mapFile.exists()) infoBar.text = "Chưa có bản đồ offline (đang xem online). Chạm để tải về máy."
        val street = isStreet()
        val json = assets.open(if (street) "style_light.json" else "style.json").bufferedReader().use { it.readText() }
            .replace("PMTILES_URL", tiles)
            .replace("GLYPHS_URL", "file://$dir/fonts/{fontstack}/{range}.pbf")
            .replace("SPRITE_URL", "file://$dir/sprites/" + if (street) "light" else "dark")
        themeBtn?.text = if (street) "🌙" else "☀"
        m.setStyle(Style.Builder().fromJson(json)) { s ->
            style = s
            addOverlayLayers(s)
            enableLocation()
            refreshWarnings()
            route?.let { drawRoute(it) }
        }
    }

    private fun addOverlayLayers(s: Style) {
        s.addSource(GeoJsonSource("route-src"))
        s.addSource(GeoJsonSource("warn-src"))
        s.addSource(GeoJsonSource("dest-src"))
        val routeCasing = LineLayer("route-casing", "route-src").withProperties(
            PF.lineColor("#0B3D91"), PF.lineWidth(10f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND))
        val routeLine = LineLayer("route-line", "route-src").withProperties(
            PF.lineColor("#58A6FF"), PF.lineWidth(6f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND))
        try {
            s.addLayerBelow(routeCasing, "roads_labels_minor"); s.addLayerAbove(routeLine, "route-casing")
        } catch (e: Exception) { s.addLayer(routeCasing); s.addLayer(routeLine) }

        val circles = CircleLayer("warn-circles", "warn-src").withProperties(
            PF.circleColor(Expression.get("c")), PF.circleRadius(9f),
            PF.circleStrokeColor("#0D1117"), PF.circleStrokeWidth(2f))
        circles.minZoom = 10f
        val labels = SymbolLayer("warn-labels", "warn-src").withProperties(
            PF.textField(Expression.get("s")), PF.textFont(arrayOf("NotoSans-Medium")), PF.textSize(11f),
            PF.textColor("#FFFFFF"), PF.textHaloColor("#0D1117"), PF.textHaloWidth(1.5f),
            PF.textOffset(arrayOf(0f, 1.4f)), PF.textAllowOverlap(false))
        labels.minZoom = 12f
        s.addLayer(circles); s.addLayer(labels)
        if (!prefs.getBoolean("showWarn", true)) {
            circles.setProperties(PF.visibility(Property.NONE)); labels.setProperties(PF.visibility(Property.NONE))
        }
        // Nhãn chủ quyền: Hoàng Sa, Trường Sa, Biển Đông
        fun lbl(lon: Double, lat: Double, t: String, sea: Boolean) =
            Feature.fromGeometry(Point.fromLngLat(lon, lat)).apply {
                addStringProperty("t", t); addBooleanProperty("sea", sea)
            }
        s.addSource(GeoJsonSource("vn-src", FeatureCollection.fromFeatures(listOf(
            lbl(112.0, 16.45, "Quần đảo Hoàng Sa\n(Việt Nam)", false),
            lbl(114.2, 9.9, "Quần đảo Trường Sa\n(Việt Nam)", false),
            lbl(113.2, 13.2, "Biển Đông", true)
        ))))
        s.addLayer(SymbolLayer("vn-labels", "vn-src").withProperties(
            PF.textField(Expression.get("t")),
            PF.textFont(Expression.switchCase(Expression.get("sea"),
                Expression.literal(arrayOf("NotoSans-Italic")), Expression.literal(arrayOf("NotoSans-Medium")))),
            PF.textSize(Expression.switchCase(Expression.get("sea"), Expression.literal(16f), Expression.literal(13f))),
            PF.textColor(Expression.switchCase(Expression.get("sea"), Expression.color(Color.parseColor("#6E9BC5")),
                Expression.color(Color.parseColor("#E6EDF3")))),
            PF.textHaloColor("#0D1117"), PF.textHaloWidth(1.5f),
            PF.textAllowOverlap(true), PF.textIgnorePlacement(true)))

        s.addLayer(CircleLayer("dest-pin", "dest-src").withProperties(
            PF.circleColor("#F85149"), PF.circleRadius(10f), PF.circleStrokeColor("#FFFFFF"), PF.circleStrokeWidth(3f)))
    }

    private fun refreshWarnings() {
        val s = style ?: return
        val feats = store.all().map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("id", p.id)
                addStringProperty("c", WTypes.colors[p.type] ?: "#FFFFFF")
                addStringProperty("s", if (p.type == "saved") "★ " + p.name else (WTypes.short[p.type] ?: "!"))
            }
        }
        s.getSourceAs<GeoJsonSource>("warn-src")?.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    private fun setLayerVisible(show: Boolean) {
        val s = style ?: return
        for (id in listOf("warn-circles", "warn-labels")) {
            s.getLayer(id)?.setProperties(PF.visibility(if (show) Property.VISIBLE else Property.NONE))
        }
    }

    private fun recenter() {
        val m = map ?: return
        follow = true
        val lc = m.locationComponent
        if (lc.isLocationComponentActivated) {
            lc.cameraMode = if (route != null) CameraMode.TRACKING_GPS else CameraMode.TRACKING
            lastLoc?.let { m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 16.0)) }
        } else askLocationPermission()
    }

    // ---------------------------------------------------------------- tải bản đồ offline
    private fun askDownload() {
        if (downloadId >= 0) { toast("Đang tải bản đồ..."); return }
        if (mapFile.exists()) {
            dialog().setTitle("Bản đồ offline")
                .setMessage("Đã có bản đồ (${mapFile.length() / 1_048_576} MB). Tải lại bản mới nhất?")
                .setPositiveButton("Tải lại") { _, _ -> startDownload() }
                .setNegativeButton("Đóng", null).show()
            return
        }
        dialog().setTitle("Tải bản đồ Việt Nam offline")
            .setMessage("Bản đồ cả nước khoảng 300 MB. Nên dùng Wi-Fi. Tải xong là dùng được khi mất sóng.")
            .setPositiveButton("Tải ngay") { _, _ -> startDownload() }
            .setNegativeButton("Để sau", null).show()
    }

    private fun startDownload() {
        partFile.delete()
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val req = DownloadManager.Request(Uri.parse(MAP_URL))
            .setTitle("Bản đồ Việt Nam offline")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(this, null, partFile.name)
        downloadId = dm.enqueue(req)
        infoBar.visibility = View.VISIBLE
        infoBar.text = "Đang tải bản đồ offline..."
        pollDownload()
    }

    private fun pollDownload() {
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val c = dm.query(DownloadManager.Query().setFilterById(downloadId))
        if (c == null || !c.moveToFirst()) { downloadId = -1; return }
        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        c.close()
        when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                downloadId = -1
                mapFile.delete(); partFile.renameTo(mapFile)
                toast("Đã tải xong bản đồ offline")
                loadStyle()
            }
            DownloadManager.STATUS_FAILED -> {
                downloadId = -1
                infoBar.text = "Tải bản đồ lỗi. Chạm để thử lại."
            }
            else -> {
                val pct = if (total > 0) " ${done * 100 / total}%" else ""
                infoBar.text = "Đang tải bản đồ offline:$pct (${done / 1_048_576}/${maxOf(total, 0) / 1_048_576} MB)"
                ui.postDelayed({ pollDownload() }, 1500)
            }
        }
    }

    // ---------------------------------------------------------------- vị trí
    private fun hasLoc() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askLocationPermission() {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOC && hasLoc()) { enableLocation(); startGps() }
    }

    @Suppress("MissingPermission")
    private fun enableLocation() {
        val m = map ?: return; val s = style ?: return
        if (!hasLoc()) { askLocationPermission(); return }
        val lc = m.locationComponent
        lc.activateLocationComponent(LocationComponentActivationOptions.builder(this, s).useDefaultLocationEngine(true).build())
        lc.isLocationComponentEnabled = true
        lc.renderMode = RenderMode.GPS
        if (follow) lc.cameraMode = CameraMode.TRACKING
    }

    @Suppress("MissingPermission")
    private fun startGps() {
        if (!hasLoc()) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this) } catch (_: Exception) { }
    }

    override fun onLocationChanged(loc: Location) {
        val prev = lastLoc
        speedKmh = when {
            loc.hasSpeed() -> loc.speed * 3.6
            prev != null && loc.time > prev.time ->
                Geo.dist(prev.latitude, prev.longitude, loc.latitude, loc.longitude) / ((loc.time - prev.time) / 1000.0) * 3.6
            else -> 0.0
        }
        if (speedKmh < 2) speedKmh = 0.0
        if (loc.hasBearing() && speedKmh > 5) course = loc.bearing.toDouble()
        else if (prev != null && Geo.dist(prev.latitude, prev.longitude, loc.latitude, loc.longitude) > 5)
            course = Geo.bearing(prev.latitude, prev.longitude, loc.latitude, loc.longitude)
        lastLoc = loc

        updateLimit(loc)
        updateSpeedView()
        checkWarnings(loc)
        navUpdate(loc)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) { toast("GPS đang tắt") }

    // ---------------------------------------------------------------- tốc độ & giới hạn
    private fun updateLimit(loc: Location) {
        val fixed = prefs.getInt("limitFixed", 0)
        if (fixed > 0) { limit = fixed; limitIsEstimate = false; updateLimitView(); return }
        val now = System.currentTimeMillis()
        if (now - lastLimitQuery < 3000) return
        lastLimitQuery = now
        val m = map ?: return
        val p = m.projection.toScreenLocation(LatLng(loc.latitude, loc.longitude))
        val r = dp(14).toFloat()
        val feats = try {
            m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), *ROAD_LAYERS)
        } catch (e: Exception) { emptyList() }
        var best = 0
        for (f in feats) {
            val kind = f.getStringProperty("kind") ?: ""
            val detail = f.getStringProperty("kind_detail") ?: ""
            val v = when {
                detail == "motorway" -> 90
                detail == "trunk" -> 80
                detail == "primary" -> 70
                detail == "secondary" || detail == "tertiary" -> 60
                kind == "highway" -> 80
                kind == "major_road" -> 60
                kind == "minor_road" -> 50
                else -> 40
            }
            if (v > best) best = v
        }
        if (best > 0) { limit = best; limitIsEstimate = true }
        updateLimitView()
    }

    private fun updateLimitView() {
        if (limit <= 0) { limitText.text = "–"; return }
        limitText.text = if (limitIsEstimate) "≈$limit" else "$limit"
        limitText.textSize = if (limitIsEstimate) 15f else 18f
    }

    private fun updateSpeedView() {
        val v = speedKmh.roundToInt()
        speedText.text = "$v"
        val tol = prefs.getInt("tolerance", 5)
        val over = limit > 0 && v > limit + tol
        (speedText.background as GradientDrawable).setColor(Color.parseColor(if (over) "#B62324" else C_PANEL))
        if (over && prefs.getBoolean("overAlert", true)) {
            val now = System.currentTimeMillis()
            if (now - lastOverBeep > 3000) { tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250); lastOverBeep = now }
            if (now - lastOverSpeak > 30000) { speak("Bạn đang chạy quá tốc độ"); lastOverSpeak = now }
        }
    }

    // ---------------------------------------------------------------- cảnh báo phía trước
    private fun checkWarnings(loc: Location) {
        val pts = store.all()
        var nearest: WPoint? = null; var nearestD = 1e9
        for (p in pts) {
            if (p.type == "saved") continue
            val d = Geo.dist(loc.latitude, loc.longitude, p.lat, p.lon)
            if (d > 800) { alerted.remove(p.id); continue }
            if (d > 600) continue
            if (speedKmh > 10) {
                val b = Geo.bearing(loc.latitude, loc.longitude, p.lat, p.lon)
                if (Geo.angleDiff(b, course) > 40 && d > 40) continue
            }
            if (d < nearestD) { nearestD = d; nearest = p }
            if (p.id !in alerted && d <= 500) {
                alerted.add(p.id)
                var msg = "Phía trước ${Geo.fmtDist(d)} có ${WTypes.spoken(p.type)}"
                if (p.maxspeed > 0) msg += ", giới hạn ${p.maxspeed} ki lô mét một giờ"
                speak(msg)
            }
        }
        val n = nearest
        if (n != null) {
            warnBanner.visibility = View.VISIBLE
            val extra = if (n.maxspeed > 0) " · ${n.maxspeed} km/h" else ""
            warnBanner.text = "⚠ ${WTypes.labels[n.type]} · ${Geo.fmtDist(nearestD)}$extra"
        } else warnBanner.visibility = View.GONE
    }

    // ---------------------------------------------------------------- chạm bản đồ
    private fun onLongPress(ll: LatLng) {
        val items = WTypes.labels.values.toMutableList()
        items.add("➜ Dẫn đường tới đây")
        dialog().setTitle("Thêm tại điểm này")
            .setItems(items.toTypedArray()) { _, i ->
                if (i == items.size - 1) { startNav(Place("Điểm đã chọn", ll.latitude, ll.longitude)); return@setItems }
                val type = WTypes.labels.keys.elementAt(i)
                if (type == "saved") {
                    val et = EditText(this).apply { hint = "Tên điểm (VD: Kho Lai Châu)" }
                    dialog().setTitle("Lưu điểm").setView(et)
                        .setPositiveButton("Lưu") { _, _ ->
                            store.add("saved", ll.latitude, ll.longitude, et.text.toString().ifBlank { "Điểm đã lưu" })
                            refreshWarnings()
                        }.setNegativeButton("Huỷ", null).show()
                } else {
                    store.add(type, ll.latitude, ll.longitude, WTypes.labels[type] ?: "")
                    refreshWarnings(); toast("Đã thêm ${WTypes.labels[type]}")
                }
            }.show()
    }

    private fun onMapClick(ll: LatLng): Boolean {
        val m = map ?: return false
        val p = m.projection.toScreenLocation(ll)
        val r = dp(12).toFloat()
        val f = m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "warn-circles").firstOrNull() ?: return false
        val id = f.getStringProperty("id") ?: return false
        val wp = store.all().firstOrNull { it.id == id } ?: return false
        val b = dialog().setTitle(WTypes.labels[wp.type])
            .setMessage(buildString {
                if (wp.name.isNotBlank()) append(wp.name).append("\n")
                if (wp.maxspeed > 0) append("Giới hạn: ${wp.maxspeed} km/h\n")
                append(if (wp.user) "Điểm do anh thêm" else "Nguồn: OpenStreetMap")
            })
            .setPositiveButton("Dẫn đường") { _, _ -> startNav(Place(wp.name, wp.lat, wp.lon)) }
            .setNeutralButton("Đóng", null)
        if (wp.user) b.setNegativeButton("Xoá điểm") { _, _ -> store.remove(wp.id); refreshWarnings() }
        b.show()
        return true
    }

    // ---------------------------------------------------------------- tìm kiếm
    private fun showSearch() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val et = EditText(this).apply { hint = "Tên đường, địa điểm, kho..."; inputType = InputType.TYPE_CLASS_TEXT; setSingleLine() }
        val status = TextView(this).apply { setTextColor(Color.parseColor("#8B949E")); textSize = 12f }
        val list = ListView(this)
        val results = ArrayList<Place>()
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList())
        list.adapter = adapter
        box.addView(et); box.addView(status)
        box.addView(list, LinearLayout.LayoutParams(-1, dp(360)))
        fun showSaved(q: String) {
            results.clear(); adapter.clear()
            for (p in store.mine.filter { it.type == "saved" && it.name.contains(q, true) }) {
                results.add(Place(p.name, p.lat, p.lon)); adapter.add("★ " + p.name)
            }
        }
        showSaved("")
        val dlg = dialog().setTitle("Tìm địa điểm").setView(box)
            .setPositiveButton("Tìm", null).setNegativeButton("Đóng", null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val q = et.text.toString().trim()
                if (q.isEmpty()) return@setOnClickListener
                showSaved(q)
                status.text = "Đang tìm online..."
                val near = lastLoc
                Thread {
                    try {
                        val r = Search.search(q, near?.latitude, near?.longitude)
                        ui.post {
                            for (p in r) { results.add(p); adapter.add(p.name) }
                            status.text = if (r.isEmpty()) "Không thấy kết quả online" else ""
                        }
                    } catch (e: Exception) {
                        ui.post { status.text = "Không tìm online được (mất mạng?). Chỉ hiện điểm đã lưu." }
                    }
                }.start()
            }
        }
        list.setOnItemClickListener { _, _, pos, _ -> dlg.dismiss(); showPlace(results[pos]) }
        dlg.show()
    }

    private fun showPlace(p: Place) {
        dest = p
        style?.getSourceAs<GeoJsonSource>("dest-src")?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)))
        follow = false
        map?.locationComponent?.takeIf { it.isLocationComponentActivated }?.cameraMode = CameraMode.NONE
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), 15.0))
        dialog().setTitle("Địa điểm").setMessage(p.name)
            .setPositiveButton("Dẫn đường") { _, _ -> startNav(p) }
            .setNeutralButton("Lưu điểm") { _, _ -> store.add("saved", p.lat, p.lon, p.name.substringBefore(",")); refreshWarnings() }
            .setNegativeButton("Đóng", null).show()
    }

    // ---------------------------------------------------------------- dẫn đường
    private fun startNav(p: Place) {
        val from = lastLoc
        if (from == null) { toast("Chưa có vị trí GPS"); return }
        dest = p
        toast("Đang tìm đường...")
        Thread {
            try {
                val r = Router.route(from.latitude, from.longitude, p.lat, p.lon)
                ui.post {
                    route = r; stepIdx = 0; offRouteCount = 0
                    drawRoute(r)
                    stopNavBtn.visibility = View.VISIBLE
                    navBanner.visibility = View.VISIBLE
                    val first = r.steps.firstOrNull()?.text ?: ""
                    speak("Bắt đầu dẫn đường. Quãng đường ${Geo.fmtDist(r.distance)}. $first")
                    follow = true
                    map?.locationComponent?.takeIf { it.isLocationComponentActivated }?.let {
                        it.cameraMode = CameraMode.TRACKING_GPS
                    }
                    map?.animateCamera(CameraUpdateFactory.zoomTo(16.5))
                    updateNavBanner(from)
                }
            } catch (e: Exception) {
                ui.post { toast("Không tìm được đường (cần mạng): ${e.message}") }
            }
        }.start()
    }

    private fun drawRoute(r: Route) {
        val pts = r.coords.map { Point.fromLngLat(it[0], it[1]) }
        style?.getSourceAs<GeoJsonSource>("route-src")?.setGeoJson(LineString.fromLngLats(pts))
    }

    private fun stopNav() {
        route = null
        style?.getSourceAs<GeoJsonSource>("route-src")?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        style?.getSourceAs<GeoJsonSource>("dest-src")?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        navBanner.visibility = View.GONE
        stopNavBtn.visibility = View.GONE
        map?.locationComponent?.takeIf { it.isLocationComponentActivated }?.let {
            if (follow) it.cameraMode = CameraMode.TRACKING
        }
    }

    private fun remainingDistance(loc: Location, r: Route): Double {
        // Khoảng cách tới điểm rẽ kế tiếp + tổng các đoạn rẽ sau đó (ước lượng)
        var d = 0.0
        var lat = loc.latitude; var lon = loc.longitude
        for (i in stepIdx until r.steps.size) {
            val s = r.steps[i]; d += Geo.dist(lat, lon, s.lat, s.lon); lat = s.lat; lon = s.lon
        }
        return d
    }

    private fun updateNavBanner(loc: Location) {
        val r = route ?: return
        val s = r.steps.getOrNull(stepIdx) ?: return
        val d = Geo.dist(loc.latitude, loc.longitude, s.lat, s.lon)
        navBanner.text = "${Geo.fmtDist(d)}  ·  ${s.text}\nCòn lại ≈ ${Geo.fmtDist(remainingDistance(loc, r))}"
    }

    private fun navUpdate(loc: Location) {
        val r = route ?: return
        if (stepIdx >= r.steps.size) return
        val s = r.steps[stepIdx]
        val d = Geo.dist(loc.latitude, loc.longitude, s.lat, s.lon)
        if (!s.warnedFar && d < 400 && d > 120) { s.warnedFar = true; speak("Khoảng ${Geo.fmtDist(d)} nữa, ${s.text.lowercase()}") }
        if (!s.warnedNear && d < 60) { s.warnedNear = true; speak(s.text) }
        if (d < 25) {
            stepIdx++
            if (stepIdx >= r.steps.size) { speak("Đã đến nơi"); stopNav(); return }
        }
        updateNavBanner(loc)

        // Lệch tuyến → tìm lại đường
        var minD = Double.MAX_VALUE
        val c = r.coords
        for (i in 0 until c.size - 1) {
            val dd = Geo.distToSegment(loc.latitude, loc.longitude, c[i][1], c[i][0], c[i + 1][1], c[i + 1][0])
            if (dd < minD) minD = dd
        }
        offRouteCount = if (minD > 80) offRouteCount + 1 else 0
        val now = System.currentTimeMillis()
        if (offRouteCount >= 4 && now - lastReroute > 20000) {
            lastReroute = now; offRouteCount = 0
            dest?.let { speak("Đang tìm lại đường"); startNav(it) }
        }
    }

    // ---------------------------------------------------------------- camera
    private fun openApp(labelPart: String?, pkg: String?, playQuery: String) {
        val pm = packageManager
        if (pkg != null) pm.getLaunchIntentForPackage(pkg)?.let { startActivity(it); return }
        if (labelPart != null) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val hit = pm.queryIntentActivities(intent, 0).firstOrNull {
                it.loadLabel(pm).toString().contains(labelPart, true)
            }
            if (hit != null) {
                pm.getLaunchIntentForPackage(hit.activityInfo.packageName)?.let { startActivity(it); return }
            }
        }
        val q = Uri.encode(playQuery)
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q"))) }
        catch (e: Exception) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=$q&c=apps"))) }
    }

    private fun showCameras() {
        val show = prefs.getBoolean("showWarn", true)
        val items = arrayOf(
            "Camera giao thông Hà Nội (mở iHanoi → Giao thông → Camera)",
            "Bản đồ camera phạt nguội toàn quốc (mở VNeTraffic)",
            if (show) "Ẩn điểm cảnh báo trên bản đồ" else "Hiện điểm cảnh báo trên bản đồ"
        )
        dialog().setTitle("Camera · Thanh Hoá trở ra Bắc")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> openApp("iHanoi", null, "iHanoi")
                    1 -> openApp("VNeTraffic", "com.ots.c08.vnetraffic", "VNeTraffic")
                    2 -> { prefs.edit().putBoolean("showWarn", !show).apply(); setLayerVisible(!show) }
                }
            }
            .setNegativeButton("Đóng", null).show()
    }

    // ---------------------------------------------------------------- cảnh báo
    private fun showWarningsMenu() {
        val counts = store.all().groupingBy { it.type }.eachCount()
        val msg = buildString {
            append("Giữ lâu trên bản đồ để thêm camera, chốt CSGT, cua nguy hiểm, điểm đã lưu.\n\n")
            for ((k, v) in WTypes.labels) append("• $v: ${counts[k] ?: 0}\n")
            append("\nĐiểm từ OpenStreetMap: ${store.osm.size} · Điểm anh thêm: ${store.mine.size}")
        }
        dialog().setTitle("Cảnh báo giao thông").setMessage(msg)
            .setPositiveButton("Thêm tại vị trí hiện tại") { _, _ ->
                val l = lastLoc
                if (l == null) toast("Chưa có vị trí GPS") else onLongPress(LatLng(l.latitude, l.longitude))
            }
            .setNegativeButton("Đóng", null).show()
    }

    // ---------------------------------------------------------------- cài đặt
    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        fun label(t: String) = TextView(this).apply { text = t; setTextColor(Color.parseColor("#8B949E")); setPadding(0, dp(10), 0, dp(2)) }

        box.addView(label("Giới hạn tốc độ"))
        val opts = arrayOf("Tự động (ước tính theo loại đường)", "40", "50", "60", "70", "80", "90", "100", "120")
        val sp = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, opts) }
        val cur = prefs.getInt("limitFixed", 0)
        sp.setSelection(if (cur == 0) 0 else opts.indexOf(cur.toString()).coerceAtLeast(0))
        box.addView(sp)

        box.addView(label("Cho phép vượt (km/h) trước khi báo"))
        val tolOpts = arrayOf("0", "3", "5", "10")
        val tolSp = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, tolOpts) }
        tolSp.setSelection(tolOpts.indexOf(prefs.getInt("tolerance", 5).toString()).coerceAtLeast(0))
        box.addView(tolSp)

        box.addView(label("Kiểu bản đồ"))
        val themeOpts = arrayOf("Đường phố (sáng)", "Tối (ban đêm)")
        val themeSp = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, themeOpts) }
        themeSp.setSelection(if (isStreet()) 0 else 1)
        box.addView(themeSp)

        val over = CheckBox(this).apply { text = "Báo khi quá tốc độ"; isChecked = prefs.getBoolean("overAlert", true) }
        val voice = CheckBox(this).apply { text = "Đọc cảnh báo bằng giọng nói"; isChecked = prefs.getBoolean("voice", true) }
        box.addView(over); box.addView(voice)

        val mapBtn = Button(this).apply {
            text = if (mapFile.exists()) "Bản đồ offline: ${mapFile.length() / 1_048_576} MB · Tải lại" else "Tải bản đồ offline"
            isAllCaps = false
            setOnClickListener { askDownload() }
        }
        box.addView(mapBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        box.addView(TextView(this).apply {
            text = "Giới hạn “≈” là ước tính theo loại đường, luôn ưu tiên biển báo thực tế.\nDữ liệu bản đồ © OpenStreetMap."
            setTextColor(Color.parseColor("#8B949E")); textSize = 11f; setPadding(0, dp(10), 0, 0)
        })

        dialog().setTitle("Cài đặt").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Lưu") { _, _ ->
                val sel = sp.selectedItemPosition
                prefs.edit()
                    .putInt("limitFixed", if (sel == 0) 0 else opts[sel].toInt())
                    .putInt("tolerance", tolOpts[tolSp.selectedItemPosition].toInt())
                    .putBoolean("overAlert", over.isChecked)
                    .putBoolean("voice", voice.isChecked)
                    .apply()
                val wantStreet = themeSp.selectedItemPosition == 0
                if (wantStreet != isStreet()) {
                    prefs.edit().putString("mapTheme", if (wantStreet) "street" else "dark").apply(); loadStyle()
                }
                lastLimitQuery = 0
                if (sel != 0) { limit = opts[sel].toInt(); limitIsEstimate = false } else limit = 0
                updateLimitView()
            }
            .setNegativeButton("Huỷ", null).show()
    }
}
