package com.mavicwaypoint

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockLicenseStateTest {
    @Test
    fun disableOnlyTargetsTheCurrentlyEnabledLicense() {
        assertTrue(canDisableSelectedLicense(12, 12))
        assertFalse(canDisableSelectedLicense(12, 13))
        assertFalse(canDisableSelectedLicense(12, null))
    }
}
