package com.myname.mavicwaypoint

import android.app.Application
import android.content.Context
import androidx.multidex.MultiDex
import com.secneo.sdk.Helper

/**
 * Required bootstrap class for DJI Mobile SDK v4.
 * Helper.install(this) must be called before any DJI SDK class is loaded.
 */
class MApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
        Helper.install(this)
    }
}
