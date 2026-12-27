package com.mavicwaypoint

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerLocationTest {
    @Test
    fun onlyFreshValidCoordinatesAreShown() {
        assertTrue(controllerLocationIsFresh(34.0, -81.0, 1000, 31000))
        assertFalse(controllerLocationIsFresh(34.0, -81.0, 1000, 31001))
        assertFalse(controllerLocationIsFresh(34.0, -81.0, 1000, 999))
        assertFalse(controllerLocationIsFresh(Double.NaN, -81.0, 1000, 1000))
        assertFalse(controllerLocationIsFresh(91.0, -81.0, 1000, 1000))
        assertFalse(controllerLocationIsFresh(0.0, 0.0, 1000, 1000))
    }

    @Test
    fun homePointRequiresKnownAccurateFix() {
        assertTrue(controllerLocationIsSuitableForHome(25f))
        assertFalse(controllerLocationIsSuitableForHome(25.01f))
        assertFalse(controllerLocationIsSuitableForHome(null))
        assertFalse(controllerLocationIsSuitableForHome(Float.NaN))
        assertFalse(controllerLocationIsSuitableForHome(-1f))
    }
}
