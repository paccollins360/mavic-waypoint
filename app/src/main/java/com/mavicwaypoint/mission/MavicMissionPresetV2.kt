package com.mavicwaypoint.mission

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
data class MavicMissionPresetV2(
    val schemaVersion: Int = 2,
    val id: String,
    val name: String,
    val units: MissionUnits = MissionUnits(),
    val defaults: MissionDefaults = MissionDefaults(),
    val homePoint: HomePointConfig = HomePointConfig(),
    val failsafe: FailsafeConfig = FailsafeConfig(),
    val constraints: MissionConstraints = MissionConstraints(),
    val waypoints: List<WaypointPreset> = emptyList()
) {
    companion object {
        val jsonParser = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }

        fun decode(rawJson: String): MavicMissionPresetV2 =
            jsonParser.decodeFromString(rawJson)
    }
}

@Serializable
data class MissionUnits(val distance: String = "ft", val speed: String = "mph")

@Serializable
enum class FlightPathPresetMode { STRAIGHT, CURVED }

@Serializable
enum class EndOfMissionRthMode { HOME_POINT_PLACEMENT, CONTROLLER_LOCATION }

@Serializable
enum class LightState { OFF, ON }

@Serializable
data class ToggleLightsConfig(
    val enabled: Boolean = true,
    val sequence: List<LightState> = listOf(LightState.OFF, LightState.ON)
)

@Serializable
data class WaypointEndActions(
    val enabled: Boolean = true,
    val staySeconds: Int = 5,
    val toggleLights: ToggleLightsConfig = ToggleLightsConfig()
)

@Serializable
data class MissionDefaults(
    val flightSpeedMph: Double = 45.0,
    val altitudeFeet: Double = 150.0,
    val flightPathMode: FlightPathPresetMode = FlightPathPresetMode.STRAIGHT,
    val sdkFlightPathMode: String = "NORMAL",
    val headingMode: String = "AUTO",
    val gimbalPitchRotationEnabled: Boolean = true,
    val repeatTimes: Int = 1,
    val waypointEndActions: WaypointEndActions = WaypointEndActions()
)

@Serializable
data class HomePointConfig(
    val placementEnabled: Boolean = true,
    val source: String = "MANUAL_MAP_PIN",
    val lat: Double? = null,
    val lng: Double? = null,
    val updatedAtEpochMs: Long? = null
)

@Serializable
data class ControllerLocationConfig(
    val followControllerEnabled: Boolean = false,
    val minUpdateIntervalSeconds: Int = 5,
    val minDistanceMeters: Double = 10.0,
    val lat: Double? = null,
    val lng: Double? = null
)

@Serializable
data class FailsafeConfig(
    val rthAltitudeFeet: Double = 150.0,
    val rthSpeedMph: Double = 45.0,
    val endOfMissionRthMode: EndOfMissionRthMode = EndOfMissionRthMode.HOME_POINT_PLACEMENT,
    val allowedEndOfMissionRthModes: List<EndOfMissionRthMode> = listOf(
        EndOfMissionRthMode.HOME_POINT_PLACEMENT,
        EndOfMissionRthMode.CONTROLLER_LOCATION
    ),
    val controllerLocation: ControllerLocationConfig = ControllerLocationConfig(),
    val finishedAction: String = "GO_HOME",
    val exitMissionOnRCSignalLost: Boolean = false,
    val rcSignalLostBehavior: String = "CONTINUE_MISSION",
    val lowBatteryAction: String = "GO_HOME",
    val lowBatteryPercent: Int = 25
)

@Serializable
data class MissionConstraints(
    val maxFlightDistanceMiles: Double = 4.0,
    val maxAltitudeFeet: Double = 1500.0,
    val minAltitudeFeet: Double = 15.0,
    val minWaypointSpacingFeet: Double = 10.0,
    val sdkSpeedCapMps: Double = 15.0
)

@Serializable
data class WaypointPreset(
    val index: Int,
    val lat: Double,
    val lng: Double,
    val altitudeFeet: Double? = null,
    val speedMph: Double? = null,
    val headingDegrees: Int = 0,
    val gimbalPitchDegrees: Double = -35.0,
    val turnMode: String = "CLOCKWISE",
    @SerialName("endActions")
    val endActionsOverride: WaypointEndActions? = null
)

private const val MPH_TO_MPS = 0.44704
private const val FEET_TO_METERS = 0.3048

data class ClampedSpeed(val requestedMps: Float, val appliedMps: Float, val wasClamped: Boolean)

fun mphToClampedMps(speedMph: Double, capMps: Double): ClampedSpeed {
    val requested = (speedMph * MPH_TO_MPS).toFloat().coerceAtLeast(0f)
    val cap = capMps.toFloat().coerceAtLeast(0.5f)
    val clamped = requested.coerceAtMost(cap)
    return ClampedSpeed(requested, clamped, requested > cap)
}

fun feetToMeters(feet: Double): Float = (feet * FEET_TO_METERS).toFloat()

fun WaypointPreset.effectiveEndActions(defaults: MissionDefaults): WaypointEndActions {
    val base = defaults.waypointEndActions
    val override = endActionsOverride ?: return base
    return WaypointEndActions(
        enabled = override.enabled,
        staySeconds = override.staySeconds.coerceAtLeast(0),
        toggleLights = ToggleLightsConfig(
            enabled = override.toggleLights.enabled,
            sequence = override.toggleLights.sequence.ifEmpty { base.toggleLights.sequence }
        )
    )
}

interface DroneLedController {
    suspend fun setNavigationLights(state: LightState): Result<Unit>
}

class WaypointEndActionHookRunner(
    private val ledController: DroneLedController,
    private val onWarning: (String) -> Unit = {}
) {
    suspend fun executeAtWaypointArrival(waypointIndex: Int, actions: WaypointEndActions) {
        if (!actions.enabled) return
        val stayMs = actions.staySeconds.coerceAtLeast(0) * 1000L
        if (stayMs > 0L) delay(stayMs)
        if (actions.toggleLights.enabled) {
            for (targetState in actions.toggleLights.sequence) {
                val result = ledController.setNavigationLights(targetState)
                if (result.isFailure) {
                    onWarning(
                        "WP $waypointIndex: failed to set LEDs to $targetState " +
                            "(${result.exceptionOrNull()?.message})"
                    )
                }
            }
        }
    }
}
