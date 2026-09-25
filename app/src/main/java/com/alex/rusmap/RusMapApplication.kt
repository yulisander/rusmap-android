package com.alex.rusmap

import android.app.Application
import org.maplibre.android.MapLibre

class RusMapApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
    }
}
