package com.alex.rusmap

import android.app.Application
import com.alex.rusmap.di.AppContainer
import org.maplibre.android.MapLibre
import org.maplibre.android.log.Logger
import org.maplibre.android.module.http.HttpRequestUtil

class RusMapApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        MapLibre.getInstance(this)
        // Tiles/glyphs are fetched with the app's identifying User-Agent.
        HttpRequestUtil.setOkHttpClient(container.mapHttpClient)
        // Privacy: tile URLs reveal viewed areas, so they are never written to logcat.
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        HttpRequestUtil.setLogEnabled(BuildConfig.DEBUG)
        Logger.setVerbosity(if (BuildConfig.DEBUG) Logger.WARN else Logger.ERROR)
    }
}
