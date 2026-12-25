package com.mavicwaypoint

import android.os.Handler
import android.os.Looper
import dji.common.error.DJIError
import dji.common.error.DJISDKError
import dji.sdk.base.BaseComponent
import dji.sdk.base.BaseProduct
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

internal class DjiSdkRegistration(private val application: MApplication) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val registrationStarted = AtomicBoolean(false)
    private val listeners = CopyOnWriteArraySet<MApplication.SdkListener>()
    private var lastStatus: String? = null
    private var sdkRegistered = false
    private var productConnected = false

    fun registerSdkIfNeeded(listener: MApplication.SdkListener) {
        listeners.add(listener)
        mainHandler.post {
            if (listener !in listeners) return@post
            lastStatus?.let(listener::onStatus)
            if (sdkRegistered) listener.onSdkRegistered()
            if (productConnected) listener.onProductConnected()
        }

        if (!registrationStarted.compareAndSet(false, true)) return

        try {
            DJISDKManager.getInstance().registerApp(
                application,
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
        } catch (error: Exception) {
            registrationStarted.set(false)
            throw error
        } catch (error: LinkageError) {
            registrationStarted.set(false)
            throw error
        }
    }

    fun removeSdkListener(listener: MApplication.SdkListener) {
        listeners.remove(listener)
    }

    private fun dispatchStatus(message: String) {
        lastStatus = message
        listeners.forEach { it.onStatus(message) }
    }
}
