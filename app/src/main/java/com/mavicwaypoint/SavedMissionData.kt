package com.mavicwaypoint

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
internal data class SavedMissionData(
    val name: String = "",
    val defaultAltitude: String,
    val defaultSpeed: String,
    val finishAction: Int,
    val waypoints: List<SavedWaypointData>
)

@Serializable
internal data class SavedWaypointData(
    val lat: Double,
    val lng: Double,
    val altitude: Float? = null,
    val speed: Float? = null,
    val frontLight: String? = null,
    val actions: List<SavedActionData>
)

@Serializable
internal data class SavedActionData(val type: String, val parameter: Int, val label: String)

internal fun decodeSavedMission(raw: String): SavedMissionData {
    val mission = Json.decodeFromString<SavedMissionData>(raw)
    require(mission.defaultAltitude.toFloatOrNull()?.let { it.isFinite() && it in 5f..120f } == true)
    require(mission.defaultSpeed.toFloatOrNull()?.let { it.isFinite() && it in 1f..15f } == true)
    require(mission.finishAction in 0..2)
    require(mission.waypoints.size >= 2)
    mission.waypoints.forEach { waypoint ->
        require(waypoint.lat.isFinite() && waypoint.lng.isFinite())
        require(waypoint.lat in -90.0..90.0 && waypoint.lng in -180.0..180.0)
        require(waypoint.lat != 0.0 || waypoint.lng != 0.0)
        require(waypoint.altitude == null || waypoint.altitude.isFinite() && waypoint.altitude in 5f..120f)
        require(waypoint.speed == null || waypoint.speed.isFinite() && waypoint.speed in 1f..15f)
        require(waypoint.frontLight == null || waypoint.frontLight == "ON" || waypoint.frontLight == "OFF")
        require(waypoint.actions.size <= 15)
        waypoint.actions.forEach { action ->
            require(
                when (action.type) {
                    "STAY" -> action.parameter in 1000..6000 && action.parameter % 1000 == 0
                    "START_TAKE_PHOTO", "START_RECORD", "STOP_RECORD" -> action.parameter == 0
                    else -> false
                }
            )
        }
    }
    return mission
}
