package com.bdhackers.aputui.updates

import android.content.Context

/**
 * Persists the update-check throttle and the dismissed version. Stores no
 * credentials, tokens or URLs — only two longs.
 *
 * The injectable [clock] is the single source of "now" for the throttle, so
 * tests pin the 12-hour boundary without touching the wall clock.
 */
interface UpdateStore {
    fun lastCheckMs(): Long

    /** Records an auto or manual check attempt at the current clock time. */
    fun stampLastCheck()

    /** True when the last stamped attempt is at least 12 hours old (or never happened). */
    fun isAutoCheckDue(): Boolean

    /** The version code the student dismissed with "Not now"; 0 when none. */
    fun dismissedVersionCode(): Long

    fun dismiss(versionCode: Long)

    fun clearDismissal()

    companion object {
        const val AUTO_CHECK_INTERVAL_MS: Long = 12L * 60L * 60L * 1000L
    }
}

class SharedPreferencesUpdateStore(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) : UpdateStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun lastCheckMs(): Long = preferences.getLong(KEY_LAST_CHECK_MS, 0L)

    override fun stampLastCheck() {
        preferences.edit().putLong(KEY_LAST_CHECK_MS, clock()).apply()
    }

    override fun isAutoCheckDue(): Boolean {
        val last = lastCheckMs()
        if (last == 0L) return true
        // A backwards clock yields a negative age, which is never due.
        return clock() - last >= UpdateStore.AUTO_CHECK_INTERVAL_MS
    }

    override fun dismissedVersionCode(): Long =
        preferences.getLong(KEY_DISMISSED_VERSION_CODE, 0L)

    override fun dismiss(versionCode: Long) {
        preferences.edit().putLong(KEY_DISMISSED_VERSION_CODE, versionCode).apply()
    }

    override fun clearDismissal() {
        preferences.edit().putLong(KEY_DISMISSED_VERSION_CODE, 0L).apply()
    }

    private companion object {
        const val PREFERENCES = "apchase_updates"
        const val KEY_LAST_CHECK_MS = "last_check_ms"
        const val KEY_DISMISSED_VERSION_CODE = "dismissed_version_code"
    }
}