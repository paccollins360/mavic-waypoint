package com.mavicwaypoint.mission

import dji.common.mission.waypoint.Waypoint
import dji.common.mission.waypoint.WaypointAction
import dji.common.mission.waypoint.WaypointActionType
import dji.common.mission.waypoint.WaypointMission
import dji.common.mission.waypoint.WaypointMissionFinishedAction
import dji.common.mission.waypoint.WaypointMissionFlightPathMode
import dji.common.mission.waypoint.WaypointMissionHeadingMode
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class ValidationSeverity { INFO, WARNING, ERROR }

data class MissionValidationWarning(
    val code: String,
    val severity: ValidationSeverity,
    val message: String
)

data class HomePointTarget(val lat: Double, val lng: Double, val source: String)

data class MappedWaypointMission(
    val builder: WaypointMission.Builder,
    val warnings: List<MissionValidationWarning>,
    val deferredEndActionsByWaypointIndex: Map<Int, WaypointEndActions>,
    val homePointTarget: HomePointTarget?,
    val shouldTrackControllerForRth: Boolean
)

class MissionPresetMapperException(message: String) : IllegalArgumentException(message)

fun MavicMissionPresetV2.toWaypointMissionBuilder(strict: Boolean = false): MappedWaypointMission {
    val warnings = mutableListOf<MissionValidationWarning>()
    val builder = WaypointMission.Builder()

    if (waypoints.size < 2) {
        val message = if (waypoints.isEmpty()) "Preset has no waypoints." else "Preset needs at least two waypoints."
        val code = if (waypoints.isEmpty()) "EMPTY_WAYPOINTS" else "TOO_FEW_WAYPOINTS"
        warnings += MissionValidationWarning(code, ValidationSeverity.ERROR, message)
        if (strict) throw MissionPresetMapperException(message)
    }

    val validWaypoints = waypoints.mapIndexedNotNull { index, waypoint ->
        if (isValidCoordinate(waypoint.lat, waypoint.lng)) {
            index to waypoint
        } else {
            val message = "Waypoint $index has invalid coordinates."
            warnings += MissionValidationWarning("INVALID_COORDS", ValidationSeverity.ERROR, message)
            if (strict) throw MissionPresetMapperException(message)
            null
        }
    }
    if (validWaypoints.size < 2 && waypoints.size >= 2) {
        val message = "Preset has fewer than two valid waypoints."
        warnings += MissionValidationWarning(
            "INSUFFICIENT_VALID_WAYPOINTS",
            ValidationSeverity.ERROR,
            message
        )
        if (strict) throw MissionPresetMapperException(message)
    }

    val minAltitudeFeet = constraints.minAltitudeFeet.coerceAtLeast(0.0)
    val maxAltitudeFeet = constraints.maxAltitudeFeet.coerceAtLeast(minAltitudeFeet)
    if (
        minAltitudeFeet != constraints.minAltitudeFeet ||
        maxAltitudeFeet != constraints.maxAltitudeFeet
    ) {
        val message = "Altitude constraints are invalid."
        warnings += MissionValidationWarning(
            "INVALID_ALTITUDE_CONSTRAINTS",
            ValidationSeverity.ERROR,
            message
        )
        if (strict) throw MissionPresetMapperException(message)
    }

    val hasAnyEndActions = validWaypoints.any { (_, waypoint) ->
        waypoint.effectiveEndActions(defaults).enabled
    }
    val flightPathMode = when {
        defaults.flightPathMode == FlightPathPresetMode.CURVED && hasAnyEndActions -> {
            warnings += MissionValidationWarning(
                "CURVED_WITH_ACTIONS",
                ValidationSeverity.WARNING,
                "Forcing NORMAL (straight) segments for arrival actions."
            )
            WaypointMissionFlightPathMode.NORMAL
        }
        defaults.flightPathMode == FlightPathPresetMode.CURVED -> WaypointMissionFlightPathMode.CURVED
        else -> WaypointMissionFlightPathMode.NORMAL
    }
    builder.flightPathMode(flightPathMode)

    val sdkSpeedCap = constraints.sdkSpeedCapMps.toFloat().coerceIn(2f, 15f)
    if (sdkSpeedCap.toDouble() != constraints.sdkSpeedCapMps) {
        warnings += MissionValidationWarning(
            "SDK_SPEED_CAP_CLAMPED",
            ValidationSeverity.WARNING,
            "Clamped SDK speed cap to ${"%.1f".format(Locale.US, sdkSpeedCap)} m/s."
        )
    }
    val missionSpeed = mphToClampedMps(defaults.flightSpeedMph, sdkSpeedCap.toDouble())
    if (missionSpeed.wasClamped) {
        warnings += MissionValidationWarning(
            "SPEED_CLAMPED",
            ValidationSeverity.WARNING,
            "Clamped ${defaults.flightSpeedMph} mph to " +
                "${"%.1f".format(Locale.US, missionSpeed.appliedMps)} m/s."
        )
    }
    builder
        .autoFlightSpeed(missionSpeed.appliedMps.coerceIn(2f, sdkSpeedCap))
        .maxFlightSpeed(sdkSpeedCap)

    val headingMode = when (defaults.headingMode.uppercase()) {
        "USING_INITIAL_DIRECTION" -> WaypointMissionHeadingMode.USING_INITIAL_DIRECTION
        "CONTROL_BY_REMOTE_CONTROLLER" -> WaypointMissionHeadingMode.CONTROL_BY_REMOTE_CONTROLLER
        "TOWARD_POINT_OF_INTEREST" -> WaypointMissionHeadingMode.TOWARD_POINT_OF_INTEREST
        else -> WaypointMissionHeadingMode.AUTO
    }
    builder
        .headingMode(headingMode)
        .repeatTimes(defaults.repeatTimes.coerceIn(1, 255))
        .setGimbalPitchRotationEnabled(defaults.gimbalPitchRotationEnabled)
        .setExitMissionOnRCSignalLostEnabled(failsafe.exitMissionOnRCSignalLost)
        .finishedAction(
            when (failsafe.finishedAction.uppercase()) {
                "AUTO_LAND" -> WaypointMissionFinishedAction.AUTO_LAND
                "GO_FIRST_WAYPOINT" -> WaypointMissionFinishedAction.GO_FIRST_WAYPOINT
                "NO_ACTION" -> WaypointMissionFinishedAction.NO_ACTION
                else -> WaypointMissionFinishedAction.GO_HOME
            }
        )

    val homePointTarget = when {
        homePoint.lat == null && homePoint.lng == null -> null
        homePoint.lat != null && homePoint.lng != null &&
            isValidCoordinate(homePoint.lat, homePoint.lng) ->
            HomePointTarget(homePoint.lat, homePoint.lng, homePoint.source)
        else -> {
            val message = "Home point coordinates are incomplete or invalid."
            warnings += MissionValidationWarning("INVALID_HOME_POINT", ValidationSeverity.ERROR, message)
            if (strict) throw MissionPresetMapperException(message)
            null
        }
    }

    val shouldTrackControllerForRth =
        failsafe.endOfMissionRthMode == EndOfMissionRthMode.CONTROLLER_LOCATION ||
            failsafe.controllerLocation.followControllerEnabled

    val deferredHooks = mutableMapOf<Int, WaypointEndActions>()
    val djiWaypoints = mutableListOf<Waypoint>()

    validWaypoints.forEach { (sourceIndex, waypoint) ->
        val requestedAltitude = waypoint.altitudeFeet ?: defaults.altitudeFeet
        val altitudeFeet = requestedAltitude.coerceIn(
            minAltitudeFeet,
            maxAltitudeFeet
        )
        if (altitudeFeet != requestedAltitude) {
            warnings += MissionValidationWarning(
                "ALTITUDE_CLAMPED",
                ValidationSeverity.WARNING,
                "Clamped waypoint $sourceIndex altitude to $altitudeFeet ft."
            )
        }

        val requestedSpeed = waypoint.speedMph ?: defaults.flightSpeedMph
        val waypointSpeed = mphToClampedMps(requestedSpeed, sdkSpeedCap.toDouble())
        if (waypointSpeed.wasClamped) {
            warnings += MissionValidationWarning(
                "WAYPOINT_SPEED_CLAMPED",
                ValidationSeverity.WARNING,
                "Clamped waypoint $sourceIndex speed to " +
                    "${"%.1f".format(Locale.US, waypointSpeed.appliedMps)} m/s."
            )
        }

        val djiWaypoint = Waypoint(waypoint.lat, waypoint.lng, feetToMeters(altitudeFeet)).apply {
            speed = waypointSpeed.appliedMps.coerceIn(2f, sdkSpeedCap)
            gimbalPitch = waypoint.gimbalPitchDegrees.toFloat()
            cornerRadiusInMeters = if (flightPathMode == WaypointMissionFlightPathMode.CURVED) 5f else 0.2f
        }
        val actions = waypoint.effectiveEndActions(defaults)
        if (actions.enabled) {
            val stayMs = (actions.staySeconds.coerceAtLeast(0) * 1000L)
                .coerceIn(0L, 32767L)
                .toInt()
            if (stayMs > 0) djiWaypoint.addAction(WaypointAction(WaypointActionType.STAY, stayMs))
            deferredHooks[djiWaypoints.size] = actions
        }
        djiWaypoints += djiWaypoint
    }

    if (djiWaypoints.size >= 2) {
        val totalMiles = validWaypoints.zipWithNext { firstEntry, secondEntry ->
            haversineMeters(
                firstEntry.second.lat,
                firstEntry.second.lng,
                secondEntry.second.lat,
                secondEntry.second.lng
            )
        }.sum() / 1609.344
        if (totalMiles > constraints.maxFlightDistanceMiles) {
            warnings += MissionValidationWarning(
                "ROUTE_EXCEEDS_MAX_DISTANCE",
                ValidationSeverity.WARNING,
                "Path ${"%.2f".format(Locale.US, totalMiles)} mi exceeds max " +
                    "${constraints.maxFlightDistanceMiles} mi."
            )
        }
    }

    djiWaypoints.forEach { builder.addWaypoint(it) }
    return MappedWaypointMission(
        builder,
        warnings,
        deferredHooks,
        homePointTarget,
        shouldTrackControllerForRth
    )
}

private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
    lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val earthRadiusMeters = 6_371_000.0
    val deltaLatitude = Math.toRadians(lat2 - lat1)
    val deltaLongitude = Math.toRadians(lon2 - lon1)
    val a = (
        sin(deltaLatitude / 2).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(deltaLongitude / 2).let { it * it }
        ).coerceIn(0.0, 1.0)
    return 2 * earthRadiusMeters * atan2(sqrt(a), sqrt(1 - a))
}
