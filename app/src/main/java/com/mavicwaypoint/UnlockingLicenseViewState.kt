package com.mavicwaypoint

data class UnlockingLicenseViewState(
    val title: String,
    val source: String,
    val status: String,
    val badge: String
)

object UnlockingLicenseViewStateFactory {
    fun notLoaded(selected: String): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            "$selected unlock licenses",
            if (selected == "App") "DJI account" else "Connected aircraft",
            "Not loaded",
            "Not loaded"
        )

    fun disconnected(selected: String): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            "$selected unlock licenses",
            "DJI license service",
            "Aircraft required",
            "Disconnected"
        )

    fun unavailable(selected: String): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            "$selected unlock licenses",
            "DJI license service",
            "License API not available",
            "Unavailable"
        )

    fun empty(selected: String): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            "$selected unlock licenses",
            "DJI license service",
            "No licenses found",
            "Empty"
        )

    fun loaded(count: Int, selected: String, name: String? = null): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            name ?: "$selected unlock licenses",
            "DJI license service",
            if (count == 1) "1 license loaded" else "$count licenses loaded",
            "Loaded"
        )

    fun error(message: String, selected: String): UnlockingLicenseViewState =
        UnlockingLicenseViewState(
            "$selected unlock licenses",
            "DJI license service",
            message,
            "Error"
        )
}
