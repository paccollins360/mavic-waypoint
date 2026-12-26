package com.mavicwaypoint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightDisplaySettingsTest {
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
