package com.mavicwaypoint

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.preference.PreferenceManager
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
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
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class MainActivity : AppCompatActivity() {

    private lateinit var tvConnectionStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var tvMissionState: TextView
    private lateinit var mapView: MapView
    private lateinit var statusPanel: View
    private lateinit var controlsPanel: View
    private lateinit var btnToggleMap: Button
    private lateinit var etAltitude: EditText
    private lateinit var etSpeed: EditText
    private lateinit var spFinishAction: Spinner
    private lateinit var btnPause: Button
    private lateinit var btnSimulator: Button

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

    private val sdkListener = object : MApplication.SdkListener {
        override fun onStatus(message: String) {
            tvConnectionStatus.text = message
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
        mapView = findViewById(R.id.mapView)
        statusPanel = findViewById(R.id.statusPanel)
        controlsPanel = findViewById(R.id.controlsPanel)
        btnToggleMap = findViewById(R.id.btnToggleMap)
        etAltitude = findViewById(R.id.etAltitude)
        etSpeed = findViewById(R.id.etSpeed)
        spFinishAction = findViewById(R.id.spFinishAction)
        btnPause = findViewById(R.id.btnPause)
        btnSimulator = findViewById(R.id.btnSimulator)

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
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)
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
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }

        findViewById<Button>(R.id.btnMenu).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add("Center aircraft")
                menu.add("Clear waypoints")
                menu.add(if (isMapExpanded) "Show controls" else "Map only")
                menu.add("Toggle simulator")
                menu.add("Return to home")
                setOnMenuItemClickListener { item ->
                    when (item.title) {
                        "Center aircraft" -> findViewById<Button>(R.id.btnLocate).performClick()
                        "Clear waypoints" -> clearWaypoints()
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

        val tabs = TextView(this).apply {
            text = "GENERAL     CAMERA     AIRCRAFT     SPEECH     KEYS"
            setTextColor(Color.parseColor("#D7DEE5"))
            textSize = 12f
            setPadding(0, 0, 0, padding / 2)
        }
        content.addView(tabs)

        fun settingRow(label: String, field: View): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, padding / 3, 0, padding / 3)
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(field)
            return row
        }

        val altitude = EditText(this).apply {
            setText(etAltitude.text)
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            layoutParams = LinearLayout.LayoutParams((82 * resources.displayMetrics.density).toInt(), -2)
        }
        val speed = EditText(this).apply {
            setText(etSpeed.text)
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            layoutParams = LinearLayout.LayoutParams((82 * resources.displayMetrics.density).toInt(), -2)
        }
        val finish = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                resources.getStringArray(R.array.mission_finish_actions).toList()
            )
            setSelection(spFinishAction.selectedItemPosition)
        }

        content.addView(settingRow("Default altitude (20-500 m)", altitude))
        content.addView(settingRow("Default speed (1-15 m/s)", speed))
        content.addView(settingRow("Mission completion", finish))
        content.addView(TextView(this).apply {
            text = "Dynamic homepoint and flight logging are controlled by the aircraft connection."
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

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newAltitude = altitude.text.toString().toFloatOrNull()
            val newSpeed = speed.text.toString().toFloatOrNull()
            if (newAltitude == null || newAltitude !in 20f..500f) {
                altitude.error = "Enter 20-500 m"
            } else if (newSpeed == null || newSpeed !in 1f..15f) {
                speed.error = "Enter 1-15 m/s"
            } else {
                etAltitude.setText(newAltitude.toString())
                etSpeed.setText(newSpeed.toString())
                spFinishAction.setSelection(finish.selectedItemPosition)
                dialog.dismiss()
                showToast("Settings saved")
            }
        }
    }

    private fun addWaypoint(point: GeoPoint) {
        waypoints.add(PlannedWaypoint(point))
        val index = waypoints.size

        val marker = Marker(mapView).apply {
            position = point
            title = "WP $index"
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint_star)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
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
        tvMissionState.text = "Mission: Cleared. Tap map to add waypoints."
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
            .setNegativeButton("Cancel", null)
            .show()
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
                    "Bat: %s  |  Sats: %d  |  Alt: %.1f m  |  Spd: %.1f m/s",
                    batStr, state.satelliteCount, alt, spd
                )

                if (isValidLatLng(droneLat, droneLng)) {
                    val pos = GeoPoint(droneLat, droneLng)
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
                    mapView.invalidate()
                }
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
