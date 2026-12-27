package com.mavicwaypoint

import java.util.Locale

internal data class RouteDistanceText(val total: String, val legs: String)

internal fun formatRouteDistances(
    legsMeters: List<Double>,
    settings: FlightDisplaySettings
): RouteDistanceText {
    fun formatDistance(meters: Double): String =
        String.format(Locale.US, "%.1f %s", settings.distance(meters), settings.distanceUnit)

    return RouteDistanceText(
        total = "Route total: ${formatDistance(legsMeters.sum())}",
        legs = legsMeters.mapIndexed { index, meters ->
            "WP ${index + 1} → ${index + 2}: ${formatDistance(meters)}"
        }.joinToString("\n")
    )
}
