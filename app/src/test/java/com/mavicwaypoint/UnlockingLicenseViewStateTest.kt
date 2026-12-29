package com.mavicwaypoint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockingLicenseViewStateTest {
    @Test
    fun disconnectedStateRequiresAircraft() {
        val state = UnlockingLicenseViewStateFactory.disconnected("App")
        assertEquals("Aircraft required", state.status)
        assertEquals("Disconnected", state.badge)
    }

    @Test
    fun loadedStateUsesPluralCount() {
        val state = UnlockingLicenseViewStateFactory.loaded(3, "Aircraft")
        assertEquals("3 licenses loaded", state.status)
        assertEquals("Loaded", state.badge)
    }

    @Test
    fun unsupportedStateIsNotReportedAsEmpty() {
        val state = UnlockingLicenseViewStateFactory.unavailable("Aircraft")
        assertTrue(state.status.contains("not available"))
        assertEquals("Unavailable", state.badge)
    }
}
