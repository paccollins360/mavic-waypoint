package com.mavicwaypoint

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.preference.PreferenceManager
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dji.common.battery.BatteryState
import dji.common.error.DJIError
import dji.common.flightcontroller.simulator.InitializationData
import dji.common.mission.waypoint.*
import dji.common.model.LocationCoordinate2D
import dji.sdk.flightcontroller.FlightController
import dji.sdk.mission.waypoint.WaypointMissionOperator
import dji.sdk.mission.waypoint.WaypointMissionOperatorListener
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvConnectionStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var tvMissionState: TextView
    private lateinit var tvRouteStats: TextView
    private lateinit var mapView: MapView
    private lateinit var etAltitude: EditText
    private lateinit var etSpeed: EditText
    private lateinit var btnPause: Button
    private lateinit var btnSimulator: Button

    private data class PlannedWaypoint(
        val point: GeoPoint,
        val actions: MutableList<PlannedWaypointAction> = mutableListOf()
    )

    private val waypoints = mutableListOf<PlannedWaypoint>()
    private val waypointMarkers = mutableListOf<Marker>()
    private var pathLine: Polyline? = null
    private var droneMarker: Marker? = null

    private var droneLat = 0.0
    private var droneLng = 0.0
    private var batteryPercent = -1
    private var isPaused = false
    private var isSimulatorOn = false
    private var finishedAction = WaypointMissionFinishedAction.GO_HOME
    private var missionRestoreIncomplete = false

    private val sdkListener = object : MApplication.SdkListener {
        override fun onStatus(message: String) {
            tvConnectionStatus.text = message
            if (message == "Aircraft disconnected") {
                droneLat = 0.0
                droneLng = 0.0
                batteryPercent = -1
                isSimulatorOn = false
                btnSimulator.text = "Sim: OFF"
                tvTelemetry.text = "Battery: --  |  GPS: --  |  Altitude: --  |  Speed: --"
                droneMarker?.let { mapView.overlays.remove(it) }
                droneMarker = null
                mapView.invalidate()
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
        tvRouteStats = findViewById(R.id.tvRouteStats)
        mapView = findViewById(R.id.mapView)
        etAltitude = findViewById(R.id.etAltitude)
        etSpeed = findViewById(R.id.etSpeed)
        btnPause = findViewById(R.id.btnPause)
        btnSimulator = findViewById(R.id.btnSimulator)

        setupMap()
        setupButtons()
        restoreMission(savedInstanceState)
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
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)
        mapView.setBuiltInZoomControls(true)
        mapView.controller.setZoom(16.0)
        // Default center (updates automatically once drone GPS locks)
        mapView.controller.setCenter(GeoPoint(34.0007, -81.0348))

        val eventsReceiver = object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                addWaypoint(p)
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean {
                return false
            }
        }
        mapView.overlays.add(0, MapEventsOverlay(eventsReceiver))
    }

    private fun setupButtons() {
        findViewById<Button>(R.id.btnSettings).setOnClickListener { button ->
            val panel = findViewById<View>(R.id.settingsPanel)
            val expanded = panel.visibility != View.VISIBLE
            panel.visibility = if (expanded) View.VISIBLE else View.GONE
            (button as Button).text = if (expanded) "Hide" else "Options"
        }

        findViewById<Button>(R.id.btnFinishAction).setOnClickListener { button ->
            val labels = arrayOf("Return home", "Hover", "Land", "Return to first waypoint")
            val values = arrayOf(
                WaypointMissionFinishedAction.GO_HOME,
                WaypointMissionFinishedAction.NO_ACTION,
                WaypointMissionFinishedAction.AUTO_LAND,
                WaypointMissionFinishedAction.GO_FIRST_WAYPOINT
            )
            AlertDialog.Builder(this)
                .setTitle("When mission finishes")
                .setSingleChoiceItems(labels, values.indexOf(finishedAction)) { dialog, index ->
                    finishedAction = values[index]
                    (button as Button).text = "Finish: ${labels[index]}"
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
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

    private fun addWaypoint(point: GeoPoint) {
        if (waypoints.size >= WaypointMission.MAX_WAYPOINT_COUNT) {
            showToast("Maximum waypoint count reached")
            return
        }
        val waypoint = PlannedWaypoint(point)
        waypoints.add(waypoint)

        val marker = Marker(mapView).apply {
            position = point
            title = "WP ${waypoints.size}"
            icon = waypointIcon(waypoints.size)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ ->
                showWaypointMenu(waypoint)
                true
            }
        }
        waypointMarkers.add(marker)
        mapView.overlays.add(marker)
        redrawPathLine()
        tvMissionState.text = "Tap a waypoint marker to edit its actions"
        updateRouteStats()
        mapView.invalidate()
    }

    private fun showWaypointMenu(waypoint: PlannedWaypoint) {
        val index = waypoints.indexOfFirst { it === waypoint }
        if (index < 0) return
        val actions = waypoint.actions
        val items = actions.mapIndexed { i, action -> "${i + 1}. ${action.description()}" } +
            listOf("Add action", "Delete waypoint")
        AlertDialog.Builder(this)
            .setTitle("Waypoint ${index + 1} — tap an action to remove")
            .setItems(items.toTypedArray()) { _, selected ->
                when {
                    selected < actions.size -> {
                        actions.removeAt(selected)
                        updateRouteStats()
                        showWaypointMenu(waypoint)
                    }
                    selected == actions.size -> chooseWaypointAction(waypoint)
                    else -> {
                        waypoints.removeAt(index)
                        mapView.overlays.remove(waypointMarkers.removeAt(index))
                        waypointMarkers.forEachIndexed { i, marker ->
                            marker.title = "WP ${i + 1}"
                            marker.icon = waypointIcon(i + 1)
                        }
                        redrawPathLine()
                        updateRouteStats()
                        mapView.invalidate()
                    }
                }
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun chooseWaypointAction(waypoint: PlannedWaypoint) {
        if (waypoint.actions.size >= Waypoint.MAX_ACTION_COUNT) {
            showToast("Maximum ${Waypoint.MAX_ACTION_COUNT} actions per waypoint")
            showWaypointMenu(waypoint)
            return
        }
        val labels = waypointActionOptions.map {
            it.label + if (it.experimental) " (experimental)" else ""
        }
        AlertDialog.Builder(this)
            .setTitle("Add waypoint action")
            .setItems(labels.toTypedArray()) { _, index ->
                val option = waypointActionOptions[index]
                if (option.experimental) {
                    AlertDialog.Builder(this)
                        .setTitle("Undocumented DJI action")
                        .setMessage(
                            "DJI says this action may be unfinished and could behave unpredictably. " +
                                "Compatibility and parameter values are not documented. Use only if you " +
                                "understand the raw parameter and have verified it safely."
                        )
                        .setPositiveButton("Continue") { _, _ -> enterActionParameter(waypoint, option) }
                        .setNegativeButton("Cancel") { _, _ -> showWaypointMenu(waypoint) }
                        .show()
                } else {
                    enterActionParameter(waypoint, option)
                }
            }
            .setNegativeButton("Back") { _, _ -> showWaypointMenu(waypoint) }
            .show()
    }

    private fun enterActionParameter(waypoint: PlannedWaypoint, option: WaypointActionOption) {
        if (option.parameterHint == null) {
            waypoint.actions.add(PlannedWaypointAction(option, 0))
            updateRouteStats()
            showWaypointMenu(waypoint)
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            hint = option.parameterHint
            setText("0")
            setSelectAllOnFocus(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(option.label)
            .setMessage(option.parameterHint)
            .setView(input)
            .setPositiveButton("Add", null)
            .setNegativeButton("Back") { _, _ -> showWaypointMenu(waypoint) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().toIntOrNull()
                if (value == null || !option.accepts(value)) {
                    input.error = "Enter a valid integer: ${option.parameterHint}"
                } else {
                    waypoint.actions.add(PlannedWaypointAction(option, value))
                    updateRouteStats()
                    dialog.dismiss()
                    showWaypointMenu(waypoint)
                }
            }
        }
        dialog.show()
    }

    private fun updateRouteStats() {
        val distance = waypoints.zipWithNext { a, b -> a.point.distanceToAsDouble(b.point) }.sum()
        val actionCount = waypoints.sumOf { it.actions.size }
        tvRouteStats.text = String.format(
            Locale.US, "Route: %d waypoints  |  %.0f m  |  %d actions",
            waypoints.size, distance, actionCount
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val savedWaypoints = ArrayList(waypoints.map { waypoint ->
            Bundle().apply {
                putDouble("latitude", waypoint.point.latitude)
                putDouble("longitude", waypoint.point.longitude)
                putStringArrayList("actionTypes", ArrayList(waypoint.actions.map { it.option.type.name }))
                putIntegerArrayList("actionParameters", ArrayList(waypoint.actions.map { it.parameter }))
            }
        })
        outState.putParcelableArrayList("plannedWaypoints", savedWaypoints)
        outState.putString("finishedAction", finishedAction.name)
        outState.putBoolean("missionRestoreIncomplete", missionRestoreIncomplete)
        outState.putBoolean("settingsExpanded", findViewById<View>(R.id.settingsPanel).visibility == View.VISIBLE)
    }

    @Suppress("DEPRECATION")
    private fun restoreMission(savedState: Bundle?) {
        if (savedState == null) return
        missionRestoreIncomplete = savedState.getBoolean("missionRestoreIncomplete")
        val savedWaypoints = savedState.getParcelableArrayList<Bundle>("plannedWaypoints").orEmpty()
        for (saved in savedWaypoints) {
            if (waypoints.size >= WaypointMission.MAX_WAYPOINT_COUNT) {
                missionRestoreIncomplete = true
                break
            }
            addWaypoint(GeoPoint(saved.getDouble("latitude"), saved.getDouble("longitude")))
            val types = saved.getStringArrayList("actionTypes").orEmpty()
            val parameters = saved.getIntegerArrayList("actionParameters").orEmpty()
            if (types.size != parameters.size || types.size > Waypoint.MAX_ACTION_COUNT) {
                missionRestoreIncomplete = true
            }
            types.zip(parameters).forEach { (type, value) ->
                val option = waypointActionOptions.firstOrNull { it.type.name == type }
                if (option != null && option.accepts(value) && waypoints.last().actions.size < Waypoint.MAX_ACTION_COUNT) {
                    waypoints.last().actions.add(PlannedWaypointAction(option, value))
                } else {
                    missionRestoreIncomplete = true
                }
            }
        }
        finishedAction = when (savedState.getString("finishedAction")) {
            WaypointMissionFinishedAction.NO_ACTION.name -> WaypointMissionFinishedAction.NO_ACTION
            WaypointMissionFinishedAction.AUTO_LAND.name -> WaypointMissionFinishedAction.AUTO_LAND
            WaypointMissionFinishedAction.GO_FIRST_WAYPOINT.name -> WaypointMissionFinishedAction.GO_FIRST_WAYPOINT
            else -> WaypointMissionFinishedAction.GO_HOME
        }
        val finishLabel = when (finishedAction) {
            WaypointMissionFinishedAction.NO_ACTION -> "Hover"
            WaypointMissionFinishedAction.AUTO_LAND -> "Land"
            WaypointMissionFinishedAction.GO_FIRST_WAYPOINT -> "Return to first waypoint"
            else -> "Return home"
        }
        findViewById<Button>(R.id.btnFinishAction).text = "Finish: $finishLabel"
        if (savedState.getBoolean("settingsExpanded")) {
            findViewById<Button>(R.id.btnSettings).performClick()
        }
        updateRouteStats()
        if (missionRestoreIncomplete) {
            tvMissionState.text = "Mission could not be fully restored. Clear and replan before flight."
        }
    }

    private fun waypointIcon(number: Int): BitmapDrawable {
        val size = (36 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(center, center, center, paint)
        paint.color = Color.parseColor("#1557B0")
        canvas.drawCircle(center, center, center * 0.88f, paint)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size * 0.43f
        canvas.drawText(number.toString(), center, center - (paint.ascent() + paint.descent()) / 2f, paint)
        return BitmapDrawable(resources, bitmap)
    }

    private fun clearWaypoints() {
        waypoints.clear()
        missionRestoreIncomplete = false
        waypointMarkers.forEach { mapView.overlays.remove(it) }
        waypointMarkers.clear()
        pathLine?.let { mapView.overlays.remove(it) }
        pathLine = null
        tvMissionState.text = "Mission: Cleared. Tap map to add waypoints."
        updateRouteStats()
        mapView.invalidate()
    }

    private fun redrawPathLine() {
        pathLine?.let { mapView.overlays.remove(it) }
        if (waypoints.size >= 2) {
            pathLine = Polyline(mapView).apply {
                setPoints(waypoints.map { it.point })
                outlinePaint.color = Color.parseColor("#1A73E8")
                outlinePaint.strokeWidth = 6f
            }
            mapView.overlays.add(1, pathLine)
        }
    }

    private fun uploadAndStartMission() {
        if (missionRestoreIncomplete) {
            showToast("Mission restore incomplete. Clear and replan before flight.")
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

        val alt = etAltitude.text.toString().toFloatOrNull()
        val speed = etSpeed.text.toString().toFloatOrNull()
        if (alt == null || !alt.isFinite() || alt !in 5f..120f) {
            showToast("Enter an altitude between 5 and 120 m in Options")
            return
        }
        if (speed == null || !speed.isFinite() || speed !in 1f..15f) {
            showToast("Enter a speed between 1 and 15 m/s in Options")
            return
        }

        val finishLabel = when (finishedAction) {
            WaypointMissionFinishedAction.NO_ACTION -> "Hover"
            WaypointMissionFinishedAction.AUTO_LAND -> "Land"
            WaypointMissionFinishedAction.GO_FIRST_WAYPOINT -> "Return to first waypoint"
            else -> "Return home"
        }
        val experimentalWarning =
            if (waypoints.any { waypoint -> waypoint.actions.any { it.option.experimental } }) {
                "\n\nWarning: This mission includes undocumented DJI actions that may behave unpredictably."
            } else {
                ""
            }
        val simulator = getFlightController()?.simulator
        val simulatorStatus = if (simulator == null) "Unknown" else if (simulator.isSimulatorActive) "ON" else "OFF"
        AlertDialog.Builder(this)
            .setTitle("Confirm mission")
            .setMessage(
                "${waypoints.size} waypoints, ${waypoints.sumOf { it.actions.size }} actions\n" +
                    "Altitude: $alt m  |  Speed: $speed m/s\nFinish: $finishLabel\n" +
                    "Simulator: $simulatorStatus\n\n" +
                    "The mission starts immediately after upload.$experimentalWarning"
            )
            .setPositiveButton("Upload & Fly") { _, _ -> uploadMission(op, alt, speed) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun uploadMission(op: WaypointMissionOperator, alt: Float, speed: Float) {
        val builder = WaypointMission.Builder()
            .autoFlightSpeed(speed)
            .maxFlightSpeed(maxOf(speed, 2f).coerceAtMost(15f))
            .flightPathMode(WaypointMissionFlightPathMode.NORMAL)
            .headingMode(WaypointMissionHeadingMode.AUTO)
            .finishedAction(finishedAction)
            .gotoFirstWaypointMode(WaypointMissionGotoWaypointMode.SAFELY)

        for ((index, waypoint) in waypoints.withIndex()) {
            val djiWaypoint = Waypoint(waypoint.point.latitude, waypoint.point.longitude, alt)
            for (action in waypoint.actions) {
                if (!djiWaypoint.addAction(WaypointAction(action.option.type, action.parameter))) {
                    showToast("Could not add action at waypoint ${index + 1}")
                    return
                }
            }
            builder.addWaypoint(djiWaypoint)
        }

        val mission = builder.build()
        val loadErr = op.loadMission(mission)
        if (loadErr != null) {
            showToast("Load failed: ${loadErr.description}")
            return
        }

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
        isSimulatorOn = sim.isSimulatorActive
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
                        showToast("Simulator ON. Verify the aircraft is safe before testing.")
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
            if (MApplication.sdkClassLoaderError != null) {
                tvConnectionStatus.text = "DJI class loader failed; see diagnostic"
                return
            }
            if (requiredPermissions.any {
                    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
                }) {
                tvConnectionStatus.text = "Permissions required to connect to DJI"
                return
            }
            (application as? MApplication)?.registerSdkIfNeeded(sdkListener)
        } catch (e: Throwable) {
            val loaderStatus = if (MApplication.sdkClassLoaderError == null) {
                "class loader check passed"
            } else {
                "class loader initialization failed; see diagnostic"
            }
            tvConnectionStatus.text = "DJI SDK error: ${e.message ?: e::class.java.simpleName} ($loaderStatus)"
        }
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
                }
            }

            override fun onExecutionStart() {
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

        aircraft.flightController?.simulator?.let {
            isSimulatorOn = it.isSimulatorActive
            btnSimulator.text = if (isSimulatorOn) "Sim: ON" else "Sim: OFF"
        }

        aircraft.battery?.setStateCallback { state: BatteryState ->
            batteryPercent = state.chargeRemainingInPercent
        }

        aircraft.flightController?.setStateCallback { state ->
            val loc = state.aircraftLocation
            val alt = loc.altitude
            val spd = kotlin.math.sqrt(
                (state.velocityX * state.velocityX + state.velocityY * state.velocityY).toDouble()
            )
            droneLat = loc.latitude
            droneLng = loc.longitude

            runOnUiThread {
                val batStr = if (batteryPercent >= 0) "$batteryPercent%" else "--%"
                tvTelemetry.text = String.format(
                    Locale.US,
                    "Bat: %s  |  GPS: %d  |  Alt: %.1f m  |  Speed: %.1f m/s  |  Heading: %d°  |  Flight: %d:%02d",
                    batStr, state.satelliteCount, alt, spd, state.aircraftHeadDirection,
                    state.flightTimeInSeconds / 60, state.flightTimeInSeconds % 60
                )

                if (isValidLatLng(droneLat, droneLng)) {
                    val pos = GeoPoint(droneLat, droneLng)
                    if (droneMarker == null) {
                        droneMarker = Marker(mapView).apply {
                            position = pos
                            title = "Mavic Pro"
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        }
                        mapView.overlays.add(droneMarker)
                        mapView.controller.animateTo(pos)
                    } else {
                        droneMarker?.position = pos
                    }
                    mapView.invalidate()
                }
            }
        }
    }

    private fun getFlightController(): FlightController? {
        return (DJISDKManager.getInstance().product as? Aircraft)?.flightController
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
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        (application as MApplication).removeSdkListener(sdkListener)
        super.onDestroy()
    }
}
