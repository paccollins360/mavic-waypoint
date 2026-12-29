package com.mavicwaypoint

class UnlockingLicenseRefreshGuard {
    private var version = 0

    fun begin(): Int = ++version

    fun invalidate() {
        ++version
    }

    fun isCurrent(requestVersion: Int): Boolean = requestVersion == version
}
