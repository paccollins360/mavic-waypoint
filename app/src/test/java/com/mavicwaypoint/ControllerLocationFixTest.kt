package com.mavicwaypoint

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerLocationFixTest {
    @Test
    fun acceptsOnlyRecentAccurateValidFixes() {
        val now = 100_000L
        val fix = ControllerLocationFix(34.0, -81.0, 25f, 90_000L)
        assertTrue(fix.isUsable(now))
        assertFalse(fix.copy(elapsedRealtimeMs = now - CONTROLLER_LOCATION_MAX_AGE_MS).isUsable(now))
        assertFalse(fix.copy(elapsedRealtimeMs = now + 1).isUsable(now))
        assertFalse(fix.copy(accuracyMeters = 101f).isUsable(now))
        assertFalse(fix.copy(accuracyMeters = 0f).isUsable(now))
        assertFalse(fix.copy(accuracyMeters = Float.NaN).isUsable(now))
        assertFalse(fix.copy(latitude = 0.0, longitude = 0.0).isUsable(now))
        assertFalse(fix.copy(latitude = Double.NaN).isUsable(now))
        assertTrue(fix.isUsableForHome(now))
        assertFalse(fix.copy(accuracyMeters = 25.1f).isUsableForHome(now))
    }

    @Test
    fun controllerHomeUpdatesAreThrottledByTimeAndDistance() {
        assertTrue(shouldUpdateControllerHome(100_000L, 0L, null))
        assertFalse(shouldUpdateControllerHome(104_999L, 100_000L, 20.0))
        assertFalse(shouldUpdateControllerHome(105_000L, 100_000L, 9.9))
        assertTrue(shouldUpdateControllerHome(105_000L, 100_000L, 10.0))
        assertTrue(shouldUpdateControllerHome(105_000L, 100_000L, null))
    }
}
