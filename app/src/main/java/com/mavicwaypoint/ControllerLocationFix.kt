package com.mavicwaypoint

internal const val CONTROLLER_LOCATION_MAX_AGE_MS = 30_000L
internal const val CONTROLLER_LOCATION_MAX_ACCURACY_METERS = 100f
internal const val CONTROLLER_HOME_MAX_ACCURACY_METERS = 25f
internal const val CONTROLLER_HOME_UPDATE_INTERVAL_MS = 5_000L
internal const val CONTROLLER_HOME_MIN_DISTANCE_METERS = 10.0

internal data class ControllerLocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val elapsedRealtimeMs: Long
) {
    fun isUsable(nowMs: Long): Boolean =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            (latitude != 0.0 || longitude != 0.0) &&
            accuracyMeters.isFinite() && accuracyMeters > 0f &&
            accuracyMeters <= CONTROLLER_LOCATION_MAX_ACCURACY_METERS &&
            elapsedRealtimeMs > 0 && elapsedRealtimeMs <= nowMs &&
            nowMs - elapsedRealtimeMs < CONTROLLER_LOCATION_MAX_AGE_MS

    fun isUsableForHome(nowMs: Long): Boolean =
        isUsable(nowMs) && accuracyMeters <= CONTROLLER_HOME_MAX_ACCURACY_METERS
}

internal fun shouldUpdateControllerHome(nowMs: Long, lastAttemptMs: Long, distanceMeters: Double?): Boolean =
    (lastAttemptMs == 0L || nowMs - lastAttemptMs >= CONTROLLER_HOME_UPDATE_INTERVAL_MS) &&
        (distanceMeters == null || distanceMeters >= CONTROLLER_HOME_MIN_DISTANCE_METERS)
