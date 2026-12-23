package com.mavicwaypoint.mission

import dji.common.error.DJIError
import dji.common.model.LocationCoordinate2D
import dji.common.util.CommonCallbacks
import dji.sdk.flightcontroller.FlightController
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GpsFix(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float? = null,
    val timestampMs: Long
)

sealed interface HomePointUpdateResult {
    data class Applied(
        val lat: Double,
        val lng: Double,
        val distanceFromPreviousMeters: Double?
    ) : HomePointUpdateResult

    data class Throttled(
        val reason: String,
        val elapsedMs: Long,
        val distanceMeters: Double
    ) : HomePointUpdateResult

    data class Rejected(val reason: String) : HomePointUpdateResult
    data class Failed(val errorMessage: String) : HomePointUpdateResult
}

interface FlightControllerHomePointApi {
    suspend fun setHomeLocation(coordinate: LocationCoordinate2D): DJIError?
}

class DjiFlightControllerHomePointApi(
    private val flightControllerProvider: () -> FlightController?
) : FlightControllerHomePointApi {
    override suspend fun setHomeLocation(coordinate: LocationCoordinate2D): DJIError? {
        val flightController = flightControllerProvider()
            ?: return DJIError.COMMON_EXECUTION_FAILED

        return suspendCancellableCoroutine { continuation ->
            flightController.setHomeLocation(
                coordinate,
                object : CommonCallbacks.CompletionCallback<DJIError> {
                    override fun onResult(error: DJIError?) {
                        if (continuation.isActive) continuation.resume(error)
                    }
                }
            )
        }
    }
}

class ControllerHomePointUpdater(
    private val config: ControllerLocationConfig,
    private val homePointApi: FlightControllerHomePointApi,
    private val maxAccuracyMeters: Float = 25f,
    private val onStatus: (String) -> Unit = {}
) {
    private val mutex = Mutex()
    private var lastAppliedFix: GpsFix? = config.lat?.let { lat ->
        config.lng?.let { lng ->
            if (isValidCoordinate(lat, lng)) GpsFix(lat, lng, null, 0L) else null
        }
    }

    init {
        require(maxAccuracyMeters.isFinite() && maxAccuracyMeters > 0f) {
            "maxAccuracyMeters must be finite and positive."
        }
    }

    suspend fun onGpsFix(fix: GpsFix): HomePointUpdateResult = mutex.withLock {
        if (!config.followControllerEnabled) {
            return HomePointUpdateResult.Rejected("followControllerEnabled is false")
        }
        if (!isValidCoordinate(fix.lat, fix.lng)) {
            return HomePointUpdateResult.Rejected("Invalid GPS coordinates")
        }
        if (fix.timestampMs <= 0L) {
            return HomePointUpdateResult.Rejected("Invalid GPS timestamp")
        }
        fix.accuracyMeters?.let { accuracy ->
            if (!accuracy.isFinite() || accuracy < 0f || accuracy > maxAccuracyMeters) {
                return HomePointUpdateResult.Rejected(
                    "GPS accuracy $accuracy m is outside the accepted range"
                )
            }
        }

        val previous = lastAppliedFix
        if (previous != null && previous.timestampMs > 0L && fix.timestampMs < previous.timestampMs) {
            return HomePointUpdateResult.Rejected("Stale GPS fix")
        }

        val minIntervalMs = config.minUpdateIntervalSeconds.coerceAtLeast(1) * 1000L
        val elapsedMs = if (previous != null && previous.timestampMs > 0L) {
            (fix.timestampMs - previous.timestampMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        val distanceMeters = previous?.let {
            haversineMeters(it.lat, it.lng, fix.lat, fix.lng)
        } ?: Double.MAX_VALUE

        if (
            previous != null &&
            elapsedMs < minIntervalMs &&
            distanceMeters < config.minDistanceMeters.coerceAtLeast(0.0)
        ) {
            return HomePointUpdateResult.Throttled(
                "Within interval and distance thresholds",
                elapsedMs,
                distanceMeters
            )
        }

        val error = homePointApi.setHomeLocation(LocationCoordinate2D(fix.lat, fix.lng))
        if (error != null) {
            val message = error.description ?: "DJI setHomeLocation failed"
            onStatus("Home point update failed: $message")
            return HomePointUpdateResult.Failed(message)
        }

        lastAppliedFix = fix
        onStatus("Updated DJI home point to ${fix.lat}, ${fix.lng}")
        HomePointUpdateResult.Applied(
            fix.lat,
            fix.lng,
            previous?.let { distanceMeters }
        )
    }

    suspend fun reset() {
        mutex.withLock { lastAppliedFix = null }
    }

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat.isFinite() &&
            lng.isFinite() &&
            lat in -90.0..90.0 &&
            lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0)

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusMeters = 6_371_000.0
        val deltaLatitude = Math.toRadians(lat2 - lat1)
        val deltaLongitude = Math.toRadians(lon2 - lon1)
        val a = (
            sin(deltaLatitude / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(deltaLongitude / 2).let { it * it }
            ).coerceIn(0.0, 1.0)
        return 2 * earthRadiusMeters * atan2(sqrt(a), sqrt(1 - a))
    }
}
