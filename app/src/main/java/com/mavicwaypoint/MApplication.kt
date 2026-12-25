package com.mavicwaypoint

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.multidex.MultiDex
import com.cySdkyc.clx.Helper

/**
 * Required bootstrap class for DJI Mobile SDK v4.
 */
class MApplication : Application() {
    interface SdkListener {
        fun onStatus(message: String)
        fun onSdkRegistered()
        fun onProductConnected()
        fun onComponentChanged()
    }

    private val sdkRegistration = lazy { DjiSdkRegistration(this) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
        sdkClassLoaderError = null
        try {
            Helper.install(this)
        } catch (error: Exception) {
            recordClassLoaderError(error)
        } catch (error: LinkageError) {
            recordClassLoaderError(error)
        }
    }

    private fun recordClassLoaderError(error: Throwable) {
        Log.e(TAG, "Failed to install the DJI SDK class loader", error)
        sdkClassLoaderError = generateSequence(error) { it.cause }
            .take(8)
            .joinToString("\nCaused by: ") {
                "${it.javaClass.name}: ${it.message ?: "(no message)"}"
            }
    }

    fun registerSdkIfNeeded(listener: SdkListener) =
        sdkRegistration.value.registerSdkIfNeeded(listener)

    fun removeSdkListener(listener: SdkListener) {
        if (sdkRegistration.isInitialized()) {
            sdkRegistration.value.removeSdkListener(listener)
        }
    }

    companion object {
        private const val TAG = "MApplication"
        var sdkClassLoaderError: String? = null
            private set
    }
}
