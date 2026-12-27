package com.mavicwaypoint

internal fun canDisableSelectedLicense(selectedId: Int, enabledId: Int?): Boolean =
    enabledId != null && selectedId == enabledId
