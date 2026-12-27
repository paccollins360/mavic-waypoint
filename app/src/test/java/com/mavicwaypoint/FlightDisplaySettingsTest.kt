package com.mavicwaypoint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightDisplaySettingsTest {
    @Test
    fun mapboxTileUrlUsesXyzCoordinatesAndPublicToken() {
        assertEquals(
            "https://api.mapbox.com/v4/mapbox.satellite/12/123/456.jpg?access_token=pk.example_token",
            mapboxTileUrl("pk.example_token", 12, 123, 456)
        )
        assertTrue(isMapboxPublicToken("pk.example_token"))
        assertFalse(isMapboxPublicToken("sk.example"))
        assertFalse(isMapboxPublicToken("pk."))
        assertFalse(isMapboxPublicToken("pk.token?extra=1"))
    }

    @Test
    fun mapboxAccessReportsAuthenticationAndNetworkErrors() {
        assertEquals(null, mapboxResponseError(200, "image/jpeg"))
        assertTrue(mapboxResponseError(200, "text/html")!!.contains("non-image"))
        assertTrue(mapboxResponseError(401, null)!!.contains("token"))
        assertTrue(mapboxResponseError(403, null)!!.contains("restrictions"))
        assertTrue(mapboxResponseError(429, null)!!.contains("rate limit"))
        assertTrue(mapboxResponseError(500, null)!!.contains("500"))
    }

    @Test
    fun mapSourcePreservesExistingPreferences() {
        assertEquals(MapSource.STREET, MapSource.fromPreferences(null, false))
        assertEquals(MapSource.USGS, MapSource.fromPreferences(null, true))
        assertEquals(MapSource.MAPBOX, MapSource.fromPreferences("MAPBOX", true))
        assertEquals(MapSource.STREET, MapSource.fromPreferences("STREET", true))
    }

    @Test
    fun convertsDistanceAndSpeedForSelectedUnits() {
        val imperial = FlightDisplaySettings(units = DisplayUnits.IMPERIAL)
        assertEquals(328.084, imperial.distance(100.0), 0.001)
        assertEquals(100.0, imperial.meters(imperial.distance(100.0)), 0.000001)
        assertEquals(22.369, imperial.speed(10.0), 0.001)

        val metricKmh = FlightDisplaySettings(units = DisplayUnits.METRIC_KMH)
        assertEquals(100.0, metricKmh.distance(100.0), 0.0)
        assertEquals(36.0, metricKmh.speed(10.0), 0.0)
    }

    @Test
    fun warningsUseStrictThresholdsAndIgnoreUnknownValues() {
        val settings = FlightDisplaySettings(batteryWarningPercent = 50, satelliteWarningCount = 6)
        assertTrue(settings.warnings(-1, null).isEmpty())
        assertTrue(settings.warnings(50, 6).isEmpty())
        assertEquals(
            listOf(FlightWarningKind.BATTERY, FlightWarningKind.SATELLITES),
            settings.warnings(49, 5).map { it.kind }
        )
        assertEquals(FlightWarningKind.SATELLITES, settings.warnings(100, 0).single().kind)
    }
}
