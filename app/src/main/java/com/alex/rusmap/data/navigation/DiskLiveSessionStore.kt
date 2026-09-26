package com.alex.rusmap.data.navigation

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.ui.navigation.InterruptedSession
import com.alex.rusmap.ui.navigation.LiveSessionStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * [LiveSessionStore] in a small private preferences file (app data is excluded from backups). Why the process that
 * wrote the record ended comes from [ApplicationExitInfo]; before Android 11 a session is never offered from disk.
 */
class DiskLiveSessionStore(
    private val context: Context,
    private val wallClock: WallClock,
    private val myPid: () -> Int = Process::myPid,
) : LiveSessionStore {
    private val prefs by lazy { context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE) }

    // Both written at once (a tiny file, written when guidance starts or passes a stop): a kill a moment later must
    // still find the running session, and must not find one the user has ended.
    override fun save(session: InterruptedSession) = prefs.edit(commit = true) {
        putInt(KEY_PID, myPid())
        putLong(KEY_RECORDED_AT, wallClock.nowMillis())
        putString(KEY_SESSION, encode(session))
    }

    override fun clear() {
        if (prefs.all.isNotEmpty()) prefs.edit(commit = true) { clear() }
    }

    override fun takeInterruptedOnScreen(): InterruptedSession? {
        val pid = prefs.getInt(KEY_PID, 0)
        if (pid == 0 || pid == myPid()) return null
        val recordedAt = prefs.getLong(KEY_RECORDED_AT, 0L)
        val session = prefs.getString(KEY_SESSION, null)?.let(::decode)
        clear()
        if (session == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return session.takeIf { endedOnScreenBySystem(pid, recordedAt) }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun endedOnScreenBySystem(pid: Int, recordedAt: Long): Boolean {
        val exit = context.getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(context.packageName, pid, 1)
            ?.firstOrNull()
            ?: return false
        val bySystem = when (exit.reason) {
            // A swipe from the recent apps and a force stop are REASON_USER_REQUESTED: the user ended the app.
            ApplicationExitInfo.REASON_PERMISSION_CHANGE,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            -> true
            else -> false
        }
        // Visible when it died: after RusMap had left the screen, the saved instance state covers the session (or the
        // user removed the task with it).
        val onScreen = exit.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        val age = wallClock.nowMillis() - exit.timestamp
        return bySystem && onScreen && exit.timestamp >= recordedAt && age in 0..MAX_AGE_MS
    }

    private fun encode(session: InterruptedSession): String = JSONObject()
        .put("mode", session.mode.name)
        .put("destination", encode(session.destination))
        .put("via", JSONArray(session.via.map(::encode)))
        .toString()

    private fun encode(waypoint: Waypoint) = JSONObject()
        .put("lat", waypoint.point.latitude)
        .put("lon", waypoint.point.longitude)
        .put("label", waypoint.label)

    private fun decode(json: String): InterruptedSession? = runCatching {
        val root = JSONObject(json)
        val via = root.getJSONArray("via")
        InterruptedSession(
            destination = waypoint(root.getJSONObject("destination")),
            mode = TravelMode.valueOf(root.getString("mode")),
            via = (0 until via.length()).map { waypoint(via.getJSONObject(it)) },
        )
    }.getOrNull()

    private fun waypoint(json: JSONObject) = Waypoint(GeoPoint(json.getDouble("lat"), json.getDouble("lon")), json.getString("label"))

    companion object {
        /** A session interrupted longer ago than this is not offered any more. */
        const val MAX_AGE_MS = 60 * 60 * 1000L
        private const val FILE_NAME = "live_session"
        private const val KEY_PID = "pid"
        private const val KEY_RECORDED_AT = "recorded_at"
        private const val KEY_SESSION = "session"
    }
}
