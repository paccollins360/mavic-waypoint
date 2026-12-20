package com.myname.mavicwaypoint

import android.app.Application
import android.content.Context
import androidx.multidex.MultiDex

/**
 * Required bootstrap class for DJI Mobile SDK v4.
 */
class MApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
    }
}
