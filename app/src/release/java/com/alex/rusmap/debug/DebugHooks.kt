package com.alex.rusmap.debug

import android.content.Context
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.util.WallClock

/** Release builds have no debug hooks: the fake signal source of debug builds is not even compiled in. */
object DebugHooks {
    @Suppress("UNUSED_PARAMETER")
    fun trafficSignals(context: Context, wallClock: WallClock): TrafficSignalProvider? = null
}
