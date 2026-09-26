package com.alex.rusmap.data

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.data.navigation.DiskLiveSessionStore
import com.alex.rusmap.ui.navigation.InterruptedSession
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager

/** The on-disk live session and the exit reasons that may (or may not) bring it back after an on-screen death. */
@RunWith(AndroidJUnit4::class)
class DiskLiveSessionStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var now = 1_790_000_000_000L
    private val session = InterruptedSession(
        Waypoint(GeoPoint(37.5597, 126.9752), "Namdaemun"),
        TravelMode.WALK,
        listOf(Waypoint(GeoPoint(37.5561, 126.9723), "Остановка «1»")),
    )

    private fun store(pid: Int) = DiskLiveSessionStore(context, { now }, myPid = { pid })

    private fun exited(pid: Int, reason: Int, importance: Int, atMillis: Long) {
        shadowOf(context.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setPid(pid)
                .setReason(reason)
                .setImportance(importance)
                .setTimestamp(atMillis)
                .build(),
        )
    }

    @Test
    fun `a session Android ended on screen comes back once`() {
        // Emulator: live guidance on screen → precise location revoked → «reason=8 (PERMISSION CHANGE) importance=100».
        store(pid = 101).save(session)
        now += 60_000
        exited(101, ApplicationExitInfo.REASON_PERMISSION_CHANGE, IMPORTANCE_FOREGROUND, now)
        now += 30_000
        val next = store(pid = 202)
        assertEquals(session, next.takeInterruptedOnScreen())
        assertNull(next.takeInterruptedOnScreen(), "handed out once (the view model records it again for its process)")
    }

    private data class Case(val reason: Int, val importance: Int, val offered: Boolean, val exitAfterRecord: Long = 60_000, val age: Long = 30_000)

    @Test
    fun `only an on-screen end the user did not choose brings a recent session back`() {
        val cases = linkedMapOf(
            "permission change on screen" to Case(ApplicationExitInfo.REASON_PERMISSION_CHANGE, IMPORTANCE_FOREGROUND, true),
            "crash on screen" to Case(ApplicationExitInfo.REASON_CRASH, IMPORTANCE_FOREGROUND, true),
            "native crash on screen" to Case(ApplicationExitInfo.REASON_CRASH_NATIVE, IMPORTANCE_FOREGROUND, true),
            "not responding on screen" to Case(ApplicationExitInfo.REASON_ANR, IMPORTANCE_FOREGROUND, true),
            "low memory while visible" to Case(ApplicationExitInfo.REASON_LOW_MEMORY, IMPORTANCE_VISIBLE, true),
            // Emulator: `am stack remove` (a swipe from the recent apps) → «reason=10 (USER REQUESTED) … importance=400».
            "removed from the recent apps" to Case(ApplicationExitInfo.REASON_USER_REQUESTED, IMPORTANCE_CACHED, false),
            // Emulator: `am force-stop` on screen → «reason=10 (USER REQUESTED) subreason=21 (FORCE STOP) importance=100».
            "force stop on screen" to Case(ApplicationExitInfo.REASON_USER_REQUESTED, IMPORTANCE_FOREGROUND, false),
            "crash after leaving the screen" to Case(ApplicationExitInfo.REASON_CRASH, IMPORTANCE_CACHED, false),
            "other reason on screen" to Case(ApplicationExitInfo.REASON_OTHER, IMPORTANCE_FOREGROUND, false),
            "an older exit of a process with the same id" to
                Case(ApplicationExitInfo.REASON_PERMISSION_CHANGE, IMPORTANCE_FOREGROUND, false, exitAfterRecord = -1_000),
            "longer ago than the limit" to
                Case(ApplicationExitInfo.REASON_PERMISSION_CHANGE, IMPORTANCE_FOREGROUND, false, age = DiskLiveSessionStore.MAX_AGE_MS + 1),
        )
        val results = linkedMapOf<String, Boolean>()
        cases.entries.forEachIndexed { index, (name, case) ->
            val oldPid = 1_000 + index
            val recordedAt = now
            store(oldPid).save(session)
            exited(oldPid, case.reason, case.importance, recordedAt + case.exitAfterRecord)
            now = recordedAt + case.exitAfterRecord + case.age
            val next = store(pid = 5_000 + index)
            val offered = next.takeInterruptedOnScreen()
            results[name] = offered != null
            if (offered != null) assertEquals(session, offered, name)
            assertNull(next.takeInterruptedOnScreen(), "$name: the record is forgotten")
            now += 3_600_000
        }
        assertEquals(cases.mapValues { it.value.offered }, results.toMap())
    }

    @Test
    fun `nothing comes back from this process, without an exit record, from a damaged file or after clearing`() {
        store(pid = 101).save(session)
        assertNull(store(pid = 101).takeInterruptedOnScreen(), "this process's own session")
        assertNull(store(pid = 202).takeInterruptedOnScreen(), "no exit record for the old process")

        context.getSharedPreferences("live_session", Context.MODE_PRIVATE).edit(commit = true) {
            putInt("pid", 303)
            putLong("recorded_at", now)
            putString("session", "{\"mode\":\"WALK\"")
        }
        exited(303, ApplicationExitInfo.REASON_CRASH, IMPORTANCE_FOREGROUND, now + 1_000)
        now += 2_000
        assertNull(store(pid = 404).takeInterruptedOnScreen(), "a damaged record")

        store(pid = 505).save(session)
        store(pid = 505).clear()
        exited(505, ApplicationExitInfo.REASON_CRASH, IMPORTANCE_FOREGROUND, now + 1_000)
        now += 2_000
        assertNull(store(pid = 606).takeInterruptedOnScreen(), "ended by the user before the crash")
    }
}
