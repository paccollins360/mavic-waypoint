package com.mavicwaypoint

import android.Manifest
import android.annotation.SuppressLint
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
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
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
import com.mavicwaypoint.mission.MissionHomeMode
import com.mavicwaypoint.mission.SavedAction
import com.mavicwaypoint.mission.SavedMission
import com.mavicwaypoint.mission.SavedMissionHome
import com.mavicwaypoint.mission.SavedWaypoint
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
import java.util.Locale
import java.lang.reflect.Proxy

class MainActivity : AppCompatActivity() {

    private lateinit var tvConnectionStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var tvMissionState: TextView
    private lateinit var mapCompass: MapCompassView
    private lateinit var mapView: MapView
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
    private lateinit var tvControllerHomeStatus: TextView
    private lateinit var btnMissionHome: Button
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
    private var lastHomePoint: GeoPoint? = null
    private var lastPosition: GeoPoint? = null
    private var lastAltitude: Double? = null
    private var lastSpeed: Double? = null
    private var lastSatelliteCount: Int? = null
    private var uplinkQuality: Int? = null
    private var downlinkQuality: Int? = null
    private var linkGeneration = 0
    private var flightConnectionGeneration = 0
    private val locationHandler = Handler(Looper.getMainLooper())
    private val locationManager by lazy { getSystemService(LOCATION_SERVICE) as LocationManager }
    private var locationUpdatesRegistered = false
    private var controllerFix: ControllerLocationFix? = null
    private var controllerMarker: Marker? = null
    private var missionHomeMarker: Marker? = null
    private var missionHome = SavedMissionHome()
    private var placingMissionHome = false
    private var trackingControllerHome = false
    private var controllerHomeMissionEnded = false
    private var homeUpdateInFlight = false
    private var homeUpdateGeneration = 0
    private var lastControllerHome: ControllerLocationFix? = null
    private var lastHomeAttemptMs = 0L
    private var missionStartPending = false

    private val controllerLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = acceptControllerLocation(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
                !locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                clearControllerLocation()
            }
        }
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val controllerLocationExpiry = Runnable { clearControllerLocation() }
    private val controllerHomeTick = object : Runnable {
        override fun run() {
            if (!activityVisible || !trackingControllerHome) return
            updateDynamicHome()
            locationHandler.postDelayed(this, 5_000L)
        }
    }

    private data class PlannedWaypoint(
        var point: GeoPoint,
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
    private var isMapExpanded = true

    private val sdkListener = object : MApplication.SdkListener {
        override fun onStatus(message: String) {
            tvConnectionStatus.text = message
            if (message == "Aircraft disconnected") {
                flightConnectionGeneration++
                homeUpdateGeneration++
                homeUpdateInFlight = false
                missionStartPending = false
                if (trackingControllerHome) {
                    lastControllerHome = null
                    lastHomeAttemptMs = 0L
                    showControllerHomeStatus("Controller home NOT updating: aircraft disconnected")
                }
                batteryPercent = -1
                homePoint = null
                lastPosition = null
                lastAltitude = null
                lastSpeed = null
                lastSatelliteCount = null
                uplinkQuality = null
                downlinkQuality = null
                linkGeneration++
                mapCompass.heading = null
                mapCompass.contentDescription = getString(R.string.aircraft_heading_unavailable)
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
                updateTelemetry()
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
        mapCompass = findViewById(R.id.mapCompass)
        mapView = findViewById(R.id.mapView)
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
        tvControllerHomeStatus = findViewById(R.id.tvControllerHomeStatus)
        btnMissionHome = findViewById(R.id.btnMissionHome)
        displaySettings = FlightDisplaySettings.load(this)

        setupMap()
        setupButtons()
        isMapExpanded = savedInstanceState?.getBoolean("map_expanded", true) ?: true
        updateMissionControlsVisibility()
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
                if (placingMissionHome) {
                    if (!isValidLatLng(p.latitude, p.longitude)) {
                        showToast("Choose a valid home point")
                    } else {
                        missionHome = SavedMissionHome(MissionHomeMode.FIXED, p.latitude, p.longitude)
                        placingMissionHome = false
                        updateMissionHomeDisplay()
                        showToast("Mission home selected; it will be applied before upload")
                    }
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

    @SuppressLint("MissingPermission")
    private fun startControllerLocationUpdates() {
        if (locationUpdatesRegistered) return
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            if (trackingControllerHome) showControllerHomeStatus("Controller home NOT updating: location permission denied")
            return
        }
        val providers = locationManager.getProviders(false).filter {
            it == LocationManager.NETWORK_PROVIDER || (fine && it == LocationManager.GPS_PROVIDER)
        }
        providers.forEach { provider ->
            try {
                locationManager.requestLocationUpdates(provider, 2_000L, 0f, controllerLocationListener, Looper.getMainLooper())
                locationUpdatesRegistered = true
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.getLastKnownLocation(provider)?.let { acceptControllerLocation(it) }
                }
            } catch (error: SecurityException) {
                Log.w("MainActivity", "Controller location permission unavailable for $provider", error)
            } catch (error: IllegalArgumentException) {
                Log.w("MainActivity", "Controller location provider unavailable: $provider", error)
            }
        }
        if (!locationUpdatesRegistered && trackingControllerHome) {
            showControllerHomeStatus("Controller home NOT updating: location provider unavailable")
        }
    }

    private fun acceptControllerLocation(location: Location) {
        if (!activityVisible || !location.hasAccuracy()) return
        val fix = ControllerLocationFix(
            location.latitude, location.longitude, location.accuracy,
            location.elapsedRealtimeNanos / 1_000_000L
        )
        val now = SystemClock.elapsedRealtime()
        if (!fix.isUsable(now) || fix.elapsedRealtimeMs <= (controllerFix?.elapsedRealtimeMs ?: 0L)) return
        controllerFix = fix
        val point = GeoPoint(fix.latitude, fix.longitude)
        if (controllerMarker == null) {
            controllerMarker = Marker(mapView).apply {
                title = "Controller phone location (not necessarily aircraft home)"
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_controller_location)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            mapView.overlays.add(controllerMarker)
        }
        controllerMarker?.position = point
        mapView.invalidate()
        locationHandler.removeCallbacks(controllerLocationExpiry)
        locationHandler.postDelayed(controllerLocationExpiry, CONTROLLER_LOCATION_MAX_AGE_MS - (now - fix.elapsedRealtimeMs))
        if (trackingControllerHome) updateDynamicHome()
    }

    private fun currentControllerFix(): ControllerLocationFix? =
        controllerFix?.takeIf { it.isUsable(SystemClock.elapsedRealtime()) }

    private fun clearControllerLocation() {
        controllerFix = null
        controllerMarker?.let { mapView.overlays.remove(it) }
        controllerMarker = null
        if (trackingControllerHome) showControllerHomeStatus("Controller home NOT updating: phone location unavailable")
        mapView.invalidate()
    }

    private fun stopControllerLocationUpdates() {
        locationHandler.removeCallbacks(controllerLocationExpiry)
        locationHandler.removeCallbacks(controllerHomeTick)
        if (locationUpdatesRegistered) {
            try {
                locationManager.removeUpdates(controllerLocationListener)
            } catch (error: SecurityException) {
                Log.w("MainActivity", "Controller location permission revoked", error)
            }
            locationUpdatesRegistered = false
        }
        clearControllerLocation()
    }

    private fun showMissionHomeDialog() {
        val options = mutableListOf("Use aircraft home", "Set fixed home on map", "Follow controller phone")
        if (trackingControllerHome) options.add("Stop active controller-home updates")
        AlertDialog.Builder(this)
            .setTitle("Mission return-to-home point")
            .setItems(options.toTypedArray()) { _, selected ->
                when (selected) {
                    0 -> {
                        placingMissionHome = false
                        missionHome = SavedMissionHome()
                        updateMissionHomeDisplay()
                    }
                    1 -> {
                        placingMissionHome = true
                        showToast("Tap the map to select the mission home point")
                    }
                    2 -> {
                        placingMissionHome = false
                        missionHome = SavedMissionHome(MissionHomeMode.CONTROLLER)
                        updateMissionHomeDisplay()
                        AlertDialog.Builder(this)
                            .setTitle("Controller-following home")
                            .setMessage("Uses this phone's location, not the controller's own GPS. " +
                                "Updates require the app in the foreground, accurate phone GPS and a connected aircraft. " +
                                "If updates stop, the aircraft keeps its last accepted home point. " +
                                "Check DJI's reported home point before relying on return-to-home.")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    3 -> AlertDialog.Builder(this)
                        .setMessage("Stop updating the aircraft home point? An in-flight update may still finish; " +
                            "the aircraft retains its last accepted home point.")
                        .setPositiveButton("Stop updates") { _, _ ->
                            stopControllerHomeTracking()
                            showToast("Controller-home updates stopped; aircraft retains its last home point")
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateMissionHomeDisplay() {
        btnMissionHome.text = when (missionHome.mode) {
            MissionHomeMode.AIRCRAFT -> "HOME: DRONE"
            MissionHomeMode.FIXED -> "HOME: FIXED"
            MissionHomeMode.CONTROLLER -> "HOME: RC"
        }
        missionHomeMarker?.let { mapView.overlays.remove(it) }
        missionHomeMarker = null
        val latitude = missionHome.latitude
        val longitude = missionHome.longitude
        if (missionHome.mode == MissionHomeMode.FIXED && latitude != null && longitude != null) {
            missionHomeMarker = Marker(mapView).apply {
                position = GeoPoint(latitude, longitude)
                title = "Selected mission home (not applied until upload)"
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_mission_home)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            mapView.overlays.add(missionHomeMarker)
        }
        mapView.invalidate()
    }

    private fun showControllerHomeStatus(message: String) {
        tvControllerHomeStatus.text = message
        tvControllerHomeStatus.visibility = View.VISIBLE
    }

    private fun requestAircraftHome(latitude: Double, longitude: Double, completion: (DJIError?) -> Unit) {
        val fc = getFlightController() ?: run {
            showToast("Aircraft disconnected; home point not set")
            missionStartPending = false
            showControllerHomeStatus("Home point NOT updated: aircraft disconnected")
            return
        }
        if (homeUpdateInFlight) {
            showToast("Waiting for the previous home point update")
            return
        }
        homeUpdateInFlight = true
        val generation = ++homeUpdateGeneration
        locationHandler.postDelayed({
            if (homeUpdateInFlight && generation == homeUpdateGeneration) {
                showControllerHomeStatus("Home update unconfirmed; check aircraft home in DJI")
            }
        }, 15_000L)
        fc.setHomeLocation(LocationCoordinate2D(latitude, longitude),
            object : CommonCallbacks.CompletionCallback<DJIError> {
                override fun onResult(error: DJIError?) {
                    runOnUiThread {
                        if (isDestroyed || generation != homeUpdateGeneration) return@runOnUiThread
                        homeUpdateInFlight = false
                        completion(error)
                    }
                }
            })
    }

    private fun updateDynamicHome() {
        if (!trackingControllerHome || !activityVisible || homeUpdateInFlight) return
        if (getFlightController() == null) {
            showControllerHomeStatus("Controller home NOT updating: aircraft disconnected")
            return
        }
        val fix = currentControllerFix()
        if (fix == null || !fix.isUsableForHome(SystemClock.elapsedRealtime())) {
            showControllerHomeStatus("Controller home NOT updating: phone GPS needs 25 m accuracy")
            return
        }
        val now = SystemClock.elapsedRealtime()
        val previous = lastControllerHome
        val distance = previous?.let {
            GeoPoint(it.latitude, it.longitude).distanceToAsDouble(GeoPoint(fix.latitude, fix.longitude))
        }
        if (!shouldUpdateControllerHome(now, lastHomeAttemptMs, distance)) {
            if (distance != null && distance < CONTROLLER_HOME_MIN_DISTANCE_METERS) {
                showControllerHomeStatus("Controller home following phone GPS")
            }
            return
        }
        lastHomeAttemptMs = now
        requestAircraftHome(fix.latitude, fix.longitude) { error ->
            if (!trackingControllerHome) return@requestAircraftHome
            if (error == null) {
                lastControllerHome = fix
                showControllerHomeStatus("Controller home following phone GPS")
            } else {
                showControllerHomeStatus("Controller home NOT updated: ${error.description}")
            }
        }
    }

    private fun updateHomeOverlays() {
        val home = homePoint
        if (home == null) {
            safeArea?.let { mapView.overlays.remove(it) }
            homeLine?.let { mapView.overlays.remove(it) }
            safeArea = null
            homeLine = null
            lastHomePoint = null
        } else {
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
        mapView.invalidate()
    }

    private fun updateTelemetry() {
        val battery = if (batteryPercent >= 0) "$batteryPercent%" else "--"
        val satellites = lastSatelliteCount?.toString() ?: "--"
        val uplink = uplinkQuality?.let { "$it%" } ?: "--"
        val downlink = downlinkQuality?.let { "$it%" } ?: "--"
        val altitude = lastAltitude?.let {
            String.format(Locale.US, "%.1f %s", displaySettings.distance(it), displaySettings.distanceUnit)
        } ?: "--"
        val speed = lastSpeed?.let {
            String.format(Locale.US, "%.1f %s", displaySettings.speed(it), displaySettings.speedUnit)
        } ?: "--"
        val position = lastPosition
        val coordinates = if (displaySettings.showCoordinates && position != null) {
            String.format(Locale.US, "  |  %.5f, %.5f", position.latitude, position.longitude)
        } else ""
        tvTelemetry.text = "GPS $satellites  |  RC $uplink  |  HD $downlink  |  BAT $battery  |  ALT $altitude  |  SPD $speed$coordinates"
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
        findViewById<Button>(R.id.btnLocateController).setOnClickListener {
            val fix = currentControllerFix()
            if (fix == null) {
                showToast("Controller phone location unavailable; check location permission and GPS")
            } else {
                mapView.controller.animateTo(GeoPoint(fix.latitude, fix.longitude))
            }
        }
        btnMissionHome.setOnClickListener { showMissionHomeDialog() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }

        findViewById<Button>(R.id.btnMissions).setOnClickListener {
            showMissionsDialog()
        }

        findViewById<Button>(R.id.btnMenu).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add("Saved missions")
                menu.add("Center aircraft")
                menu.add("Clear waypoints")
                menu.add(if (isMapExpanded) "Show controls" else "Map only")
                menu.add("Toggle simulator")
                menu.add("Sensors State")
                menu.add("Unlocking License List")
                menu.add("Return to home")
                setOnMenuItemClickListener { item ->
                    when (item.title) {
                        "Saved missions" -> showMissionsDialog()
                        "Center aircraft" -> findViewById<Button>(R.id.btnLocate).performClick()
                        "Clear waypoints" -> clearWaypoints()
                        "Map only", "Show controls" -> btnToggleMap.performClick()
                        "Toggle simulator" -> toggleSimulator()
                        "Sensors State" -> showSensorsDialog()
                        "Unlocking License List" -> showUnlockingLicenseDialog()
                        "Return to home" -> findViewById<Button>(R.id.btnRth).performClick()
                    }
                    true
                }
                show()
            }
        }

        btnToggleMap.setOnClickListener {
            isMapExpanded = !isMapExpanded
            updateMissionControlsVisibility()
        }

        findViewById<Button>(R.id.btnNorth).setOnClickListener {
            mapView.mapOrientation = 0f
        }

        findViewById<Button>(R.id.btnLayers).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                MapSource.values().forEach { menu.add(it.label) }
                setOnMenuItemClickListener { item ->
                    val source = MapSource.values().firstOrNull { it.label == item.title }
                    if (source != null) {
                        val token = getSharedPreferences("mapbox", MODE_PRIVATE)
                            .getString("public_token", "").orEmpty()
                        if (source == MapSource.MAPBOX && !isMapboxPublicToken(token)) {
                            showToast("Add a Mapbox public token in Settings first")
                        } else {
                            displaySettings = displaySettings.copy(mapSource = source)
                            displaySettings.save(this@MainActivity)
                            applyMapSource()
                        }
                    }
                    true
                }
                show()
            }
        }

        findViewById<Button>(R.id.btnLocate).setOnClickListener {
            if (isValidLatLng(droneLat, droneLng)) {
                mapView.controller.animateTo(GeoPoint(droneLat, droneLng))
                mapView.controller.setZoom(18.0)
            } else {
                showToast("Waiting for drone GPS lock...")
            }
        }

        findViewById<Button>(R.id.btnLocateHome).setOnClickListener {
            val home = homePoint
            if (home == null) {
                showToast("Home point unavailable")
            } else {
                mapView.controller.animateTo(home)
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
                    if (err == null && trackingControllerHome) controllerHomeMissionEnded = true
                    showToast(if (err == null) "Mission Stopped" else "Stop error: ${err.description}")
                }
            }
        }

        findViewById<Button>(R.id.btnClear).setOnClickListener {
            clearWaypoints()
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
        refreshWaypointMarkers()
    }

    private fun refreshWaypointMarkers() {
        waypointMarkers.forEach { mapView.overlays.remove(it) }
        waypointMarkers.clear()
        waypoints.forEachIndexed { index, waypoint ->
            val marker = Marker(mapView).apply {
                position = waypoint.point
                title = "WP ${index + 1}"
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint_star)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setDraggable(true)
                setOnMarkerClickListener { _, _ ->
                    showWaypointDialog(index)
                    true
                }
                setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDragStart(marker: Marker) {}
                    override fun onMarkerDrag(marker: Marker) {}
                    override fun onMarkerDragEnd(marker: Marker) {
                        waypoint.point = marker.position
                        redrawPathLine()
                        mapView.invalidate()
                    }
                })
            }
            waypointMarkers.add(marker)
            mapView.overlays.add(marker)
        }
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
        tvMissionState.text = "Mission: Cleared. Tap map to add waypoints."
        mapView.invalidate()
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
            .setNeutralButton("Remove", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("Remove waypoint ${waypointIndex + 1}?")
                .setPositiveButton("Remove") { _, _ ->
                    waypoints.removeAt(waypointIndex)
                    refreshWaypointMarkers()
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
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
                dialog.dismiss()
            }
        }
    }

    private fun defaultAltitude(): Float =
        etAltitude.text.toString().toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(5f, 120f) ?: 30f

    private fun defaultSpeed(): Float =
        etSpeed.text.toString().toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(1f, 15f) ?: 5f

    private fun currentMission(): SavedMission = SavedMission(
        altitude = defaultAltitude(),
        speed = defaultSpeed(),
        finishAction = spFinishAction.selectedItemPosition,
        home = missionHome,
        waypoints = waypoints.map { waypoint ->
            SavedWaypoint(
                latitude = waypoint.point.latitude,
                longitude = waypoint.point.longitude,
                altitude = waypoint.altitude,
                speed = waypoint.speed,
                actions = waypoint.actions.map { SavedAction(it.type.name, it.parameter) },
                frontLight = waypoint.frontLight
            )
        }
    )

    private fun showMissionsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Missions")
            .setItems(arrayOf("Save current mission", "Load mission", "Delete saved mission")) { _, choice ->
                when (choice) {
                    0 -> showSaveMissionDialog()
                    1 -> chooseSavedMission(delete = false)
                    2 -> chooseSavedMission(delete = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSaveMissionDialog() {
        val name = EditText(this).apply {
            hint = "Mission name"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Save mission")
            .setView(name)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val missionName = name.text.toString().trim()
            if (missionName.isEmpty()) {
                name.error = "Enter a mission name"
                return@setOnClickListener
            }
            val preferences = getSharedPreferences("saved_missions", MODE_PRIVATE)
            fun save() {
                val encoded = try {
                    currentMission().encode()
                } catch (error: IllegalArgumentException) {
                    showToast("Cannot save mission: ${error.message}")
                    return
                }
                if (preferences.edit().putString(missionName, encoded).commit()) {
                    dialog.dismiss()
                    showToast("Mission saved")
                } else {
                    showToast("Could not save mission")
                }
            }
            if (preferences.contains(missionName)) {
                AlertDialog.Builder(this)
                    .setMessage("Replace saved mission \"$missionName\"?")
                    .setPositiveButton("Replace") { _, _ -> save() }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                save()
            }
        }
    }

    private fun chooseSavedMission(delete: Boolean) {
        val preferences = getSharedPreferences("saved_missions", MODE_PRIVATE)
        val names = preferences.all.keys.sorted().toTypedArray()
        if (names.isEmpty()) {
            showToast("No saved missions")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(if (delete) "Delete mission" else "Load mission")
            .setItems(names) { _, selected ->
                val name = names[selected]
                val message = if (delete) "Delete \"$name\"?" else
                    "Load \"$name\" and replace the current mission? Unsaved edits will be lost."
                AlertDialog.Builder(this)
                    .setMessage(message)
                    .setPositiveButton(if (delete) "Delete" else "Load") { _, _ ->
                        if (delete) {
                            if (preferences.edit().remove(name).commit()) showToast("Mission deleted")
                            else showToast("Could not delete mission")
                        } else {
                            val raw = preferences.all[name] as? String
                            val mission = try {
                                requireNotNull(raw) { "Saved mission is missing or invalid" }
                                SavedMission.decode(raw)
                            } catch (error: IllegalArgumentException) {
                                showToast("Could not load mission: ${error.message}")
                                return@setPositiveButton
                            }
                            loadMission(mission)
                            showToast("Mission loaded")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadMission(mission: SavedMission) {
        val loaded = mission.waypoints.map { waypoint ->
            PlannedWaypoint(
                point = GeoPoint(waypoint.latitude, waypoint.longitude),
                altitude = waypoint.altitude,
                speed = waypoint.speed,
                actions = waypoint.actions.map { action ->
                    val type = WaypointActionType.valueOf(action.type)
                    val label = when (action.type) {
                        "STAY" -> "Stay ${action.parameter / 1000} s"
                        "START_TAKE_PHOTO" -> "Take photo"
                        "START_RECORD" -> "Start recording"
                        else -> "Stop recording"
                    }
                    PlannedAction(type, action.parameter, label)
                },
                frontLight = waypoint.frontLight
            )
        }
        waypoints.clear()
        waypoints.addAll(loaded)
        etAltitude.setText(mission.altitude.toString())
        etSpeed.setText(mission.speed.toString())
        spFinishAction.setSelection(mission.finishAction)
        missionHome = mission.home
        placingMissionHome = false
        updateMissionHomeDisplay()
        refreshWaypointMarkers()
        loaded.firstOrNull()?.let { mapView.controller.animateTo(it.point) }
    }

    private fun uploadAndStartMission() {
        if (missionStartPending || homeUpdateInFlight || trackingControllerHome) {
            showToast("Wait for the current mission or home point update to finish")
            return
        }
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
        val selectedHome = missionHome
        if (selectedHome.mode == MissionHomeMode.AIRCRAFT) {
            loadAndStartMission(op, mission, lightActions, false, false)
            return
        }
        val point = when (selectedHome.mode) {
            MissionHomeMode.FIXED -> {
                if (selectedHome.latitude == null || selectedHome.longitude == null) {
                    showToast("Select a fixed mission home on the map first")
                    return
                }
                GeoPoint(selectedHome.latitude, selectedHome.longitude)
            }
            MissionHomeMode.CONTROLLER -> {
                val fix = currentControllerFix()
                if (fix == null || !fix.isUsableForHome(SystemClock.elapsedRealtime())) {
                    showToast("Controller home requires a current phone GPS fix accurate to 25 m")
                    return
                }
                GeoPoint(fix.latitude, fix.longitude)
            }
            MissionHomeMode.AIRCRAFT -> return
        }
        val description = if (selectedHome.mode == MissionHomeMode.FIXED) {
            "Set the aircraft's return-to-home point to the selected map location"
        } else {
            "Set the aircraft's return-to-home point to the phone location and follow it"
        }
        AlertDialog.Builder(this)
            .setTitle("Change aircraft home point?")
            .setMessage("$description (${point.latitude}, ${point.longitude})? " +
                "The aircraft retains its last accepted home point if updates stop. " +
                "Verify it is safe before flying.")
            .setPositiveButton("Set and upload") { _, _ ->
                if (missionStartPending || homeUpdateInFlight || trackingControllerHome) {
                    showToast("Wait for the current mission or home point update to finish")
                    return@setPositiveButton
                }
                val fix = if (selectedHome.mode == MissionHomeMode.CONTROLLER) currentControllerFix() else null
                if (selectedHome.mode == MissionHomeMode.CONTROLLER &&
                    (fix == null || !fix.isUsableForHome(SystemClock.elapsedRealtime()))) {
                    showToast("Controller GPS fix is no longer available or accurate enough")
                    return@setPositiveButton
                }
                val target = if (fix != null) GeoPoint(fix.latitude, fix.longitude) else point
                missionStartPending = true
                showControllerHomeStatus("Setting aircraft home point...")
                requestAircraftHome(target.latitude, target.longitude) { error ->
                    if (error != null) {
                        missionStartPending = false
                        showControllerHomeStatus("Home point rejected: ${error.description}")
                        showToast("Home point not set; mission not started")
                    } else if (!activityVisible) {
                        missionStartPending = false
                        showControllerHomeStatus("Home set, but mission not started: app is not in foreground")
                    } else {
                        if (selectedHome.mode == MissionHomeMode.CONTROLLER) {
                            trackingControllerHome = true
                            controllerHomeMissionEnded = false
                            lastControllerHome = fix
                            lastHomeAttemptMs = SystemClock.elapsedRealtime()
                            showControllerHomeStatus("Controller home following phone GPS")
                            locationHandler.removeCallbacks(controllerHomeTick)
                            locationHandler.post(controllerHomeTick)
                        } else {
                            tvControllerHomeStatus.visibility = View.GONE
                        }
                        loadAndStartMission(op, mission, lightActions, selectedHome.mode == MissionHomeMode.CONTROLLER, true)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun stopControllerHomeTracking() {
        trackingControllerHome = false
        controllerHomeMissionEnded = false
        lastControllerHome = null
        lastHomeAttemptMs = 0L
        locationHandler.removeCallbacks(controllerHomeTick)
        tvControllerHomeStatus.visibility = View.GONE
    }

    private fun loadAndStartMission(
        op: WaypointMissionOperator,
        mission: WaypointMission,
        lightActions: List<LightState?>,
        controllerHome: Boolean,
        homeChanged: Boolean
    ) {
        val loadErr = op.loadMission(mission)
        if (loadErr != null) {
            missionStartPending = false
            if (controllerHome) stopControllerHomeTracking()
            if (homeChanged) showControllerHomeStatus("Mission not loaded; aircraft retains the changed home point")
            showToast("Load failed: ${loadErr.description}")
            return
        }
        missionStartPending = true
        uploadedFrontLightActions = lightActions
        val missionLinkGeneration = flightConnectionGeneration

        tvMissionState.text = "Mission: Uploading to Mavic Pro..."
        op.uploadMission { uploadErr ->
            runOnUiThread uploadResult@ {
                if (isDestroyed || missionLinkGeneration != flightConnectionGeneration) return@uploadResult
                if (uploadErr != null) {
                    missionStartPending = false
                    if (controllerHome) stopControllerHomeTracking()
                    if (homeChanged) showControllerHomeStatus("Upload failed; aircraft retains the changed home point")
                    tvMissionState.text = "Mission: Upload failed"
                    showToast("Upload failed: ${uploadErr.description}")
                } else if (controllerHome && (!trackingControllerHome || !activityVisible ||
                        currentControllerFix()?.isUsableForHome(SystemClock.elapsedRealtime()) != true)) {
                    missionStartPending = false
                    stopControllerHomeTracking()
                    showControllerHomeStatus("Mission not started; aircraft retains the changed home point")
                } else {
                    tvMissionState.text = "Mission: Starting autonomous flight..."
                    op.startMission { startErr ->
                        runOnUiThread startResult@ {
                            if (isDestroyed || missionLinkGeneration != flightConnectionGeneration) return@startResult
                            missionStartPending = false
                            if (startErr == null) {
                                isPaused = false
                                btnPause.text = "Pause"
                                showToast("Mission Started!")
                            } else {
                                if (controllerHome) stopControllerHomeTracking()
                                if (homeChanged) showControllerHomeStatus("Mission not started; aircraft retains the changed home point")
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
                        btnSimulator.text = "ON"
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
                        btnSimulator.text = "SIM"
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
                    if (trackingControllerHome) controllerHomeMissionEnded = true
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

        val generation = ++linkGeneration
        uplinkQuality = null
        downlinkQuality = null
        updateTelemetry()
        aircraft.airLink?.setUplinkSignalQualityCallback { quality ->
            runOnUiThread {
                if (!isDestroyed && generation == linkGeneration) {
                    uplinkQuality = quality.takeIf { it in 0..100 }
                    updateTelemetry()
                }
            }
        }
        aircraft.airLink?.setDownlinkSignalQualityCallback { quality ->
            runOnUiThread {
                if (!isDestroyed && generation == linkGeneration) {
                    downlinkQuality = quality.takeIf { it in 0..100 }
                    updateTelemetry()
                }
            }
        }

        aircraft.battery?.setStateCallback { state: BatteryState ->
            val percentage = state.chargeRemainingInPercent
            runOnUiThread {
                if (isDestroyed || generation != linkGeneration) return@runOnUiThread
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
            val isFlying = state.isFlying
            val motorsOn = state.areMotorsOn()
            val heading = state.attitude.yaw.toFloat().takeIf { it.isFinite() }
            val reportedHome = state.homeLocation
            val home = if (state.isHomeLocationSet && reportedHome != null &&
                isValidLatLng(reportedHome.latitude, reportedHome.longitude)) {
                GeoPoint(reportedHome.latitude, reportedHome.longitude)
            } else null

            runOnUiThread {
                if (isDestroyed || generation != linkGeneration) return@runOnUiThread
                if (trackingControllerHome && controllerHomeMissionEnded && !isFlying && !motorsOn) {
                    stopControllerHomeTracking()
                    showToast("Controller-home updates stopped after landing")
                }
                droneLat = lat
                droneLng = lng
                lastAltitude = alt.takeIf { it.isFinite() }
                lastSpeed = spd.takeIf { it.isFinite() }
                lastSatelliteCount = satellites.takeIf { it >= 0 }
                mapCompass.heading = heading
                mapCompass.contentDescription = if (heading == null) {
                    getString(R.string.aircraft_heading_unavailable)
                } else {
                    val degrees = ((heading % 360f + 360f) % 360f).toInt()
                    getString(R.string.aircraft_heading, degrees)
                }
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
                        mapView.controller.animateTo(pos)
                    } else {
                        droneMarker?.position = pos
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (displaySettings.autoZoom && home != null &&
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

    private fun showUnlockingLicenseDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_unlocking_license, null)
        val dialog = AlertDialog.Builder(this, R.style.Theme_MavicWaypoint)
            .setView(view)
            .create()

        val appTab = view.findViewById<TextView>(R.id.tvAppTab)
        val aircraftTab = view.findViewById<TextView>(R.id.tvAircraftTab)
        val title = view.findViewById<TextView>(R.id.tvLicenseName)
        val type = view.findViewById<TextView>(R.id.tvUnlockingType)
        val validDate = view.findViewById<TextView>(R.id.tvValidDate)
        val status = view.findViewById<TextView>(R.id.tvLicenseStatus)
        val licenseList = view.findViewById<TextView>(R.id.tvLicenseList)
        val refreshGuard = UnlockingLicenseRefreshGuard()

        fun selectTab(isApp: Boolean) {
            refreshGuard.invalidate()
            appTab.isSelected = isApp
            aircraftTab.isSelected = !isApp
            appTab.setBackgroundResource(if (isApp) R.drawable.license_tab_selected else R.drawable.license_tab_unselected)
            aircraftTab.setBackgroundResource(if (isApp) R.drawable.license_tab_unselected else R.drawable.license_tab_selected)
            appTab.setTextColor(if (isApp) Color.WHITE else Color.parseColor("#2D78C4"))
            aircraftTab.setTextColor(if (isApp) Color.parseColor("#2D78C4") else Color.WHITE)

            val state = UnlockingLicenseViewStateFactory.notLoaded(if (isApp) "App" else "Aircraft")
            title.text = state.title
            type.text = "Source  ${state.source}"
            validDate.text = "Status  ${state.status}"
            status.text = state.badge
            licenseList.visibility = View.GONE
            licenseList.text = ""
        }

        view.findViewById<View>(R.id.btnLicenseBack).setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.btnLicenseClose).setOnClickListener { dialog.dismiss() }
        appTab.setOnClickListener { selectTab(true) }
        aircraftTab.setOnClickListener { selectTab(false) }
        view.findViewById<View>(R.id.btnLicenseRefresh).setOnClickListener {
            val selected = if (appTab.isSelected) "App" else "Aircraft"
            val version = refreshGuard.begin()
            status.text = "Loading..."
            refreshUnlockingLicenseList(
                selected,
                title,
                type,
                validDate,
                status,
                licenseList
            ) { refreshGuard.isCurrent(version) }
        }

        selectTab(true)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            (resources.displayMetrics.heightPixels * 0.82f).toInt()
        )
    }

    private fun refreshUnlockingLicenseList(
        selected: String,
        title: TextView,
        type: TextView,
        validDate: TextView,
        status: TextView,
        licenseList: TextView,
        isCurrent: () -> Boolean
    ) {
        val aircraft = DJISDKManager.getInstance().product as? Aircraft
        if (aircraft == null) {
            runOnUiThread {
                if (!isCurrent()) return@runOnUiThread
                val state = UnlockingLicenseViewStateFactory.disconnected(selected)
                title.text = state.title
                type.text = "Source  ${state.source}"
                validDate.text = "Status  ${state.status}"
                status.text = state.badge
                licenseList.visibility = View.GONE
                licenseList.text = ""
            }
            return
        }

        val sdkManager = DJISDKManager.getInstance()
        val flyZoneManager = findFlyZoneManager(sdkManager)
        if (flyZoneManager == null) {
            runOnUiThread {
                if (!isCurrent()) return@runOnUiThread
                val state = UnlockingLicenseViewStateFactory.unavailable(selected)
                title.text = state.title
                type.text = "Source  ${state.source}"
                validDate.text = "Status  ${state.status}"
                status.text = state.badge
                licenseList.visibility = View.GONE
                licenseList.text = ""
            }
            return
        }

        fun showError(error: Any?) {
            val message = if (error is DJIError) error.description.orEmpty().ifBlank { "Refresh failed" } else null
            runOnUiThread {
                if (!isCurrent()) return@runOnUiThread
                val state = UnlockingLicenseViewStateFactory.error(message ?: "Refresh failed", selected)
                title.text = state.title
                type.text = "Source  ${state.source}"
                validDate.text = "Status  ${state.status}"
                status.text = state.badge
                licenseList.visibility = View.GONE
                licenseList.text = ""
            }
        }

        fun showUnsupported() {
            runOnUiThread {
                if (!isCurrent()) return@runOnUiThread
                val state = UnlockingLicenseViewStateFactory.unavailable(selected)
                title.text = state.title
                type.text = "Source  ${state.source}"
                validDate.text = "Status  ${state.status}"
                status.text = state.badge
                licenseList.visibility = View.GONE
                licenseList.text = ""
            }
        }

        fun showLicenses(items: Collection<*>?) {
            runOnUiThread {
                if (!isCurrent()) return@runOnUiThread
                if (items.isNullOrEmpty()) {
                    val state = UnlockingLicenseViewStateFactory.empty(selected)
                    title.text = state.title
                    type.text = "Source  ${state.source}"
                    validDate.text = "Status  ${state.status}"
                    status.text = state.badge
                    licenseList.visibility = View.GONE
                    licenseList.text = ""
                } else {
                    val descriptions = items.mapNotNull { item ->
                        val name = reflectString(item, "getUnlockZoneName", "getName", "getZoneName")
                        val start = reflectString(item, "getUnlockStartTime", "getStartTime")
                        val end = reflectString(item, "getUnlockEndTime", "getEndTime")
                        val detail = if (start != null || end != null) {
                            "  ${(start ?: "--")} ~ ${(end ?: "--")}"
                        } else {
                            ""
                        }
                        if (name != null || detail.isNotBlank()) "${name ?: "License"}$detail" else null
                    }
                    val state = UnlockingLicenseViewStateFactory.loaded(items.size, selected)
                    title.text = state.title
                    type.text = "Source  ${state.source}"
                    validDate.text = "Status  ${state.status}"
                    status.text = state.badge
                    licenseList.visibility = View.VISIBLE
                    licenseList.text = if (descriptions.isEmpty()) {
                        items.mapIndexed { index, _ -> "License ${index + 1}" }.joinToString("\n")
                    } else {
                        descriptions.joinToString("\n")
                    }
                }
            }
        }

        if (selected == "App") {
            val reloadMethod = flyZoneManager.javaClass.methods.firstOrNull {
                it.name == "reloadUnlockedZoneGroupsFromServer" &&
                    it.parameterTypes.any { parameter -> parameter.name.contains("Callback") }
            }
            if (reloadMethod == null) {
                showUnsupported()
                return
            }
            val callbackType = reloadMethod.parameterTypes.first { it.name.contains("Callback") }
            val callback = createDjiCallback(callbackType) { args ->
                val error = args?.firstOrNull { it is DJIError } as? DJIError
                if (error != null) {
                    showError(error)
                } else {
                    loadAppUnlockedZoneGroups(
                        flyZoneManager,
                        ::showLicenses,
                        ::showError,
                        ::showUnsupported
                    )
                }
            }
            try {
                reloadMethod.invoke(flyZoneManager, callback)
            } catch (error: Exception) {
                showError(error)
            }
        } else {
            loadAircraftUnlockedZoneGroups(
                flyZoneManager,
                ::showLicenses,
                ::showError,
                ::showUnsupported
            )
        }
    }

    private fun findFlyZoneManager(sdkManager: DJISDKManager): Any? {
        sdkManager.javaClass.methods.firstOrNull { it.name == "getFlyZoneManager" && it.parameterCount == 0 }?.let {
            return try {
                it.invoke(sdkManager)
            } catch (_: Exception) {
                null
            }
        }
        sdkManager.javaClass.declaredFields.firstOrNull { it.name.contains("flyZone", ignoreCase = true) }?.let { field ->
            return try {
                field.isAccessible = true
                field.get(sdkManager)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun loadAppUnlockedZoneGroups(
        flyZoneManager: Any,
        onSuccess: (Collection<*>?) -> Unit,
        onError: (Any?) -> Unit,
        onUnsupported: () -> Unit
    ) {
        val method = flyZoneManager.javaClass.methods.firstOrNull {
            it.name == "getLoadedUnlockedZoneGroups"
        } ?: return onUnsupported()
        loadLicenseMethodResult(method, flyZoneManager, onSuccess, onError, onUnsupported)
    }

    private fun loadAircraftUnlockedZoneGroups(
        flyZoneManager: Any,
        onSuccess: (Collection<*>?) -> Unit,
        onError: (Any?) -> Unit,
        onUnsupported: () -> Unit
    ) {
        val method = flyZoneManager.javaClass.methods.firstOrNull {
            it.name == "getUnlockedZoneGroupIds"
        } ?: return onUnsupported()
        loadLicenseMethodResult(method, flyZoneManager, onSuccess, onError, onUnsupported)
    }

    private fun loadLicenseMethodResult(
        method: java.lang.reflect.Method,
        flyZoneManager: Any,
        onSuccess: (Collection<*>?) -> Unit,
        onError: (Any?) -> Unit,
        onUnsupported: () -> Unit
    ) {
        val callbackParameter = method.parameterTypes.firstOrNull { it.name.contains("Callback") }
        if (callbackParameter == null) {
            try {
                val result = method.invoke(flyZoneManager)
                val items = licenseCollectionFromResult(result)
                onSuccess(items)
            } catch (error: Exception) {
                onError(error)
            }
            return
        }

        val callback = createDjiCallback(callbackParameter) { args ->
            val error = args?.firstOrNull { it is DJIError } as? DJIError
            if (error != null) {
                onError(error)
            } else {
                val items = args?.firstOrNull {
                    it is Collection<*> || it?.javaClass?.isArray == true
                }
                onSuccess(licenseCollectionFromResult(items))
            }
        }
        try {
            method.invoke(flyZoneManager, callback)
        } catch (error: Exception) {
            onError(error)
        }
    }

    private fun licenseCollectionFromResult(result: Any?): Collection<*>? {
        if (result is Collection<*>) return result
        if (result?.javaClass?.isArray == true) {
            val length = java.lang.reflect.Array.getLength(result)
            return (0 until length).map { java.lang.reflect.Array.get(result, it) }
        }
        return null
    }

    private fun createDjiCallback(callbackType: Class<*>, onCallback: (Array<out Any?>?) -> Unit): Any {
        return Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { _, method, args ->
            if (method.name != "toString" && method.name != "hashCode" && method.name != "equals") {
                onCallback(args)
            }
            null
        }
    }

    private fun reflectString(source: Any?, vararg methods: String): String? {
        if (source == null) return null
        for (methodName in methods) {
            val method = source.javaClass.methods.firstOrNull {
                it.name == methodName && it.parameterCount == 0
            } ?: continue
            val value = try {
                method.invoke(source)
            } catch (_: Exception) {
                null
            }
            if (value != null) {
                val text = value.toString()
                if (text.isNotBlank()) return text
            }
        }
        return null
    }

    private fun showSensorsDialog() {
        val fc = getFlightController()
        if (fc == null) {
            showToast("Connect Mavic Pro first")
            return
        }

        val density = resources.displayMetrics.density
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#171C22"))
            setPadding((18 * density).toInt(), (12 * density).toInt(),
                (18 * density).toInt(), (12 * density).toInt())
        }
        val title = TextView(this).apply {
            text = "Sensors State"
            setTextColor(Color.WHITE)
            textSize = 17f
            textAlignment = TextView.TEXT_ALIGNMENT_CENTER
            setPadding(0, 0, 0, (10 * density).toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        content.addView(title)

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val imuTab = Button(this).apply { text = "IMU" }
        val compassTab = Button(this).apply { text = "Compass" }
        tabs.addView(imuTab, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.addView(compassTab, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(tabs)

        val scroll = ScrollView(this)
        val sensorContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(sensorContainer)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val imuPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val compassPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sensorContainer.addView(imuPanel)
        sensorContainer.addView(compassPanel)

        fun selectTab(showImu: Boolean) {
            imuPanel.visibility = if (showImu) View.VISIBLE else View.GONE
            compassPanel.visibility = if (showImu) View.GONE else View.VISIBLE
            imuTab.alpha = if (showImu) 1f else 0.6f
            compassTab.alpha = if (showImu) 0.6f else 1f
        }
        imuTab.setOnClickListener { selectTab(true) }
        compassTab.setOnClickListener { selectTab(false) }
        selectTab(true)

        fun sectionTitle(text: String): TextView = TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val imuHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (12 * density).toInt(), 0, (4 * density).toInt())
        }
        imuHead.addView(sectionTitle("Accelerometer"), LinearLayout.LayoutParams(0, -2, 1f))
        imuHead.addView(sectionTitle("Gyroscope"), LinearLayout.LayoutParams(0, -2, 1f))
        imuPanel.addView(imuHead)

        fun sensorRow(label: String, statusInitial: String = "Unknown Status"): Pair<TextView, TextView> {
            val left = TextView(this).apply {
                text = "$label  "
                setTextColor(Color.WHITE)
                textSize = 13f
            }
            val status = TextView(this).apply {
                text = statusInitial
                setTextColor(Color.parseColor("#C6CDD4"))
                textSize = 12f
            }
            return left to status
        }

        val imuRows = listOf(
            sensorRow("ACC0"),
            sensorRow("ACC1")
        )
        val gyroRows = listOf(
            sensorRow("GYR0"),
            sensorRow("GYR1")
        )
        val imuGrid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val accelColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val gyroColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imuRows.forEach { (label, status) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(label)
            row.addView(status)
            accelColumn.addView(row)
        }
        gyroRows.forEach { (label, status) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(label)
            row.addView(status)
            gyroColumn.addView(row)
        }
        imuGrid.addView(accelColumn, LinearLayout.LayoutParams(0, -2, 1f))
        imuGrid.addView(gyroColumn, LinearLayout.LayoutParams(0, -2, 1f))
        imuPanel.addView(imuGrid)

        val calibrationTitle = TextView(this).apply {
            text = "IMU Calibration"
            setTextColor(Color.parseColor("#29B6F6"))
            textSize = 14f
            setPadding(0, (22 * density).toInt(), 0, (10 * density).toInt())
            gravity = android.view.Gravity.CENTER
        }
        val imuCalibrate = Button(this).apply { text = "Start IMU Calibration" }
        imuPanel.addView(calibrationTitle)
        imuPanel.addView(imuCalibrate, LinearLayout.LayoutParams(-1, -2))

        val compassTitle = TextView(this).apply {
            text = "Compass"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, (12 * density).toInt(), 0, (4 * density).toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        compassPanel.addView(compassTitle)
        val compassStatus = TextView(this).apply {
            text = "Unknown Status"
            setTextColor(Color.parseColor("#C6CDD4"))
            textSize = 13f
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        compassPanel.addView(compassStatus)
        val compassCalibrate = Button(this).apply { text = "Start Compass Calibration" }
        compassPanel.addView(compassCalibrate)

        fun reflectedValue(obj: Any?, names: Set<String>): Any? {
            if (obj == null) return null
            obj.javaClass.methods.forEach { method ->
                if (method.parameterTypes.isEmpty() && method.name in names) {
                    try {
                        return method.invoke(obj)
                    } catch (_: Exception) {
                    }
                }
            }
            return null
        }

        fun reflectedFirst(obj: Any?, contains: Set<String>): Any? {
            if (obj == null) return null
            obj.javaClass.methods
                .filter { it.parameterTypes.isEmpty() && it.returnType != Void.TYPE }
                .sortedBy { it.name }
                .forEach { method ->
                    if (contains.any { method.name.contains(it, ignoreCase = true) }) {
                        try {
                            val value = method.invoke(obj)
                            if (value != null) return value
                        } catch (_: Exception) {
                        }
                    }
                }
            return null
        }

        fun statusText(value: Any?): String {
            if (value == null) return "Unknown Status"
            val text = value.toString()
            return text.replace('_', ' ')
                .split(' ')
                .joinToString(" ") { word ->
                    word.lowercase(Locale.US).replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                    }
                }
        }

        val compass = try {
            fc.javaClass.getMethod("getCompass").invoke(fc)
        } catch (_: Exception) {
            null
        }
        val imu = try {
            fc.javaClass.getMethod("getIMU").invoke(fc)
        } catch (_: Exception) {
            null
        }

        fun attachStateCallback(component: Any?, update: (Any) -> Unit) {
            if (component == null) return
            component.javaClass.methods
                .filter { it.name == "setStateCallback" }
                .forEach { method ->
                    val callbackType = method.parameterTypes.firstOrNull { it.isInterface } ?: return@forEach
                    val proxy = java.lang.reflect.Proxy.newProxyInstance(
                        callbackType.classLoader,
                        arrayOf(callbackType)
                    ) { _, callbackMethod, args ->
                        if (callbackMethod.name == "onSuccess" && !args.isNullOrEmpty() && args[0] != null) {
                            val state = args[0]
                            runOnUiThread {
                                if (!isDestroyed) update(state)
                            }
                        } else if (callbackMethod.name == "onFailure") {
                            null
                        } else null
                    }
                    try {
                        method.invoke(component, proxy)
                    } catch (_: Exception) {
                    }
                }
        }

        attachStateCallback(imu) { state ->
            val accelerometer = reflectedFirst(state, setOf("Accelerometer"))
            val gyroscope = reflectedFirst(state, setOf("Gyroscope"))
            val accelValues = if (accelerometer is java.util.Collection<*>) accelerometer.toList()
                else if (accelerometer != null) listOf(accelerometer) else emptyList()
            val gyroValues = if (gyroscope is java.util.Collection<*>) gyroscope.toList()
                else if (gyroscope != null) listOf(gyroscope) else emptyList()
            imuRows.forEachIndexed { index, (_, status) ->
                status.text = statusText(accelValues.getOrNull(index))
            }
            gyroRows.forEachIndexed { index, (_, status) ->
                status.text = statusText(gyroValues.getOrNull(index))
            }
            if (accelerometer == null && gyroscope == null) {
                val bias = reflectedFirst(state, setOf("Bias"))
                if (bias != null) {
                    imuRows[0].second.text = bias.toString()
                }
                val calibrating = reflectedValue(state, setOf("isCalibrating", "isCalibrationInProgress"))
                if (calibrating == true) calibrationTitle.text = "IMU Calibration in progress"
            } else {
                val hasError = reflectedFirst(state, setOf("Error"))
                if (hasError == true) calibrationTitle.text = "IMU Calibration has an error"
            }
        }

        attachStateCallback(compass) { state ->
            val heading = reflectedFirst(state, setOf("Heading"))
            val calibrating = reflectedValue(state, setOf("isCalibrating", "isCalibrationInProgress"))
            val hasError = reflectedValue(state, setOf("hasError"))
            compassStatus.text = when {
                hasError == true -> "Compass Sensor Error"
                calibrating == true -> "Compass Calibration in Progress"
                heading != null -> "Heading ${heading.toString()}\u00B0"
                else -> "Connected"
            }
        }

        imuCalibrate.setOnClickListener {
            var started = false
            fc.javaClass.methods
                .filter { it.name == "startIMUCalibration" && it.parameterTypes.isNotEmpty() }
                .forEach { method ->
                    val callbackType = method.parameterTypes.firstOrNull()
                    if (callbackType != null) {
                        val proxy = java.lang.reflect.Proxy.newProxyInstance(
                            callbackType.classLoader,
                            arrayOf(callbackType)
                        ) { _, callbackMethod, args ->
                            if (callbackMethod.name == "onSuccess") {
                                runOnUiThread { calibrationTitle.text = "IMU Calibration started" }
                            } else if (callbackMethod.name == "onFailure" && !args.isNullOrEmpty()) {
                                runOnUiThread { calibrationTitle.text = "IMU Calibration failed" }
                            }
                            null
                        }
                        try {
                            method.invoke(fc, proxy)
                            started = true
                        } catch (_: Exception) {
                        }
                    }
                }
            if (!started) showToast("IMU calibration is unavailable")
        }

        compassCalibrate.setOnClickListener {
            var started = false
            if (compass != null) {
                compass.javaClass.methods
                    .filter { it.name == "startCalibration" && it.parameterTypes.isNotEmpty() }
                    .forEach { method ->
                        val callbackType = method.parameterTypes.firstOrNull()
                        if (callbackType != null) {
                            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                                callbackType.classLoader,
                                arrayOf(callbackType)
                            ) { _, callbackMethod, args ->
                                if (callbackMethod.name == "onSuccess") {
                                    runOnUiThread { compassStatus.text = "Compass calibration started" }
                                } else if (callbackMethod.name == "onFailure") {
                                    runOnUiThread { compassStatus.text = "Compass calibration failed" }
                                }
                                null
                            }
                            try {
                                method.invoke(compass, proxy)
                                started = true
                            } catch (_: Exception) {
                            }
                        }
                    }
            }
            if (!started) showToast("Compass calibration is unavailable")
        }

        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setNegativeButton("CLOSE", null)
            .show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.88).toInt(),
            (resources.displayMetrics.heightPixels * 0.78).toInt()
        )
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

    private fun updateMissionControlsVisibility() {
        controlsPanel.visibility = if (isMapExpanded) View.GONE else View.VISIBLE
        btnToggleMap.setText(if (isMapExpanded) R.string.show_controls else R.string.map_only)
        btnToggleMap.contentDescription = getString(
            if (isMapExpanded) R.string.show_mission_controls else R.string.hide_mission_controls
        )
        val density = resources.displayMetrics.density
        fun setBottomMargin(view: View, marginDp: Int) {
            val params = view.layoutParams as FrameLayout.LayoutParams
            params.bottomMargin = (marginDp * density).toInt()
            view.layoutParams = params
        }
        setBottomMargin(tvMissionState, if (isMapExpanded) 28 else 94)
        setBottomMargin(mapCompass, if (isMapExpanded) 24 else 110)
        setBottomMargin(ivMapboxLogo, if (isMapExpanded) 4 else 90)
        setBottomMargin(tvMapAttribution, if (isMapExpanded) 4 else 86)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("map_expanded", isMapExpanded)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        activityVisible = true
        mapView.onResume()
        startControllerLocationUpdates()
        if (trackingControllerHome) {
            locationHandler.removeCallbacks(controllerHomeTick)
            locationHandler.post(controllerHomeTick)
        }
    }

    override fun onPause() {
        activityVisible = false
        stopControllerLocationUpdates()
        speech?.stop()
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        homeUpdateGeneration++
        locationHandler.removeCallbacksAndMessages(null)
        (application as MApplication).removeSdkListener(sdkListener)
        speech?.stop()
        speech?.shutdown()
        speech = null
        speechReady = false
        super.onDestroy()
    }
}
