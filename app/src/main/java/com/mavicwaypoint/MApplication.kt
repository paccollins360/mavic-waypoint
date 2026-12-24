package com.mavicwaypoint

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.multidex.MultiDex
import dji.common.error.DJIError
import dji.common.error.DJISDKError
import dji.sdk.base.BaseComponent
import dji.sdk.base.BaseProduct
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val registrationStarted = AtomicBoolean(false)
    private val listeners = CopyOnWriteArraySet<SdkListener>()
    private var lastStatus: String? = null
    private var sdkRegistered = false
    private var productConnected = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
        sdkClassLoaderError = null
        try {
            val helperClass = Class.forName("com.secneo.sdk.Helper")
            helperClass.getMethod("install", Application::class.java).invoke(null, this)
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

    fun registerSdkIfNeeded(listener: SdkListener) {
        listeners.add(listener)
        mainHandler.post {
            if (listener !in listeners) return@post
            lastStatus?.let(listener::onStatus)
            if (sdkRegistered) listener.onSdkRegistered()
            if (productConnected) listener.onProductConnected()
        }

        if (!registrationStarted.compareAndSet(false, true)) return

        DJISDKManager.getInstance().registerApp(
            this,
            object : DJISDKManager.SDKManagerCallback {
                override fun onRegister(error: DJIError) {
                    mainHandler.post {
                        if (error == DJISDKError.REGISTRATION_SUCCESS) {
                            sdkRegistered = true
                            dispatchStatus("DJI SDK registered")
                            DJISDKManager.getInstance().startConnectionToProduct()
                            listeners.forEach { it.onSdkRegistered() }
                        } else {
                            registrationStarted.set(false)
                            dispatchStatus("SDK register failed: ${error.description}")
                        }
                    }
                }

                override fun onProductDisconnect() {
                    mainHandler.post {
                        productConnected = false
                        dispatchStatus("Aircraft disconnected")
                    }
                }

                override fun onProductConnect(product: BaseProduct?) {
                    mainHandler.post {
                        productConnected = true
                        dispatchStatus("Connected: ${product?.model?.displayName ?: "DJI product"}")
                        listeners.forEach { it.onProductConnected() }
                    }
                }

                override fun onProductChanged(product: BaseProduct?) {
                    onProductConnect(product)
                }

                override fun onComponentChange(
                    componentKey: BaseProduct.ComponentKey?,
                    oldComponent: BaseComponent?,
                    newComponent: BaseComponent?
                ) {
                    if (newComponent != null) {
                        mainHandler.post {
                            listeners.forEach { it.onComponentChanged() }
                        }
                    }
                }

                override fun onInitProcess(event: DJISDKInitEvent?, totalProcess: Int) {}

                override fun onDatabaseDownloadProgress(current: Long, total: Long) {}
            }
        )
    }

    fun removeSdkListener(listener: SdkListener) {
        listeners.remove(listener)
    }

    private fun dispatchStatus(message: String) {
        lastStatus = message
        listeners.forEach { it.onStatus(message) }
    }

    companion object {
        private const val TAG = "MApplication"
        var sdkClassLoaderError: String? = null
            private set
    }
}
