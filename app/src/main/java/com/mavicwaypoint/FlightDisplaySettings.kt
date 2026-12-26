package com.mavicwaypoint

import android.content.Context

internal enum class DisplayUnits(val label: String) {
    METRIC_MS("Metric (m/s)"),
    METRIC_KMH("Metric (km/h)"),
    IMPERIAL("Imperial")
}

internal enum class FlightWarningKind { BATTERY, SATELLITES }

internal data class FlightWarning(val kind: FlightWarningKind, val message: String)

internal enum class MapSource(val label: String) {
    STREET("Street"),
    USGS("USGS imagery (US)"),
    MAPBOX("Mapbox satellite");

    companion object {
        fun fromPreferences(name: String?, legacySatellite: Boolean): MapSource =
            values().find { it.name == name } ?: if (legacySatellite) USGS else STREET
    }
}

internal data class FlightDisplaySettings(
    val units: DisplayUnits = DisplayUnits.METRIC_MS,
    val mapSource: MapSource = MapSource.STREET,
    val autoZoom: Boolean = false,
    val safeRadiusMeters: Float = 500f,
    val showHomeOrientation: Boolean = false,
    val showCoordinates: Boolean = false,
    val altitudeSpeech: Boolean = false,
    val distanceSpeech: Boolean = false,
    val speedSpeech: Boolean = false,
    val batterySpeech: Boolean = false,
    val warningIntervalSeconds: Int = 60,
    val batteryWarningPercent: Int = 50,
    val satelliteWarningCount: Int = 6
) {
    fun distance(meters: Double): Double = if (units == DisplayUnits.IMPERIAL) meters * 3.280839895 else meters
    fun meters(distance: Double): Double = if (units == DisplayUnits.IMPERIAL) distance / 3.280839895 else distance
    fun speed(metersPerSecond: Double): Double = when (units) {
        DisplayUnits.METRIC_MS -> metersPerSecond
        DisplayUnits.METRIC_KMH -> metersPerSecond * 3.6
        DisplayUnits.IMPERIAL -> metersPerSecond * 2.236936292
    }

    val distanceUnit: String get() = if (units == DisplayUnits.IMPERIAL) "ft" else "m"
    val speedUnit: String get() = when (units) {
        DisplayUnits.METRIC_MS -> "m/s"
        DisplayUnits.METRIC_KMH -> "km/h"
        DisplayUnits.IMPERIAL -> "mph"
    }

    fun warnings(batteryPercent: Int, satellites: Int?): List<FlightWarning> = buildList {
        if (batteryPercent in 0 until batteryWarningPercent) {
            add(FlightWarning(FlightWarningKind.BATTERY, "Battery low: $batteryPercent%"))
        }
        if (satellites != null && satellites in 0 until satelliteWarningCount) {
            add(FlightWarning(FlightWarningKind.SATELLITES, "Low satellites: $satellites"))
        }
    }

    fun save(context: Context) {
        context.getSharedPreferences("flight_display", Context.MODE_PRIVATE).edit()
            .putString("units", units.name)
            .putString("map_source", mapSource.name)
            .putBoolean("auto_zoom", autoZoom)
            .putFloat("safe_radius_meters", safeRadiusMeters)
            .putBoolean("home_orientation", showHomeOrientation)
            .putBoolean("coordinates", showCoordinates)
            .putBoolean("altitude_speech", altitudeSpeech)
            .putBoolean("distance_speech", distanceSpeech)
            .putBoolean("speed_speech", speedSpeech)
            .putBoolean("battery_speech", batterySpeech)
            .putInt("warning_interval", warningIntervalSeconds)
            .putInt("battery_warning", batteryWarningPercent)
            .putInt("satellite_warning", satelliteWarningCount)
            .apply()
    }

    companion object {
        fun load(context: Context): FlightDisplaySettings {
            val prefs = context.getSharedPreferences("flight_display", Context.MODE_PRIVATE)
            return FlightDisplaySettings(
                units = DisplayUnits.values().find { it.name == prefs.getString("units", null) }
                    ?: DisplayUnits.METRIC_MS,
                mapSource = MapSource.fromPreferences(
                    prefs.getString("map_source", null), prefs.getBoolean("satellite_map", false)
                ),
                autoZoom = prefs.getBoolean("auto_zoom", false),
                safeRadiusMeters = prefs.getFloat("safe_radius_meters", 500f),
                showHomeOrientation = prefs.getBoolean("home_orientation", false),
                showCoordinates = prefs.getBoolean("coordinates", false),
                altitudeSpeech = prefs.getBoolean("altitude_speech", false),
                distanceSpeech = prefs.getBoolean("distance_speech", false),
                speedSpeech = prefs.getBoolean("speed_speech", false),
                batterySpeech = prefs.getBoolean("battery_speech", false),
                warningIntervalSeconds = prefs.getInt("warning_interval", 60),
                batteryWarningPercent = prefs.getInt("battery_warning", 50),
                satelliteWarningCount = prefs.getInt("satellite_warning", 6)
            )
        }
    }
}
