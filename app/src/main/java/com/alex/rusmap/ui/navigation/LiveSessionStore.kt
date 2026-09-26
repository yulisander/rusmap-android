package com.alex.rusmap.ui.navigation

/**
 * Keeps the running live session on disk, for when Android ends RusMap while it is on screen.
 *
 * The saved instance state reaches Android only when RusMap leaves the screen, so it is missing after a process that
 * died while visible: Android 16 kills the app on screen when precise location is revoked, and a crash does the same.
 * Such a session may be offered again. A session the user ended («Завершить», a swipe from the recent apps, a force
 * stop) never is.
 */
interface LiveSessionStore {
    /** Records [session] as the one running in this process. */
    fun save(session: InterruptedSession)

    /** Forgets the recorded session. */
    fun clear()

    /**
     * The session of an earlier process if Android ended that process while RusMap was on screen, for a reason the user
     * did not choose (permission change, crash, not responding, low memory); null otherwise. The record is forgotten
     * either way, except when this process wrote it.
     */
    fun takeInterruptedOnScreen(): InterruptedSession?
}
