package com.mavicwaypoint.mission

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedMission(
    val version: Int = 1,
    val altitude: Float,
    val speed: Float,
    val finishAction: Int,
    val waypoints: List<SavedWaypoint>,
    val home: SavedMissionHome = SavedMissionHome()
) {
    fun validate() {
        require(version == 1) { "Unsupported mission version" }
        require(altitude.isFinite() && altitude in 5f..120f) { "Invalid default altitude" }
        require(speed.isFinite() && speed in 1f..15f) { "Invalid default speed" }
        require(finishAction in 0..2) { "Invalid finish action" }
        require(home.isValid()) { "Invalid mission home point" }
        waypoints.forEachIndexed { index, waypoint ->
            require(waypoint.latitude.isFinite() && waypoint.latitude in -90.0..90.0 &&
                waypoint.longitude.isFinite() && waypoint.longitude in -180.0..180.0) {
                "Invalid coordinates for waypoint ${index + 1}"
            }
            require(waypoint.altitude == null ||
                (waypoint.altitude.isFinite() && waypoint.altitude in 5f..120f)) {
                "Invalid altitude for waypoint ${index + 1}"
            }
            require(waypoint.speed == null ||
                (waypoint.speed.isFinite() && waypoint.speed in 1f..15f)) {
                "Invalid speed for waypoint ${index + 1}"
            }
            require(waypoint.actions.size <= 15 && waypoint.actions.all { it.isValid() }) {
                "Invalid actions for waypoint ${index + 1}"
            }
        }
    }

    fun encode(): String {
        validate()
        return Json.encodeToString(this)
    }

    companion object {
        fun decode(raw: String): SavedMission = try {
            Json.decodeFromString<SavedMission>(raw).also { it.validate() }
        } catch (error: SerializationException) {
            throw IllegalArgumentException("Invalid saved mission data", error)
        }
    }
}

@Serializable
enum class MissionHomeMode { AIRCRAFT, FIXED, CONTROLLER }

@Serializable
data class SavedMissionHome(
    val mode: MissionHomeMode = MissionHomeMode.AIRCRAFT,
    val latitude: Double? = null,
    val longitude: Double? = null
) {
    fun isValid(): Boolean {
        if (latitude == null && longitude == null) return true
        return latitude != null && longitude != null &&
            latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            (latitude != 0.0 || longitude != 0.0)
    }
}

@Serializable
data class SavedWaypoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Float? = null,
    val speed: Float? = null,
    val actions: List<SavedAction> = emptyList(),
    val frontLight: LightState? = null
)

@Serializable
data class SavedAction(val type: String, val parameter: Int) {
    fun isValid(): Boolean = when (type) {
        "STAY" -> parameter in 1000..6000 && parameter % 1000 == 0
        "START_TAKE_PHOTO", "START_RECORD", "STOP_RECORD" -> parameter == 0
        else -> false
    }
}
