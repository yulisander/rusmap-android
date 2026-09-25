package com.alex.rusmap.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.data.connectivity.ConnectivityObserver
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class ConnectivityObserverTest {
    @Test
    fun losingTheDefaultNetworkReportsOfflineEvenIfTheLostNetworkIsStillListed() = runTest {
        // Emulator QA: Wi-Fi and then mobile data switched off while RusMap ran; when onLost arrived the connectivity
        // manager still listed the lost network with internet, so the app stayed «online» (no offline banner).
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork!!
        val internet = ShadowNetworkCapabilities.newInstance()
        shadowOf(internet).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(network, internet)

        val values = mutableListOf<Boolean>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { ConnectivityObserver(context).isOnline.toList(values) }
        assertEquals(listOf(true), values)

        val callback = shadowOf(cm).networkCallbacks.single()
        callback.onLost(network)
        assertEquals(false, values.last(), "the lost default network must not count as online")

        callback.onAvailable(network)
        assertEquals(true, values.last(), "a new default network brings the app back online")
        job.cancel()
    }
}
