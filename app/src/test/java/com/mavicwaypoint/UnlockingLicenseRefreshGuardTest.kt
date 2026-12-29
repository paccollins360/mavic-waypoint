package com.mavicwaypoint

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockingLicenseRefreshGuardTest {
    @Test
    fun beginReturnsCurrentRequest() {
        val guard = UnlockingLicenseRefreshGuard()
        val first = guard.begin()
        assertTrue(guard.isCurrent(first))

        val second = guard.begin()
        assertFalse(guard.isCurrent(first))
        assertTrue(guard.isCurrent(second))
    }

    @Test
    fun invalidatePreventsPreviousRequestFromUpdatingUi() {
        val guard = UnlockingLicenseRefreshGuard()
        val request = guard.begin()
        guard.invalidate()
        assertFalse(guard.isCurrent(request))
    }
}
