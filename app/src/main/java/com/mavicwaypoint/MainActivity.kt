package com.mavicwaypoint

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.preference.PreferenceManager
import android.speech.tts.TextToSpeech
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.mavicwaypoint.mission.LightState
import dji.common.battery.BatteryState
import dji.common.error.DJIError
import dji.common.flightcontroller.LEDsSettings
import dji.common.flightcontroller.simulator.InitializationData
import dji.common.mission.waypoint.*
import dji.common.model.LocationCoordinate2D
import dji.common.util.CommonCallbacks
import dji.sdk.flightcontroller.FlightController
import dji.sdk.mission.waypoint.WaypointMissionOperator
import dji.sdk.mission.waypoint.WaypointMissionOperatorListener
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvConnectionStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var tvMissionState: TextView
    private lateinit var routeDistancePanel: View
    private lateinit var tvRouteDistanceTotal: TextView
    private lateinit var tvRouteDistanceLegs: TextView
    private lateinit var mapView: MapView
    private lateinit var statusPanel: View
    private lateinit var controlsPanel: View
    private lateinit var btnToggleMap: Button
    private lateinit var etAltitude: EditText
    private lateinit var etSpeed: EditText
    private lateinit var spFinishAction: Spinner
    private lateinit var btnPause: Button
    private lateinit var btnSimulator: Button
    private lateinit var tvMapAttribution: TextView
    private lateinit var ivMapboxLogo: ImageView
    private lateinit var tvFlightWarning: TextView
    private lateinit var tvLocationStatus: TextView
    private lateinit var displaySettings: FlightDisplaySettings
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var activityVisible = false
    private var lastSpeechAt = 0L
    private var lastWarningAt = 0L
    private var lastWarningKinds = emptySet<FlightWarningKind>()
    private var lastAutoZoomAt = 0L
    private var safeArea: Polygon? = null
    private var homeLine: Polyline? = null
    private var homePoint: GeoPoint? = null
    private var homeMarker: Marker? = null
    private var controllerMarker: Marker? = null
    private var aircraftHomeArea: Polygon? = null
    private var phoneHomeArea: Polygon? = null
    private var controllerLocation: Location? = null
    private var selectingHomeOnMap = false
    private var homeUpdatePending = false
    private var homeUpdateSequence = 0L
    private val homeSelectionOverlay = MapEventsOverlay(object : MapEventsReceiver {
        override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
            endHomeMapSelection()
            confirmHomePoint(p, "selected map location")
            return true
        }

        override fun longPressHelper(p: GeoPoint): Boolean = true
    })
    private val locationHandler = Handler(Looper.getMainLooper())
    private val locationManager by lazy { getSystemService(LOCATION_SERVICE) as LocationManager }
    private val locationRefresh = object : Runnable {
        override fun run() {
            updateControllerMarker()
            locationHandler.postDelayed(this, 5_000L)
        }
    }
    private val controllerLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!activityVisible) return
            controllerLocation = location
            updateControllerMarker()
        }

        override fun onProviderDisabled(provider: String) {
            controllerLocation = null
            updateControllerMarker()
        }

        override fun onProviderEnabled(provider: String) {
            updateControllerMarker()
        }
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }
    private var lastHomePoint: GeoPoint? = null
    private var lastPosition: GeoPoint? = null
    private var lastAltitude: Double? = null
    private var lastSpeed: Double? = null
    private var lastSatelliteCount: Int? = null

    private data class PlannedWaypoint(
        val point: GeoPoint,
        var altitude: Float? = null,
        var speed: Float? = null,
        var actions: List<PlannedAction> = emptyList(),
        var frontLight: LightState? = null
    )

    private data class PlannedAction(val type: WaypointActionType, val parameter: Int, val label: String)

    private val waypoints = mutableListOf<PlannedWaypoint>()
    private val waypointMarkers = mutableListOf<Marker>()
    private var uploadedFrontLightActions: List<LightState?> = emptyList()
    private var pathLine: Polyline? = null
    private var droneMarker: Marker? = null
    private val executedWaypointLightActions = mutableSetOf<Int>()

    private var droneLat = 0.0
    private var droneLng = 0.0
    private var batteryPercent = -1
    private var isPaused = false
    private var isSimulatorOn = false
    private var isMapExpanded = false
    private var activeMissionName: String? = null
    private var missionDirty = false
    private var savedMissionSnapshot: String? = null

    private val sdkListener = object : MApplication.SdkListener {
        override fun onStatus(message: String) {
            tvConnectionStatus.text = message
            if (message == "Aircraft disconnected") {
                homeUpdatePending = false
                homeUpdateSequence++
                batteryPercent = -1
                homePoint = null
                lastPosition = null
                lastAltitude = null
                lastSpeed = null
                lastSatelliteCount = null
                lastWarningAt = 0L
                lastWarningKinds = emptySet()
                lastSpeechAt = 0L
                speech?.stop()
                droneLat = 0.0
                droneLng = 0.0
                droneMarker?.let { mapView.overlays.remove(it) }
                droneMarker = null
                updateHomeOverlays()
                tvFlightWarning.visibility = View.GONE
                tvTelemetry.text = "Aircraft disconnected"
            }
        }

        override fun onSdkRegistered() {
            attachMissionListener()
        }

        override fun onProductConnected() {
            attachTelemetryListeners()
        }

        override fun onComponentChanged() {
            attachTelemetryListeners()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (activityVisible) startControllerLocationUpdates()
        if (requiredPermissions.all {
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
            }) {
            registerDjiSdk()
        } else {
            tvConnectionStatus.text = "Permissions denied — grant access to connect to DJI"
        }
    }

    private val requiredPermissions: Array<String>
        get() {
            val list = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_PHONE_STATE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                list.add(Manifest.permission.BLUETOOTH_CONNECT)
                list.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                list.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            return list.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize free OpenStreetMap cache config
        Configuration.getInstance().load(
            applicationContext,
            PreferenceManager.getDefaultSharedPreferences(applicationContext)
        )
        Configuration.getInstance().userAgentValue = packageName

        setContentView(R.layout.activity_main)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val contentView = (findViewById<View>(android.R.id.content) as android.view.ViewGroup).getChildAt(0)
            ViewCompat.setOnApplyWindowInsetsListener(contentView) { view, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
                insets
            }
        }

        tvConnectionStatus = findViewById(R.id.tvConnectionStatus)
        tvTelemetry = findViewById(R.id.tvTelemetry)
        tvMissionState = findViewById(R.id.tvMissionState)
        routeDistancePanel = findViewById(R.id.routeDistancePanel)
        tvRouteDistanceTotal = findViewById(R.id.tvRouteDistanceTotal)
        tvRouteDistanceLegs = findViewById(R.id.tvRouteDistanceLegs)
        mapView = findViewById(R.id.mapView)
        statusPanel = findViewById(R.id.statusPanel)
        controlsPanel = findViewById(R.id.controlsPanel)
        btnToggleMap = findViewById(R.id.btnToggleMap)
        etAltitude = findViewById(R.id.etAltitude)
        etSpeed = findViewById(R.id.etSpeed)
        spFinishAction = findViewById(R.id.spFinishAction)
        btnPause = findViewById(R.id.btnPause)
        btnSimulator = findViewById(R.id.btnSimulator)
        tvMapAttribution = findViewById(R.id.tvMapAttribution)
        ivMapboxLogo = findViewById(R.id.ivMapboxLogo)
        tvFlightWarning = findViewById(R.id.tvFlightWarning)
        tvLocationStatus = findViewById(R.id.tvLocationStatus)
        displaySettings = FlightDisplaySettings.load(this)

        setupMap()
        setupButtons()
        checkAndRequestPermissions()
        MApplication.sdkClassLoaderError?.let { error ->
            val dialog = AlertDialog.Builder(this)
                .setTitle("DJI class loader failed")
                .setMessage(error)
                .setPositiveButton("OK", null)
                .show()
            dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
        }
    }

    private fun setupMap() {
        applyMapSource()
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(16.0)
        // Default center (updates automatically once drone GPS locks)
        mapView.controller.setCenter(GeoPoint(34.0007, -81.0348))

        val eventsReceiver = object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                if (selectingHomeOnMap) {
                    endHomeMapSelection()
                    confirmHomePoint(p, "selected map location")
                } else {
                    addWaypoint(p)
                }
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean {
                return false
            }
        }
        mapView.overlays.add(0, MapEventsOverlay(eventsReceiver))
    }

    private fun applyMapSource() {
        ivMapboxLogo.visibility = View.GONE
        tvMapAttribution.movementMethod = null
        if (displaySettings.mapSource == MapSource.USGS) {
            val imagery = object : XYTileSource(
                "USGSImagery", 0, 16, 256, ".jpg",
                arrayOf("https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/")
            ) {
                override fun getTileURLString(index: Long): String =
                    "${baseUrl}${MapTileIndex.getZoom(index)}/${MapTileIndex.getY(index)}/${MapTileIndex.getX(index)}"
            }
            mapView.setTileSource(imagery)
            tvMapAttribution.text = "Imagery: USGS The National Map"
        } else if (displaySettings.mapSource == MapSource.MAPBOX) {
            val token = getSharedPreferences("mapbox", MODE_PRIVATE).getString("public_token", "").orEmpty()
            if (token.isBlank()) {
                mapView.setTileSource(TileSourceFactory.MAPNIK)
                tvMapAttribution.text = "\u00a9 OpenStreetMap contributors"
                showToast("Enter your Mapbox public token in Settings to use satellite imagery")
                return
            }
            val imagery = object : XYTileSource(
                "MapboxSatellite", 0, 22, 256, ".jpg",
                arrayOf("https://api.mapbox.com/v4/mapbox.satellite/")
            ) {
                override fun getTileURLString(index: Long): String =
                    mapboxTileUrl(token, MapTileIndex.getZoom(index), MapTileIndex.getX(index), MapTileIndex.getY(index))
            }
            mapView.setTileSource(imagery)
            ivMapboxLogo.visibility = View.VISIBLE
            ivMapboxLogo.setOnClickListener { openMapLink("https://www.mapbox.com/") }
            val attribution = SpannableString("\u00a9 Mapbox | \u00a9 OpenStreetMap | \u00a9 Maxar | Improve this map")
            fun link(label: String, url: () -> String) {
                val start = attribution.indexOf(label)
                attribution.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) = openMapLink(url())
                }, start, start + label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            link("\u00a9 Mapbox") { "https://www.mapbox.com/" }
            link("\u00a9 OpenStreetMap") { "https://www.openstreetmap.org/copyright" }
            link("\u00a9 Maxar") { "https://www.maxar.com/" }
            link("Improve this map") {
                val center = mapView.mapCenter
                "https://apps.mapbox.com/feedback/#/${center.longitude}/${center.latitude}/${mapView.zoomLevelDouble}"
            }
            tvMapAttribution.text = attribution
            tvMapAttribution.movementMethod = LinkMovementMethod.getInstance()
            tvMapAttribution.setLinkTextColor(Color.WHITE)
        } else {
            mapView.setTileSource(TileSourceFactory.MAPNIK)
            tvMapAttribution.text = "\u00a9 OpenStreetMap contributors"
        }
        mapView.invalidate()
    }

    private fun openMapLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (error: ActivityNotFoundException) {
            showToast("No browser available to open map attribution")
        }
    }

    private fun startControllerLocationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED) {
            updateControllerMarker()
            return
        }
        if (!locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)) {
            updateControllerMarker()
            return
        }
        try {
            locationManager.removeUpdates(controllerLocationListener)
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 2_000L, 1f, controllerLocationListener,
                Looper.getMainLooper()
            )
        } catch (error: SecurityException) {
            Log.w("MainActivity", "Phone GPS permission unavailable", error)
            showToast("Phone GPS permission unavailable")
        }
        updateControllerMarker()
    }

    private fun freshControllerLocation(): Location? {
        if (!activityVisible ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED ||
            !locationManager.allProviders.contains(LocationManager.GPS_PROVIDER) ||
            !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) return null
        val fix = controllerLocation ?: return null
        return fix.takeIf {
            controllerLocationIsFresh(
                it.latitude, it.longitude, it.elapsedRealtimeNanos / 1_000_000L,
                SystemClock.elapsedRealtime()
            )
        }
    }

    private fun updateControllerMarker() {
        val fix = freshControllerLocation()
        if (fix == null) {
            controllerMarker?.let { mapView.overlays.remove(it) }
            controllerMarker = null
        } else {
            if (controllerMarker == null) {
                controllerMarker = Marker(mapView).apply {
                    title = "Controller (phone GPS)"
                    icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_controller_location)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
                mapView.overlays.add(controllerMarker)
            }
            controllerMarker?.position = GeoPoint(fix.latitude, fix.longitude)
            controllerMarker?.snippet = if (fix.hasAccuracy()) {
                "Phone GPS accuracy: ${"%.0f".format(Locale.US, fix.accuracy)} m"
            } else {
                "Phone GPS accuracy unknown"
            }
        }
        val locationText = when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED -> "Controller: allow precise phone location"
            !locationManager.allProviders.contains(LocationManager.GPS_PROVIDER) -> "Controller: phone GPS unavailable"
            !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> "Controller: enable phone GPS"
            fix == null -> "Controller: waiting for fresh phone GPS"
            fix.hasAccuracy() -> "Controller: phone GPS ±${"%.0f".format(Locale.US, fix.accuracy)} m"
            else -> "Controller: phone GPS accuracy unknown"
        }
        tvLocationStatus.text = if (selectingHomeOnMap) {
            "Tap map for home; HOME cancels\n30 m rings: aircraft / phone (approximate)\n$locationText"
        } else locationText
        updateHomeSelectionAreas()
        keepHomeSelectionOnTop()
        mapView.invalidate()
    }

    private fun updateHomeSelectionAreas() {
        fun updateArea(existing: Polygon?, center: GeoPoint?, color: Int): Polygon? {
            if (center == null) {
                existing?.let { mapView.overlays.remove(it) }
                return null
            }
            val area = existing ?: Polygon(mapView).apply {
                fillPaint.color = Color.TRANSPARENT
                outlinePaint.color = color
                outlinePaint.strokeWidth = 3f
                mapView.overlays.add(0, this)
            }
            area.points = Polygon.pointsAsCircle(center, 30.0)
            return area
        }
        val fix = if (selectingHomeOnMap) freshControllerLocation() else null
        val phone = fix?.takeIf {
            controllerLocationIsSuitableForHome(if (it.hasAccuracy()) it.accuracy else null)
        }?.let { GeoPoint(it.latitude, it.longitude) }
        aircraftHomeArea = updateArea(aircraftHomeArea, if (selectingHomeOnMap) lastPosition else null, Color.YELLOW)
        phoneHomeArea = updateArea(phoneHomeArea, phone, Color.MAGENTA)
    }

    private fun keepHomeSelectionOnTop() {
        if (selectingHomeOnMap) {
            mapView.overlays.remove(homeSelectionOverlay)
            mapView.overlays.add(homeSelectionOverlay)
        }
    }

    private fun endHomeMapSelection() {
        selectingHomeOnMap = false
        mapView.overlays.remove(homeSelectionOverlay)
        updateControllerMarker()
    }

    private fun showHomePointOptions() {
        if (selectingHomeOnMap) {
            endHomeMapSelection()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Set aircraft home point")
            .setItems(arrayOf("Choose location on map", "Use phone/controller GPS")) { _, choice ->
                if (choice == 0) {
                    selectingHomeOnMap = true
                    updateControllerMarker()
                    showToast("Tap the map to select a home point, or tap HOME to cancel")
                } else {
                    val fix = freshControllerLocation()
                    if (fix == null || !controllerLocationIsSuitableForHome(
                            if (fix.hasAccuracy()) fix.accuracy else null
                        )) {
                        showToast("A fresh phone GPS fix with accuracy of 25 m or better is required")
                    } else {
                        confirmHomePoint(GeoPoint(fix.latitude, fix.longitude), "phone/controller GPS", fix)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmHomePoint(point: GeoPoint, source: String, phoneFix: Location? = null) {
        if (!isValidLatLng(point.latitude, point.longitude)) {
            showToast("Invalid home point coordinates")
            return
        }
        if (getFlightController() == null) {
            showToast("Connect the aircraft to set its home point")
            return
        }
        if (homeUpdatePending) {
            showToast("A home point update is already pending")
            return
        }
        val coordinates = String.format(Locale.US, "%.6f, %.6f", point.latitude, point.longitude)
        AlertDialog.Builder(this)
            .setTitle("Change aircraft home point?")
            .setMessage(
                "Set home to $source ($coordinates)? Return-to-home may fly and land there, " +
                    "including during a mission or failsafe. Verify the landing area and route are safe. " +
                    "DJI generally requires the point to be within 30 m of the aircraft, takeoff, " +
                    "phone, or a GPS-equipped controller and may reject it. " +
                    "A home point set before takeoff can be reset at takeoff."
            )
            .setPositiveButton("SET HOME") { _, _ ->
                if (phoneFix != null) {
                    val currentFix = freshControllerLocation()
                    if (currentFix == null ||
                        !controllerLocationIsSuitableForHome(
                            if (currentFix.hasAccuracy()) currentFix.accuracy else null
                        ) ||
                        !controllerLocationIsFresh(
                            phoneFix.latitude, phoneFix.longitude,
                            phoneFix.elapsedRealtimeNanos / 1_000_000L, SystemClock.elapsedRealtime()
                        ) ||
                        !controllerLocationIsSuitableForHome(
                            if (phoneFix.hasAccuracy()) phoneFix.accuracy else null
                        )) {
                        showToast("Phone GPS fix is no longer suitable; try again")
                        return@setPositiveButton
                    }
                }
                val controller = getFlightController()
                if (controller == null) {
                    showToast("Aircraft disconnected; home point not changed")
                    return@setPositiveButton
                }
                if (homeUpdatePending) {
                    showToast("A home point update is already pending")
                    return@setPositiveButton
                }
                homeUpdatePending = true
                val requestSequence = ++homeUpdateSequence
                controller.setHomeLocation(LocationCoordinate2D(point.latitude, point.longitude)) { error ->
                    runOnUiThread {
                        if (requestSequence != homeUpdateSequence) return@runOnUiThread
                        homeUpdatePending = false
                        if (!isDestroyed) {
                            if (error == null) {
                                showToast("Home update accepted; check the aircraft-reported home marker")
                            } else {
                                showToast("Home point update failed: ${error.description}")
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateHomeOverlays() {
        val home = homePoint
        if (home == null) {
            safeArea?.let { mapView.overlays.remove(it) }
            homeLine?.let { mapView.overlays.remove(it) }
            safeArea = null
            homeLine = null
            homeMarker?.let { mapView.overlays.remove(it) }
            homeMarker = null
            lastHomePoint = null
        } else {
            if (homeMarker == null) {
                homeMarker = Marker(mapView).apply {
                    title = "Aircraft-reported home point"
                    icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_home_point)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
                mapView.overlays.add(homeMarker)
            }
            homeMarker?.position = home
            if (safeArea == null) {
                safeArea = Polygon(mapView).apply {
                    fillPaint.color = Color.argb(24, 41, 182, 246)
                    outlinePaint.color = Color.argb(190, 41, 182, 246)
                    outlinePaint.strokeWidth = 3f
                }
                mapView.overlays.add(0, safeArea)
            }
            if (home != lastHomePoint) {
                safeArea?.points = Polygon.pointsAsCircle(home, displaySettings.safeRadiusMeters.toDouble())
                lastHomePoint = home
            }
            if (displaySettings.showHomeOrientation && lastPosition != null) {
                if (homeLine == null) {
                    homeLine = Polyline(mapView).apply {
                        outlinePaint.color = Color.CYAN
                        outlinePaint.strokeWidth = 4f
                    }
                    mapView.overlays.add(homeLine)
                }
                homeLine?.setPoints(listOf(home, requireNotNull(lastPosition)))
            } else {
                homeLine?.let { mapView.overlays.remove(it) }
                homeLine = null
            }
        }
        updateHomeSelectionAreas()
        keepHomeSelectionOnTop()
        mapView.invalidate()
    }

    private fun updateTelemetry() {
        val altitude = lastAltitude
        val speed = lastSpeed
        val satellites = lastSatelliteCount
        if (altitude == null || speed == null || satellites == null) return
        val battery = if (batteryPercent >= 0) "$batteryPercent%" else "--%"
        val position = lastPosition
        val coordinates = if (displaySettings.showCoordinates && position != null) {
            String.format(Locale.US, "  |  %.5f, %.5f", position.latitude, position.longitude)
        } else ""
        tvTelemetry.text = String.format(
            Locale.US, "Bat: %s  |  Sats: %d  |  Alt: %.1f %s  |  Spd: %.1f %s%s",
            battery, satellites, displaySettings.distance(altitude), displaySettings.distanceUnit,
            displaySettings.speed(speed), displaySettings.speedUnit, coordinates
        )
    }

    private fun updateFlightWarning(): Boolean {
        val warnings = displaySettings.warnings(batteryPercent, lastSatelliteCount)
        val warningKinds = warnings.map { it.kind }.toSet()
        tvFlightWarning.text = warnings.joinToString(" | ") { it.message }
        tvFlightWarning.visibility = if (warnings.isEmpty()) View.GONE else View.VISIBLE
        if (warnings.isEmpty()) {
            lastWarningAt = 0L
            lastWarningKinds = emptySet()
            return false
        }
        val now = SystemClock.elapsedRealtime()
        if (activityVisible && (lastWarningAt == 0L ||
                !lastWarningKinds.containsAll(warningKinds) ||
                now - lastWarningAt >= displaySettings.warningIntervalSeconds * 1000L)) {
            speak(warnings.joinToString(". ") { it.message })
            lastWarningAt = now
            lastSpeechAt = now
            lastWarningKinds = warningKinds
            return true
        }
        lastWarningKinds = warningKinds
        return false
    }

    private fun speakFeedback() {
        val now = SystemClock.elapsedRealtime()
        if (!activityVisible || (lastSpeechAt != 0L &&
                now - lastSpeechAt < displaySettings.warningIntervalSeconds * 1000L)) return
        val parts = mutableListOf<String>()
        lastAltitude?.takeIf { displaySettings.altitudeSpeech }?.let {
            parts.add("Altitude ${"%.0f".format(Locale.US, displaySettings.distance(it))} ${displaySettings.distanceUnit}")
        }
        if (displaySettings.distanceSpeech && homePoint != null && lastPosition != null) {
            val distance = requireNotNull(homePoint).distanceToAsDouble(requireNotNull(lastPosition))
            parts.add("Distance from home ${"%.0f".format(Locale.US, displaySettings.distance(distance))} ${displaySettings.distanceUnit}")
        }
        lastSpeed?.takeIf { displaySettings.speedSpeech }?.let {
            parts.add("Speed ${"%.1f".format(Locale.US, displaySettings.speed(it))} ${displaySettings.speedUnit}")
        }
        if (displaySettings.batterySpeech && batteryPercent >= 0) parts.add("Battery $batteryPercent percent")
        if (parts.isNotEmpty()) {
            speak(parts.joinToString(". "))
            lastSpeechAt = now
        }
    }

    private fun speak(message: String) {
        if (speechReady) {
            if (speech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "flight-status") == TextToSpeech.ERROR) {
                showToast("Unable to speak flight status")
            }
        } else if (speech == null) {
            speech = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    speechReady = true
                    if (activityVisible && !isDestroyed) {
                        lastWarningAt = 0L
                        lastSpeechAt = 0L
                        if (!updateFlightWarning()) speakFeedback()
                    }
                } else {
                    Log.e("MainActivity", "Text-to-speech initialization failed")
                    if (!isDestroyed) showToast("Text-to-speech unavailable; warnings remain visible")
                }
            }
        }
    }

    private fun setupButtons() {
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }
        findViewById<Button>(R.id.btnHomePoint).setOnClickListener {
            showHomePointOptions()
        }

        findViewById<Button>(R.id.btnMenu).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add("Center aircraft")
                menu.add("Clear waypoints")
                menu.add("Set home point")
                menu.add("Unlocking licenses")
                menu.add("Save mission")
                menu.add("Load mission")
                menu.add("Manage missions")
                menu.add(if (isMapExpanded) "Show controls" else "Map only")
                menu.add("Toggle simulator")
                menu.add("Return to home")
                setOnMenuItemClickListener { item ->
                    when (item.title) {
                        "Center aircraft" -> findViewById<Button>(R.id.btnLocate).performClick()
                        "Clear waypoints" -> confirmClearWaypoints()
                        "Set home point" -> showHomePointOptions()
                        "Unlocking licenses" -> UnlockLicensesDialog(this@MainActivity).show()
                        "Save mission" -> showSaveMissionDialog()
                        "Load mission" -> showLoadMissionDialog()
                        "Manage missions" -> showManageMissionsDialog()
                        "Map only", "Show controls" -> btnToggleMap.performClick()
                        "Toggle simulator" -> toggleSimulator()
                        "Return to home" -> findViewById<Button>(R.id.btnRth).performClick()
                    }
                    true
                }
                show()
            }
        }

        btnToggleMap.setOnClickListener {
            isMapExpanded = !isMapExpanded
            val panelVisibility = if (isMapExpanded) View.GONE else View.VISIBLE
            statusPanel.visibility = panelVisibility
            controlsPanel.visibility = panelVisibility
            btnToggleMap.setText(
                if (isMapExpanded) R.string.show_controls else R.string.map_only
            )
            mapView.requestLayout()
        }

        findViewById<Button>(R.id.btnLocate).setOnClickListener {
            if (isValidLatLng(droneLat, droneLng)) {
                mapView.controller.animateTo(GeoPoint(droneLat, droneLng))
                mapView.controller.setZoom(18.0)
            } else {
                showToast("Waiting for drone GPS lock...")
            }
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            uploadAndStartMission()
        }

        btnPause.setOnClickListener {
            val op = getWaypointOperator() ?: return@setOnClickListener
            if (!isPaused) {
                op.pauseMission { err ->
                    runOnUiThread {
                        if (err == null) {
                            isPaused = true
                            btnPause.text = "Resume"
                            showToast("Mission Paused")
                        } else {
                            showToast("Pause failed: ${err.description}")
                        }
                    }
                }
            } else {
                op.resumeMission { err ->
                    runOnUiThread {
                        if (err == null) {
                            isPaused = false
                            btnPause.text = "Pause"
                            showToast("Mission Resumed")
                        } else {
                            showToast("Resume failed: ${err.description}")
                        }
                    }
                }
            }
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            getWaypointOperator()?.stopMission { err ->
                runOnUiThread {
                    isPaused = false
                    btnPause.text = "Pause"
                    showToast(if (err == null) "Mission Stopped" else "Stop error: ${err.description}")
                }
            }
        }

        findViewById<Button>(R.id.btnClear).setOnClickListener {
            confirmClearWaypoints()
        }

        btnSimulator.setOnClickListener {
            toggleSimulator()
        }

        findViewById<Button>(R.id.btnRth).setOnClickListener {
            val fc = getFlightController()
            if (fc == null) {
                showToast("Drone not connected")
                return@setOnClickListener
            }
            fc.startGoHome { err ->
                runOnUiThread {
                    showToast(if (err == null) "Returning Home!" else "RTH error: ${err.description}")
                }
            }
        }
    }

    private fun showSettingsDialog() {
        val padding = (18 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, padding)
            setBackgroundColor(Color.parseColor("#171C22"))
        }

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(tabs)
        val general = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val speechSettings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(general)
                addView(speechSettings)
            })
        }
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val generalTab = Button(this).apply { text = "GENERAL" }
        val speechTab = Button(this).apply { text = "SPEECH" }
        tabs.addView(generalTab, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.addView(speechTab, LinearLayout.LayoutParams(0, -2, 1f))
        fun selectTab(showGeneral: Boolean) {
            general.visibility = if (showGeneral) View.VISIBLE else View.GONE
            speechSettings.visibility = if (showGeneral) View.GONE else View.VISIBLE
            generalTab.alpha = if (showGeneral) 1f else 0.6f
            speechTab.alpha = if (showGeneral) 0.6f else 1f
            scroll.scrollTo(0, 0)
        }
        generalTab.setOnClickListener { selectTab(true) }
        speechTab.setOnClickListener { selectTab(false) }
        selectTab(true)

        fun settingRow(container: LinearLayout, label: String, field: View): TextView {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, padding / 3, 0, padding / 3)
            }
            val labelView = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            row.addView(labelView)
            row.addView(field)
            container.addView(row)
            container.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#555B61"))
            }, LinearLayout.LayoutParams(-1, 1))
            return labelView
        }
        fun number(value: String, decimal: Boolean = false): EditText = EditText(this).apply {
            setText(value)
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or if (decimal) {
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else 0
            layoutParams = LinearLayout.LayoutParams((100 * resources.displayMetrics.density).toInt(), -2)
        }
        fun choice(items: List<String>, selected: Int): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items
            )
            setSelection(selected)
        }
        fun toggle(checked: Boolean): CompoundButton = Switch(this).apply { isChecked = checked }

        val units = choice(DisplayUnits.values().map { it.label }, displaySettings.units.ordinal)
        val mapType = choice(MapSource.values().map { it.label }, displaySettings.mapSource.ordinal)
        val storedToken = getSharedPreferences("mapbox", MODE_PRIVATE).getString("public_token", "").orEmpty()
        val mapboxToken = EditText(this).apply {
            hint = if (storedToken.isEmpty()) "Public token (pk...)" else "Saved (leave blank to keep)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            layoutParams = LinearLayout.LayoutParams((220 * resources.displayMetrics.density).toInt(), -2)
        }
        val autoZoom = toggle(displaySettings.autoZoom)
        val radius = number(String.format(Locale.US, "%.1f", displaySettings.distance(displaySettings.safeRadiusMeters.toDouble())), true)
        val orientation = toggle(displaySettings.showHomeOrientation)
        val coordinates = toggle(displaySettings.showCoordinates)
        val altitude = number(etAltitude.text.toString(), true)
        val speed = number(etSpeed.text.toString(), true)
        val finish = choice(resources.getStringArray(R.array.mission_finish_actions).toList(), spFinishAction.selectedItemPosition)
        settingRow(general, "Units (telemetry and map)", units)
        settingRow(general, "Map engine", TextView(this).apply {
            text = "osmdroid"
            setTextColor(Color.WHITE)
        })
        settingRow(general, "Map type", mapType)
        settingRow(general, "Mapbox public token", mapboxToken)
        settingRow(general, "Map auto zoom", autoZoom)
        val radiusLabel = settingRow(general, "Map safe-area radius (${displaySettings.distanceUnit})", radius)
        var previousUnits = displaySettings.units
        units.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val nextUnits = DisplayUnits.values()[position]
                val oldSettings = displaySettings.copy(units = previousUnits)
                val nextSettings = displaySettings.copy(units = nextUnits)
                radius.text.toString().toDoubleOrNull()?.let { current ->
                    val meters = oldSettings.meters(current)
                    radius.setText(String.format(Locale.US, "%.1f", nextSettings.distance(meters)))
                }
                radiusLabel.text = "Map safe-area radius (${nextSettings.distanceUnit})"
                previousUnits = nextUnits
            }
        }
        settingRow(general, "Show home orientation", orientation)
        settingRow(general, "Show GPS coordinates", coordinates)
        settingRow(general, "Default mission altitude (5-120 m)", altitude)
        settingRow(general, "Default mission speed (1-15 m/s)", speed)
        settingRow(general, "Mission completion", finish)
        general.addView(TextView(this).apply {
            text = "The safe-area circle is a visual aid only; it does not limit flight. Mission inputs remain in meters and m/s."
            setTextColor(Color.parseColor("#9BA6B2"))
            textSize = 12f
            setPadding(0, padding / 2, 0, 0)
        })

        val altitudeSpeech = toggle(displaySettings.altitudeSpeech)
        val distanceSpeech = toggle(displaySettings.distanceSpeech)
        val speedSpeech = toggle(displaySettings.speedSpeech)
        val batterySpeech = toggle(displaySettings.batterySpeech)
        val interval = number(displaySettings.warningIntervalSeconds.toString())
        val battery = number(displaySettings.batteryWarningPercent.toString())
        val satellites = number(displaySettings.satelliteWarningCount.toString())
        settingRow(speechSettings, "Altitude feedback", altitudeSpeech)
        settingRow(speechSettings, "Distance from home feedback", distanceSpeech)
        settingRow(speechSettings, "Speed feedback", speedSpeech)
        settingRow(speechSettings, "Battery feedback", batterySpeech)
        settingRow(speechSettings, "Feedback and warning interval (s)", interval)
        settingRow(speechSettings, "Warn when battery drops below (%)", battery)
        settingRow(speechSettings, "Warn if satellites drop below", satellites)
        speechSettings.addView(TextView(this).apply {
            text = "Warnings are shown on screen and spoken when text-to-speech is available. Feedback runs while the app is in the foreground."
            setTextColor(Color.parseColor("#9BA6B2"))
            textSize = 12f
            setPadding(0, padding / 2, 0, 0)
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("SETTINGS")
            .setView(content)
            .setPositiveButton("SAVE", null)
            .setNegativeButton("CLOSE", null)
            .show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.85).toInt(),
            (resources.displayMetrics.heightPixels * 0.85).toInt()
        )

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newAltitude = altitude.text.toString().toFloatOrNull()
            val newSpeed = speed.text.toString().toFloatOrNull()
            val selectedUnits = DisplayUnits.values()[units.selectedItemPosition]
            val selectedSettings = displaySettings.copy(units = selectedUnits)
            val radiusMeters = radius.text.toString().toDoubleOrNull()?.let(selectedSettings::meters)
            val newInterval = interval.text.toString().toIntOrNull()
            val newBattery = battery.text.toString().toIntOrNull()
            val newSatellites = satellites.text.toString().toIntOrNull()
            val selectedMap = MapSource.values()[mapType.selectedItemPosition]
            val enteredToken = mapboxToken.text.toString().trim()
            val effectiveToken = enteredToken.ifEmpty { storedToken }
            if (newAltitude == null || !newAltitude.isFinite() || newAltitude !in 5f..120f) {
                selectTab(true)
                altitude.error = "Enter 5-120 m"
            } else if (newSpeed == null || newSpeed !in 1f..15f) {
                selectTab(true)
                speed.error = "Enter 1-15 m/s"
            } else if (radiusMeters == null || !radiusMeters.isFinite() || radiusMeters !in 1.0..100000.0) {
                selectTab(true)
                radius.error = "Enter a radius of 1-100000 meters"
            } else if (newInterval == null || newInterval !in 10..3600) {
                selectTab(false)
                interval.error = "Enter 10-3600 seconds"
            } else if (newBattery == null || newBattery !in 1..100) {
                selectTab(false)
                battery.error = "Enter 1-100 percent"
            } else if (newSatellites == null || newSatellites !in 1..30) {
                selectTab(false)
                satellites.error = "Enter 1-30 satellites"
            } else if ((enteredToken.isNotEmpty() || selectedMap == MapSource.MAPBOX) &&
                !isMapboxPublicToken(effectiveToken)) {
                selectTab(true)
                mapboxToken.error = "Enter a Mapbox public token starting with pk."
            } else {
                if (enteredToken.isNotEmpty()) {
                    getSharedPreferences("mapbox", MODE_PRIVATE).edit()
                        .putString("public_token", enteredToken).apply()
                }
                etAltitude.setText(newAltitude.toString())
                etSpeed.setText(newSpeed.toString())
                spFinishAction.setSelection(finish.selectedItemPosition)
                displaySettings = selectedSettings.copy(
                    mapSource = selectedMap,
                    autoZoom = autoZoom.isChecked,
                    safeRadiusMeters = radiusMeters.toFloat(),
                    showHomeOrientation = orientation.isChecked,
                    showCoordinates = coordinates.isChecked,
                    altitudeSpeech = altitudeSpeech.isChecked,
                    distanceSpeech = distanceSpeech.isChecked,
                    speedSpeech = speedSpeech.isChecked,
                    batterySpeech = batterySpeech.isChecked,
                    warningIntervalSeconds = newInterval,
                    batteryWarningPercent = newBattery,
                    satelliteWarningCount = newSatellites
                )
                displaySettings.save(this)
                updateRouteDistances()
                lastHomePoint = null
                lastAutoZoomAt = 0L
                applyMapSource()
                updateHomeOverlays()
                updateTelemetry()
                updateFlightWarning()
                dialog.dismiss()
                showToast("Settings saved")
            }
        }
    }

    private fun addWaypoint(point: GeoPoint) {
        waypoints.add(PlannedWaypoint(point))
        missionDirty = true
        val index = waypoints.size

        val marker = Marker(mapView).apply {
            position = point
            title = "WP $index"
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint_star)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            isDraggable = true
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                override fun onMarkerDragStart(marker: Marker) = Unit
                override fun onMarkerDrag(marker: Marker) {
                    waypoints.getOrNull(index - 1)?.point?.let {
                        waypoints[index - 1] = waypoints[index - 1].copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                    }
                    redrawPathLine()
                }
                override fun onMarkerDragEnd(marker: Marker) {
                    waypoints.getOrNull(index - 1)?.point?.let {
                        waypoints[index - 1] = waypoints[index - 1].copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                    }
                    missionDirty = true
                    redrawPathLine()
                }
            })
            setOnMarkerClickListener { _, _ ->
                showWaypointDialog(index - 1)
                true
            }
        }
        waypointMarkers.add(marker)
        mapView.overlays.add(marker)
        redrawPathLine()
        tvMissionState.text = "Mission: ${waypoints.size} waypoint(s) placed"
        mapView.invalidate()
    }

    private fun clearWaypoints() {
        waypoints.clear()
        waypointMarkers.forEach { mapView.overlays.remove(it) }
        waypointMarkers.clear()
        pathLine?.let { mapView.overlays.remove(it) }
        pathLine = null
        updateRouteDistances()
        activeMissionName = null
        missionDirty = false
        savedMissionSnapshot = null
        tvMissionState.text = "Mission: Cleared. Tap map to add waypoints."
        mapView.invalidate()
    }

    private fun confirmClearWaypoints() {
        if (waypoints.isEmpty()) return
        if (!missionHasUnsavedChanges()) {
            clearWaypoints()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear waypoint mission?")
            .setMessage("The current unsaved mission will be discarded.")
            .setPositiveButton("CLEAR") { _, _ -> clearWaypoints() }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun removeWaypoint(index: Int) {
        if (index !in waypoints.indices) return
        waypoints.removeAt(index)
        missionDirty = true
        waypointMarkers.forEach { mapView.overlays.remove(it) }
        waypointMarkers.clear()
        rebuildWaypointMarkers()
        redrawPathLine()
        tvMissionState.text = "Mission: ${waypoints.size} waypoint(s) placed"
        mapView.invalidate()
    }

    private fun rebuildWaypointMarkers() {
        waypoints.forEachIndexed { index, waypoint ->
            val marker = Marker(mapView).apply {
                position = waypoint.point
                title = "WP ${index + 1}"
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint_star)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                isDraggable = true
                setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDragStart(marker: Marker) = Unit
                    override fun onMarkerDrag(marker: Marker) {
                        waypoints[index] = waypoints[index].copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                        redrawPathLine()
                    }
                    override fun onMarkerDragEnd(marker: Marker) {
                        waypoints[index] = waypoints[index].copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                        missionDirty = true
                        redrawPathLine()
                    }
                })
                setOnMarkerClickListener { _, _ ->
                    showWaypointDialog(index)
                    true
                }
            }
            waypointMarkers.add(marker)
            mapView.overlays.add(marker)
        }
    }

    private fun missionStore(): JSONObject? {
        val raw = getSharedPreferences("saved_missions", MODE_PRIVATE)
            .getString("missions", "{}")
            .orEmpty()
        return try {
            JSONObject(raw)
        } catch (error: JSONException) {
            Log.e("MainActivity", "Saved mission storage is invalid", error)
            showToast("Saved mission storage is invalid; no changes were made")
            null
        }
    }

    private fun saveMissionStore(store: JSONObject): Boolean {
        val saved = getSharedPreferences("saved_missions", MODE_PRIVATE).edit()
            .putString("missions", store.toString())
            .commit()
        if (!saved) {
            Log.e("MainActivity", "Failed to write saved missions")
            showToast("Could not save mission changes")
        }
        return saved
    }

    private fun missionNames(): List<String>? =
        missionStore()?.let { store ->
            store.keys().asSequence().toList().sortedBy { it.lowercase(Locale.US) }
        }

    private fun showSaveMissionDialog() {
        if (waypoints.size < 2) {
            showToast("Add at least 2 waypoints before saving")
            return
        }
        val altitude = etAltitude.text.toString().toFloatOrNull()
        val speed = etSpeed.text.toString().toFloatOrNull()
        if (altitude == null || !altitude.isFinite() || altitude !in 5f..120f ||
            speed == null || !speed.isFinite() || speed !in 1f..15f) {
            showToast("Enter a default altitude of 5–120 m and speed of 1–15 m/s before saving")
            return
        }
        val nameField = EditText(this).apply {
            setText(activeMissionName.orEmpty())
            hint = "Mission name"
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(if (activeMissionName == null) "Save mission" else "Save changes")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (16 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding / 2, padding, 0)
                addView(nameField)
            })
            .setPositiveButton("SAVE", null)
            .setNegativeButton("CANCEL", null)
            .create()
            .apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val name = nameField.text.toString().trim()
                        if (name.isEmpty()) {
                            nameField.error = "Enter a mission name"
                        } else {
                            val store = missionStore() ?: return@setOnClickListener
                            if (store.has(name) && name != activeMissionName) {
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Replace saved mission?")
                                    .setMessage("\"$name\" already exists. Replace it with the current mission?")
                                    .setPositiveButton("REPLACE") { replaceDialog, _ ->
                                        store.put(name, serializeMission())
                                        if (!saveMissionStore(store)) return@setPositiveButton
                                        activeMissionName = name
                                        missionDirty = false
                                        savedMissionSnapshot = serializeMission().toString()
                                        tvMissionState.text = "Mission: Saved \"$name\" (${waypoints.size} waypoints)"
                                        replaceDialog.dismiss()
                                        this@apply.dismiss()
                                        showToast("Saved mission \"$name\"")
                                    }
                                    .setNegativeButton("CANCEL", null)
                                    .show()
                                return@setOnClickListener
                            }
                            store.put(name, serializeMission())
                            if (!saveMissionStore(store)) return@setOnClickListener
                            activeMissionName = name
                            missionDirty = false
                            savedMissionSnapshot = serializeMission().toString()
                            tvMissionState.text = "Mission: Saved \"$name\" (${waypoints.size} waypoints)"
                            dismiss()
                            showToast("Saved mission \"$name\"")
                        }
                    }
                }
                show()
            }
    }

    private fun serializeMission(): JSONObject {
        val mission = JSONObject()
        mission.put("name", activeMissionName.orEmpty())
        mission.put("defaultAltitude", etAltitude.text.toString())
        mission.put("defaultSpeed", etSpeed.text.toString())
        mission.put("finishAction", spFinishAction.selectedItemPosition)
        val wpArray = JSONArray()
        waypoints.forEach { waypoint ->
            val wp = JSONObject()
            wp.put("lat", waypoint.point.latitude)
            wp.put("lng", waypoint.point.longitude)
            wp.put("altitude", waypoint.altitude)
            wp.put("speed", waypoint.speed)
            wp.put("frontLight", waypoint.frontLight?.name)
            val actions = JSONArray()
            waypoint.actions.forEach { action ->
                actions.put(JSONObject().apply {
                    put("type", action.type.name)
                    put("parameter", action.parameter)
                    put("label", action.label)
                })
            }
            wp.put("actions", actions)
            wpArray.put(wp)
        }
        mission.put("waypoints", wpArray)
        return mission
    }

    private fun missionHasUnsavedChanges(): Boolean =
        missionDirty || (activeMissionName != null && savedMissionSnapshot != serializeMission().toString())

    private fun showLoadMissionDialog() {
        val names = missionNames() ?: return
        if (names.isEmpty()) {
            showToast("No saved missions")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Load mission")
            .setItems(names.toTypedArray()) { _, selected ->
                loadMission(names[selected])
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun loadMission(name: String) {
        val store = missionStore() ?: return
        val stored = store.optJSONObject(name)
        if (stored == null) {
            showToast("Saved mission is unavailable or invalid")
            return
        }
        val mission = try {
            decodeSavedMission(stored.toString())
        } catch (error: IllegalArgumentException) {
            Log.e("MainActivity", "Saved mission is invalid", error)
            showToast("Saved mission is invalid; the current mission was not changed")
            return
        }
        if (missionHasUnsavedChanges() && waypoints.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Load saved mission?")
                .setMessage("The current unsaved mission will be replaced.")
                .setPositiveButton("LOAD") { _, _ -> loadMissionConfirmed(name, mission) }
                .setNegativeButton("CANCEL", null)
                .show()
            return
        }
        loadMissionConfirmed(name, mission)
    }

    private fun loadMissionConfirmed(name: String, mission: SavedMissionData) {
        clearWaypoints()
        etAltitude.setText(mission.defaultAltitude)
        etSpeed.setText(mission.defaultSpeed)
        spFinishAction.setSelection(mission.finishAction)

        mission.waypoints.forEach { wp ->
            val planned = PlannedWaypoint(
                point = GeoPoint(wp.lat, wp.lng),
                altitude = wp.altitude,
                speed = wp.speed,
                frontLight = wp.frontLight?.let { LightState.valueOf(it) },
                actions = wp.actions.map {
                    PlannedAction(WaypointActionType.valueOf(it.type), it.parameter, it.label)
                }
            )
            addLoadedWaypoint(planned)
        }
        activeMissionName = name
        missionDirty = false
        savedMissionSnapshot = serializeMission().toString()
        tvMissionState.text = "Mission: Loaded \"$name\" (${waypoints.size} waypoints)"
        showToast("Loaded mission \"$name\"")
        val firstPoint = waypoints.first().point
        mapView.controller.setCenter(GeoPoint(firstPoint.latitude, firstPoint.longitude))
        mapView.controller.setZoom(17.0)
        mapView.invalidate()
    }

    private fun addLoadedWaypoint(planned: PlannedWaypoint) {
        waypoints.add(planned)
        val index = waypoints.size
        val marker = Marker(mapView).apply {
            position = planned.point
            title = "WP $index"
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint_star)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            isDraggable = true
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                override fun onMarkerDragStart(marker: Marker) = Unit
                override fun onMarkerDrag(marker: Marker) {
                    waypoints.getOrNull(index - 1)?.let {
                        waypoints[index - 1] = it.copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                    }
                    redrawPathLine()
                }
                override fun onMarkerDragEnd(marker: Marker) {
                    waypoints.getOrNull(index - 1)?.let {
                        waypoints[index - 1] = it.copy(
                            point = GeoPoint(marker.position.latitude, marker.position.longitude)
                        )
                    }
                    missionDirty = true
                    redrawPathLine()
                }
            })
            setOnMarkerClickListener { _, _ ->
                showWaypointDialog(index - 1)
                true
            }
        }
        waypointMarkers.add(marker)
        mapView.overlays.add(marker)
        redrawPathLine()
    }

    private fun showManageMissionsDialog() {
        val names = missionNames() ?: return
        if (names.isEmpty()) {
            showToast("No saved missions")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Manage missions")
            .setItems(names.toTypedArray()) { _, selected ->
                val name = names[selected]
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setItems(arrayOf("Edit waypoints", "Rename", "Delete")) { _, action ->
                        when (action) {
                            0 -> loadMission(name)
                            1 -> showRenameMissionDialog(name)
                            2 -> confirmDeleteMission(name)
                        }
                    }
                    .setNegativeButton("CANCEL", null)
                    .show()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showRenameMissionDialog(oldName: String) {
        val nameField = EditText(this).apply {
            setText(oldName)
            setSelection(oldName.length)
            hint = "Mission name"
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Rename mission")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (16 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding / 2, padding, 0)
                addView(nameField)
            })
            .setPositiveButton("RENAME", null)
            .setNegativeButton("CANCEL", null)
            .create()
        dialog.apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val newName = nameField.text.toString().trim()
                        if (newName.isEmpty()) {
                            nameField.error = "Enter a mission name"
                        } else {
                            val store = missionStore() ?: return@setOnClickListener
                            val mission = store.optJSONObject(oldName)
                            if (mission != null) {
                                if (newName != oldName) {
                                    if (store.has(newName)) {
                                        nameField.error = "That mission name is already in use"
                                        return@setOnClickListener
                                    }
                                    val hadUnsavedChanges = activeMissionName == oldName &&
                                        missionHasUnsavedChanges()
                                    store.put(newName, mission)
                                    store.remove(oldName)
                                    if (!saveMissionStore(store)) return@setOnClickListener
                                    if (activeMissionName == oldName) {
                                        activeMissionName = newName
                                        missionDirty = hadUnsavedChanges
                                        if (!hadUnsavedChanges) {
                                            savedMissionSnapshot = serializeMission().toString()
                                        }
                                    }
                                    showToast("Renamed \"$oldName\" to \"$newName\"")
                                }
                                dismiss()
                            }
                        }
                    }
                }
                show()
            }
    }

    private fun confirmDeleteMission(name: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete mission")
            .setMessage("Delete \"$name\"? This cannot be undone.")
            .setPositiveButton("DELETE") { _, _ ->
                val store = missionStore() ?: return@setPositiveButton
                store.remove(name)
                if (!saveMissionStore(store)) return@setPositiveButton
                if (activeMissionName == name) {
                    activeMissionName = null
                    savedMissionSnapshot = null
                    missionDirty = true
                }
                showToast("Deleted mission \"$name\"")
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun redrawPathLine() {
        pathLine?.let { mapView.overlays.remove(it) }
        pathLine = null
        if (waypoints.size >= 2) {
            pathLine = Polyline(mapView).apply {
                setPoints(waypoints.map { it.point })
                outlinePaint.color = Color.parseColor("#1A73E8")
                outlinePaint.strokeWidth = 6f
            }
            mapView.overlays.add(pathLine)
        }
        updateRouteDistances()
        mapView.invalidate()
    }

    private fun updateRouteDistances() {
        val legs = waypoints.zipWithNext { from, to ->
            from.point.distanceToAsDouble(to.point)
        }
        routeDistancePanel.visibility = if (legs.isEmpty()) View.GONE else View.VISIBLE
        val text = formatRouteDistances(legs, displaySettings)
        tvRouteDistanceTotal.text = text.total
        tvRouteDistanceLegs.text = text.legs
    }

    private fun showWaypointDialog(waypointIndex: Int) {
        val waypoint = waypoints[waypointIndex]
        val actions = waypoint.actions.toMutableList()
        val padding = (16 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
        }
        fun label(text: String) {
            content.addView(TextView(this).apply { this.text = text })
        }
        fun numberField(value: Float): EditText = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(value.toString())
            content.addView(this)
        }

        label("Location: ${waypoint.point.latitude}, ${waypoint.point.longitude}")
        label("Altitude (m, 5–120)")
        val altitude = numberField(waypoint.altitude ?: defaultAltitude())
        label("Speed to next waypoint (m/s, 1–15)")
        val speed = numberField(waypoint.speed ?: defaultSpeed())
        label("Front light on arrival (requires phone connection)")
        val light = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("No light change", "Front light OFF", "Front light ON")
            )
            setSelection(when (waypoint.frontLight) {
                null -> 0
                LightState.OFF -> 1
                LightState.ON -> 2
            })
        }
        content.addView(light)
        label("Onboard actions (in order)")
        val actionList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(actionList)
        fun refreshActions() {
            actionList.removeAllViews()
            actions.forEachIndexed { index, action ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(TextView(this).apply {
                    text = "${index + 1}. ${action.label}"
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
                row.addView(Button(this).apply {
                    text = "Remove"
                    setOnClickListener {
                        actions.removeAt(index)
                        refreshActions()
                    }
                })
                actionList.addView(row)
            }
        }
        refreshActions()
        content.addView(Button(this).apply {
            text = "Add action"
            setOnClickListener {
                if (actions.size >= 15) {
                    showToast("A waypoint can have at most 15 onboard actions")
                    return@setOnClickListener
                }
                val options = arrayOf("Stay", "Take photo", "Start recording", "Stop recording")
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Add waypoint action")
                    .setItems(options) { _, selected ->
                        if (selected == 0) {
                            val durations = (1..6).map { "$it second(s)" }.toTypedArray()
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Stay duration")
                                .setItems(durations) { _, duration ->
                                    val seconds = duration + 1
                                    actions.add(PlannedAction(WaypointActionType.STAY, seconds * 1000, "Stay $seconds s"))
                                    refreshActions()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        } else {
                            val type = when (selected) {
                                1 -> WaypointActionType.START_TAKE_PHOTO
                                2 -> WaypointActionType.START_RECORD
                                else -> WaypointActionType.STOP_RECORD
                            }
                            actions.add(PlannedAction(type, 0, options[selected]))
                            refreshActions()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("Waypoint ${waypointIndex + 1}")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Delete", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newAltitude = altitude.text.toString().toFloatOrNull()
            val newSpeed = speed.text.toString().toFloatOrNull()
            if (newAltitude == null || !newAltitude.isFinite() || newAltitude !in 5f..120f) {
                altitude.error = "Enter an altitude from 5 to 120 m"
            } else if (newSpeed == null || !newSpeed.isFinite() || newSpeed !in 1f..15f) {
                speed.error = "Enter a speed from 1 to 15 m/s"
            } else {
                waypoint.altitude = newAltitude
                waypoint.speed = newSpeed
                waypoint.actions = actions.toList()
                waypoint.frontLight = when (light.selectedItemPosition) {
                    1 -> LightState.OFF
                    2 -> LightState.ON
                    else -> null
                }
                missionDirty = true
                dialog.dismiss()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (waypoints.size <= 2) {
                showToast("A mission needs at least 2 waypoints")
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Delete waypoint ${waypointIndex + 1}?")
                    .setMessage("Remove this waypoint from the mission?")
                    .setPositiveButton("DELETE") { _, _ ->
                        removeWaypoint(waypointIndex)
                        dialog.dismiss()
                    }
                    .setNegativeButton("CANCEL", null)
                    .show()
            }
        }
    }

    private fun defaultAltitude(): Float =
        etAltitude.text.toString().toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(5f, 120f) ?: 30f

    private fun defaultSpeed(): Float =
        etSpeed.text.toString().toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(1f, 15f) ?: 5f

    private fun uploadAndStartMission() {
        val op = getWaypointOperator()
        if (op == null) {
            showToast("Drone not connected!")
            return
        }
        if (waypoints.size < 2) {
            showToast("Tap the map to add at least 2 waypoints first.")
            return
        }
        val alt = defaultAltitude()
        val speed = defaultSpeed()
        val maxSpeed = maxOf(speed, waypoints.maxOf { it.speed ?: speed }, 2f)
        val lightActions = waypoints.map { it.frontLight }

        val builder = WaypointMission.Builder()
            .autoFlightSpeed(speed)
            .maxFlightSpeed(maxSpeed)
            .flightPathMode(WaypointMissionFlightPathMode.NORMAL)
            .headingMode(WaypointMissionHeadingMode.AUTO)
            .finishedAction(
                when (spFinishAction.selectedItemPosition) {
                    1 -> WaypointMissionFinishedAction.AUTO_LAND
                    2 -> WaypointMissionFinishedAction.NO_ACTION
                    else -> WaypointMissionFinishedAction.GO_HOME
                }
            )
            .gotoFirstWaypointMode(WaypointMissionGotoWaypointMode.SAFELY)

        waypoints.forEachIndexed { index, planned ->
            val waypoint = Waypoint(planned.point.latitude, planned.point.longitude, planned.altitude ?: alt)
            planned.speed?.let { waypoint.speed = it }
            if (planned.actions.isNotEmpty()) waypoint.actionTimeoutInSeconds = 180
            planned.actions.forEach {
                if (!waypoint.addAction(WaypointAction(it.type, it.parameter))) {
                    showToast("Could not add an action to waypoint ${index + 1}")
                    return
                }
            }
            builder.addWaypoint(waypoint)
        }

        val mission = builder.build()
        val loadErr = op.loadMission(mission)
        if (loadErr != null) {
            showToast("Load failed: ${loadErr.description}")
            return
        }
        uploadedFrontLightActions = lightActions

        tvMissionState.text = "Mission: Uploading to Mavic Pro..."
        op.uploadMission { uploadErr ->
            runOnUiThread {
                if (uploadErr != null) {
                    tvMissionState.text = "Mission: Upload failed"
                    showToast("Upload failed: ${uploadErr.description}")
                } else {
                    tvMissionState.text = "Mission: Starting autonomous flight..."
                    op.startMission { startErr ->
                        runOnUiThread {
                            if (startErr == null) {
                                isPaused = false
                                btnPause.text = "Pause"
                                showToast("Mission Started!")
                            } else {
                                showToast("Start failed: ${startErr.description}")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun toggleSimulator() {
        val fc = getFlightController()
        if (fc == null) {
            showToast("Connect Mavic Pro first to use simulator")
            return
        }
        val sim = fc.simulator ?: return
        if (!isSimulatorOn) {
            val startLat = if (isValidLatLng(droneLat, droneLng)) droneLat else 34.0007
            val startLng = if (isValidLatLng(droneLat, droneLng)) droneLng else -81.0348
            val data = InitializationData.createInstance(
                LocationCoordinate2D(startLat, startLng), 10, 10
            )
            sim.start(data) { err ->
                runOnUiThread {
                    if (err == null) {
                        isSimulatorOn = true
                        btnSimulator.text = "Sim: ON"
                        showToast("Simulator ON (props will NOT spin)")
                    } else {
                        showToast("Sim start error: ${err.description}")
                    }
                }
            }
        } else {
            sim.stop { err ->
                runOnUiThread {
                    if (err == null) {
                        isSimulatorOn = false
                        btnSimulator.text = "Sim: OFF"
                        showToast("Simulator OFF. Restart drone before real flight.")
                    } else {
                        showToast("Sim stop error: ${err.description}")
                    }
                }
            }
        }
    }

    private fun checkAndRequestPermissions() {
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            registerDjiSdk()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun registerDjiSdk() {
        try {
            if (requiredPermissions.any {
                    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }) {
                tvConnectionStatus.text = "Permissions required to connect to DJI"
                return
            }
            (application as MApplication).registerSdkIfNeeded(sdkListener)
        } catch (error: Exception) {
            reportDjiSdkError(error)
        } catch (error: LinkageError) {
            reportDjiSdkError(error)
        }
    }

    private fun reportDjiSdkError(error: Throwable) {
        Log.e("MainActivity", "DJI SDK registration failed", error)
        val loaderStatus = if (MApplication.sdkClassLoaderError == null) {
            "class loader installer returned; SDK loading not verified"
        } else {
            "class loader installation failed; see diagnostic"
        }
        tvConnectionStatus.text =
            "DJI SDK error: ${error.message ?: error::class.java.simpleName} ($loaderStatus)"
    }

    private fun attachMissionListener() {
        getWaypointOperator()?.addListener(object : WaypointMissionOperatorListener {
            override fun onDownloadUpdate(event: WaypointMissionDownloadEvent) {}
            override fun onUploadUpdate(event: WaypointMissionUploadEvent) {
                val progress = event.progress
                if (progress != null) {
                    runOnUiThread {
                        tvMissionState.text =
                            "Uploading WP ${progress.uploadedWaypointIndex + 1}/${progress.totalWaypointCount}"
                    }
                }
            }

            override fun onExecutionUpdate(event: WaypointMissionExecutionEvent) {
                val progress = event.progress
                if (progress != null) {
                    runOnUiThread {
                        tvMissionState.text =
                            "Flying -> WP ${progress.targetWaypointIndex + 1} (${event.currentState.name})"
                    }
                    if (progress.isWaypointReached) {
                        executeWaypointFrontLightAction(progress.targetWaypointIndex)
                    }
                }
            }

            override fun onExecutionStart() {
                executedWaypointLightActions.clear()
                runOnUiThread { tvMissionState.text = "Mission: Flying!" }
            }

            override fun onExecutionFinish(error: DJIError?) {
                runOnUiThread {
                    isPaused = false
                    btnPause.text = "Pause"
                    tvMissionState.text = if (error == null) {
                        "Mission: Complete!"
                    } else {
                        "Mission ended: ${error.description}"
                    }
                }
            }
        })
    }

    private fun attachTelemetryListeners() {
        val aircraft = DJISDKManager.getInstance().product as? Aircraft ?: return

        aircraft.battery?.setStateCallback { state: BatteryState ->
            val percentage = state.chargeRemainingInPercent
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                batteryPercent = percentage.takeIf { it in 0..100 } ?: -1
                updateTelemetry()
                updateFlightWarning()
            }
        }

        aircraft.flightController?.setStateCallback { state ->
            val loc = state.aircraftLocation
            val alt = loc.altitude.toDouble()
            val spd = kotlin.math.sqrt(
                (state.velocityX * state.velocityX + state.velocityY * state.velocityY).toDouble()
            )
            val lat = loc.latitude
            val lng = loc.longitude
            val satellites = state.satelliteCount
            val reportedHome = state.homeLocation
            val home = if (state.isHomeLocationSet && reportedHome != null &&
                isValidLatLng(reportedHome.latitude, reportedHome.longitude)) {
                GeoPoint(reportedHome.latitude, reportedHome.longitude)
            } else null

            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                droneLat = lat
                droneLng = lng
                lastAltitude = alt.takeIf { it.isFinite() }
                lastSpeed = spd.takeIf { it.isFinite() }
                lastSatelliteCount = satellites.takeIf { it >= 0 }
                homePoint = home
                lastPosition = if (isValidLatLng(lat, lng)) GeoPoint(lat, lng) else null
                updateTelemetry()
                val warned = updateFlightWarning()
                if (!warned) speakFeedback()

                lastPosition?.let { pos ->
                    if (droneMarker == null) {
                        droneMarker = Marker(mapView).apply {
                            position = pos
                            title = "Mavic Pro"
                            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_drone_pitchfork)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        }
                        mapView.overlays.add(droneMarker)
                        if (!selectingHomeOnMap) mapView.controller.animateTo(pos)
                    } else {
                        droneMarker?.position = pos
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (!selectingHomeOnMap && displaySettings.autoZoom && home != null &&
                        home.distanceToAsDouble(pos) > 1.0 &&
                        kotlin.math.abs(home.longitude - pos.longitude) <= 180.0 &&
                        (lastAutoZoomAt == 0L || now - lastAutoZoomAt >= 15000L)) {
                        mapView.zoomToBoundingBox(BoundingBox.fromGeoPoints(listOf(home, pos)), true, 80)
                        lastAutoZoomAt = now
                    }
                } ?: run {
                    droneMarker?.let { mapView.overlays.remove(it) }
                    droneMarker = null
                }
                updateHomeOverlays()
            }
        }
    }

    private fun getFlightController(): FlightController? {
        return (DJISDKManager.getInstance().product as? Aircraft)?.flightController
    }

    private fun executeWaypointFrontLightAction(waypointIndex: Int) {
        if (!executedWaypointLightActions.add(waypointIndex)) return
        val targetState = uploadedFrontLightActions.getOrNull(waypointIndex) ?: return
        val fc = getFlightController()
        if (fc == null) {
            runOnUiThread {
                showToast("WP ${waypointIndex + 1}: drone not connected for light action")
            }
            return
        }

        val enabled = targetState == LightState.ON
        fc.getLEDsEnabledSettings(object : CommonCallbacks.CompletionCallbackWith<LEDsSettings> {
            override fun onSuccess(current: LEDsSettings) {
                val settings = LEDsSettings.Builder()
                    .frontLEDsOn(enabled)
                    .rearLEDsOn(current.areRearLEDsOn())
                    .statusIndicatorOn(current.isStatusIndicatorOn)
                    .beaconsOn(current.areBeaconsOn())
                    .build()
                fc.setLEDsEnabledSettings(settings) { error ->
                    runOnUiThread {
                        if (error == null) {
                            showToast("WP ${waypointIndex + 1}: front light ${if (enabled) "ON" else "OFF"}")
                        } else {
                            showToast("WP ${waypointIndex + 1}: light action failed: ${error.description}")
                        }
                    }
                }
            }

            override fun onFailure(error: DJIError) {
                runOnUiThread {
                    showToast("WP ${waypointIndex + 1}: light action failed: ${error.description}")
                }
            }
        })
    }

    private fun getWaypointOperator(): WaypointMissionOperator? {
        return DJISDKManager.getInstance().missionControl?.waypointMissionOperator
    }

    private fun isValidLatLng(lat: Double, lng: Double): Boolean {
        return lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        activityVisible = true
        mapView.onResume()
        startControllerLocationUpdates()
        locationHandler.removeCallbacks(locationRefresh)
        locationHandler.post(locationRefresh)
    }

    override fun onPause() {
        activityVisible = false
        speech?.stop()
        locationHandler.removeCallbacks(locationRefresh)
        try {
            locationManager.removeUpdates(controllerLocationListener)
        } catch (error: SecurityException) {
            Log.w("MainActivity", "Could not stop phone GPS updates", error)
        }
        controllerLocation = null
        updateControllerMarker()
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        (application as MApplication).removeSdkListener(sdkListener)
        speech?.stop()
        speech?.shutdown()
        speech = null
        speechReady = false
        super.onDestroy()
    }
}
