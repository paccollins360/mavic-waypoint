package com.mavicwaypoint

import dji.common.mission.waypoint.WaypointActionType

internal data class WaypointActionOption(
    val type: WaypointActionType,
    val label: String,
    val parameterHint: String? = null,
    val minimum: Int? = null,
    val maximum: Int? = null,
    val experimental: Boolean = false
) {
    fun accepts(value: Int): Boolean =
        (minimum == null || value >= minimum) && (maximum == null || value <= maximum)
}

internal data class PlannedWaypointAction(val option: WaypointActionOption, val parameter: Int) {
    fun description(): String = buildString {
        append(option.label)
        if (option.parameterHint != null) append(" ($parameter)")
    }
}

internal val waypointActionOptions = listOf(
    WaypointActionOption(WaypointActionType.STAY, "Stay", "Duration in milliseconds (0–32767)", 0, 32767),
    WaypointActionOption(WaypointActionType.START_TAKE_PHOTO, "Take photo"),
    WaypointActionOption(WaypointActionType.START_RECORD, "Start recording"),
    WaypointActionOption(WaypointActionType.STOP_RECORD, "Stop recording"),
    WaypointActionOption(WaypointActionType.ROTATE_AIRCRAFT, "Rotate aircraft", "Heading in degrees (-180 to 180)", -180, 180),
    WaypointActionOption(WaypointActionType.GIMBAL_PITCH, "Set gimbal pitch", "Pitch in degrees (-90 to 0)", -90, 0),
    WaypointActionOption(WaypointActionType.CAMERA_ZOOM, "Camera zoom", "Raw DJI parameter", experimental = true),
    WaypointActionOption(WaypointActionType.CAMERA_FOCUS, "Camera focus", "Raw DJI parameter", experimental = true),
    WaypointActionOption(WaypointActionType.PHOTO_GROUPING, "Photo grouping", "Raw DJI parameter", experimental = true),
    WaypointActionOption(WaypointActionType.FINE_TUNE_GIMBAL_PITCH, "Fine-tune gimbal pitch", "Raw DJI parameter", experimental = true),
    WaypointActionOption(WaypointActionType.RESET_GIMBAL_YAW, "Reset gimbal yaw", "Raw DJI parameter", experimental = true)
)
