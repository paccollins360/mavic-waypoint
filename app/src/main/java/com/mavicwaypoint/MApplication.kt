package com.mavicwaypoint

import android.app.Application
import android.content.Context
import android.os.Build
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

    private var sdkController: DjiSdkController? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
        sdkClassLoaderError = null
        try {
            Helper.install(this)
            try {
                Class.forName(
                    "dji.sdk.sdkmanager.DJISDKManager\$SDKManagerCallback",
                    false,
                    classLoader
                )
            } catch (error: ClassNotFoundException) {
                try {
                    System.loadLibrary("Sdkyclx_clx")
                } catch (nativeError: LinkageError) {
                    throw IllegalStateException("DJI native loader could not be loaded", nativeError)
                }
                throw IllegalStateException("DJI loader returned, but its SDK classes are unavailable", error)
            }
        } catch (error: Exception) {
            recordClassLoaderError(error)
        } catch (error: LinkageError) {
            recordClassLoaderError(error)
        }
    }

    private fun recordClassLoaderError(error: Throwable) {
        Log.e(TAG, "Failed to install the DJI SDK class loader", error)
        val details = generateSequence(error) { it.cause }
            .take(8)
            .joinToString("\nCaused by: ") {
                "${it.javaClass.name}: ${it.message ?: "(no message)"}"
            }
        sdkClassLoaderError = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            "\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}" +
            "\nSupported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}" +
            "\n$details"
    }

    fun registerSdkIfNeeded(listener: SdkListener) {
        check(sdkClassLoaderError == null) { "DJI class loader initialization failed" }
        val controller = sdkController ?: DjiSdkController(this).also { sdkController = it }
        controller.registerSdkIfNeeded(listener)
    }

    fun removeSdkListener(listener: SdkListener) {
        sdkController?.removeSdkListener(listener)
    }

    companion object {
        private const val TAG = "MApplication"
        var sdkClassLoaderError: String? = null
            private set
    }
}
