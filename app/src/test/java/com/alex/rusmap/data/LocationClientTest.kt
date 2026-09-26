package com.alex.rusmap.data

import android.Manifest
import android.app.Application
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.data.location.LocationClient
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LocationClientTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager = context.getSystemService(LocationManager::class.java)

    /**
     * The device location switch: when it is off, every provider reports itself disabled. The system then announces the
     * change with [LocationManager.PROVIDERS_CHANGED_ACTION] (Robolectric does not).
     */
    private fun switchLocation(on: Boolean) {
        shadowOf(manager).setLocationEnabled(on)
        manager.allProviders.forEach { shadowOf(manager).setProviderEnabled(it, on) }
        context.sendBroadcast(Intent(LocationManager.PROVIDERS_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun switchingLocationOnWhileCollectingDeliversFixes() = runTest {
        // Emulator QA: RusMap started with location off, then the user switched it on from quick settings without
        // leaving the app. Only enabled providers had been registered (none), so no position ever arrived and
        // «Моё местоположение» did nothing until the app was reopened.
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        switchLocation(on = false)

        val fixes = mutableListOf<LocationFix>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { LocationClient(context).updates().toList(fixes) }
        switchLocation(on = true)
        shadowOf(manager).simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.5759
                longitude = 126.9769
                accuracy = 5f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(GeoPoint(37.5759, 126.9769), fixes.lastOrNull()?.point, "a fix after switching location on must arrive")
        job.cancelAndJoin()
        assertTrue(
            shadowOf(context).registeredReceivers.none { it.intentFilter.hasAction(LocationManager.PROVIDERS_CHANGED_ACTION) },
            "stopping the updates must unregister the receiver",
        )
    }
}
