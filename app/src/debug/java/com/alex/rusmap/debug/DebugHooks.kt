package com.alex.rusmap.debug

import android.content.Context
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.util.WallClock
import java.io.File

/**
 * Hooks that exist only in debug builds (the release source set has a version that returns nothing, and this file is
 * not compiled into release APKs at all).
 */
object DebugHooks {
    /** Created with `adb shell run-as com.alex.rusmap touch files/debug-fake-traffic-signals`, removed to switch off. */
    const val FAKE_SIGNALS_FLAG = "debug-fake-traffic-signals"

    /** A fictional signal source for checking the countdown markers by eye; null unless switched on by the flag file. */
    fun trafficSignals(context: Context, wallClock: WallClock): TrafficSignalProvider? =
        if (File(context.filesDir, FAKE_SIGNALS_FLAG).isFile) FakeTrafficSignals(wallClock) else null
}

/**
 * Debug-only fake: six intersections around the first point asked about, each with a fixed-time plan made up here
 * (north–south green 25 s, yellow 3 s, red 32 s; east–west the other way round). Labelled «тестовые данные» on the map
 * through [SignalSourceStatus.DebugFake]. Never part of a release build.
 */
private class FakeTrafficSignals(private val wallClock: WallClock) : TrafficSignalProvider {
    override val status: SignalSourceStatus = SignalSourceStatus.DebugFake
    override val pollIntervalMillis: Long = 2_000L
    override val maxSitesPerPoll: Int = 6

    private var anchor: GeoPoint? = null

    override suspend fun sitesNear(center: GeoPoint, radiusMeters: Double): Outcome<List<SignalSite>> {
        val origin = anchor ?: center.also { anchor = it }
        return Outcome.Success(
            listOf(0.0 to 120.0, 0.0 to 320.0, 90.0 to 150.0, 180.0 to 140.0, 270.0 to 180.0, 45.0 to 260.0).mapIndexed { index, (bearing, meters) ->
                SignalSite("debug-$index", "Тестовый перекрёсток ${index + 1}", GeoMath.destination(origin, bearing, meters))
            },
        )
    }

    override suspend fun signals(sites: List<SignalSite>): Outcome<SignalSnapshot> {
        val now = wallClock.nowMillis()
        val indications = sites.flatMap { site ->
            val index = site.id.removePrefix("debug-").toIntOrNull() ?: 0
            listOf(0.0, 90.0, 180.0, 270.0).map { travel ->
                val northSouth = travel == 0.0 || travel == 180.0
                val (phase, remaining) = plan(now + index * 7_000L + if (northSouth) 0L else CYCLE_MS / 2)
                SignalIndication(site.id, site.location, travel, SignalMovement.STRAIGHT, phase, remaining, observedAtMillis = now)
            }
        }
        return Outcome.Success(SignalSnapshot(indications, providerNowMillis = now))
    }

    private fun plan(at: Long): Pair<SignalPhase, Long> {
        val t = Math.floorMod(at, CYCLE_MS)
        return when {
            t < GREEN_MS -> SignalPhase.GREEN to GREEN_MS - t
            t < GREEN_MS + YELLOW_MS -> SignalPhase.YELLOW to GREEN_MS + YELLOW_MS - t
            else -> SignalPhase.RED to CYCLE_MS - t
        }
    }

    private companion object {
        const val GREEN_MS = 25_000L
        const val YELLOW_MS = 3_000L
        const val CYCLE_MS = 60_000L
    }
}
