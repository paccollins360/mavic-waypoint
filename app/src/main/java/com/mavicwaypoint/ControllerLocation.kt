package com.mavicwaypoint

internal const val CONTROLLER_LOCATION_MAX_AGE_MS = 30_000L
internal const val CONTROLLER_HOME_MAX_ACCURACY_METERS = 25f

internal fun controllerLocationIsFresh(
    latitude: Double,
    longitude: Double,
    fixElapsedMs: Long,
    nowElapsedMs: Long
): Boolean =
    latitude.isFinite() && longitude.isFinite() &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
        (latitude != 0.0 || longitude != 0.0) &&
        fixElapsedMs > 0 && nowElapsedMs >= fixElapsedMs &&
        nowElapsedMs - fixElapsedMs <= CONTROLLER_LOCATION_MAX_AGE_MS

internal fun controllerLocationIsSuitableForHome(accuracyMeters: Float?): Boolean =
    accuracyMeters != null && accuracyMeters.isFinite() &&
        accuracyMeters in 0f..CONTROLLER_HOME_MAX_ACCURACY_METERS
