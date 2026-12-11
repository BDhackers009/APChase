package com.bdhackers.aputui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.updates.SharedPreferencesUpdateStore
import com.bdhackers.aputui.updates.UpdateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateStoreTest {
    private var now = 1_700_000_000_000L

    private fun newStore(): UpdateStore =
        SharedPreferencesUpdateStore(
            ApplicationProvider.getApplicationContext(),
            clock = { now },
        )

    @Before
    fun clearPrefs() {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("apchase_updates", Context.MODE_PRIVATE)
            .edit().clear().commit()
        now = 1_700_000_000_000L
    }

    @Test
    fun defaultsAreNeverCheckedAndNoDismissalAndDue() {
        val store = newStore()
        assertEquals(0L, store.lastCheckMs())
        assertEquals(0L, store.dismissedVersionCode())
        assertTrue(store.isAutoCheckDue())
    }

    @Test
    fun stampUsesInjectedClock() {
        val store = newStore()
        store.stampLastCheck()
        assertEquals(1_700_000_000_000L, store.lastCheckMs())

        now += 5_000L
        // Manual stamping is a plain write; it does not consult the throttle.
        store.stampLastCheck()
        assertEquals(1_700_000_005_000L, store.lastCheckMs())
    }

    @Test
    fun insideTwelveHoursIsNotDueAndBoundaryIsDue() {
        val store = newStore()
        val t0 = now
        store.stampLastCheck()

        now = t0 + UpdateStore.AUTO_CHECK_INTERVAL_MS - 1L
        assertFalse(store.isAutoCheckDue())

        now = t0 + UpdateStore.AUTO_CHECK_INTERVAL_MS
        assertTrue(store.isAutoCheckDue())

        now = t0 + UpdateStore.AUTO_CHECK_INTERVAL_MS + 1L
        assertTrue(store.isAutoCheckDue())
    }

    @Test
    fun backwardsClockIsNotDue() {
        val store = newStore()
        store.stampLastCheck()
        now -= 60_000L
        assertFalse(store.isAutoCheckDue())
    }

    @Test
    fun dismissedVersionPersistsOverwritesAndClears() {
        val store = newStore()
        store.dismiss(7L)
        assertEquals(7L, store.dismissedVersionCode())

        store.dismiss(9L)
        assertEquals(9L, store.dismissedVersionCode())

        store.clearDismissal()
        assertEquals(0L, store.dismissedVersionCode())
    }

    @Test
    fun valuesSurviveAcrossInstancesSharingTheSamePreferences() {
        val first = newStore()
        first.stampLastCheck()
        first.dismiss(3L)

        val second = newStore()
        assertEquals(1_700_000_000_000L, second.lastCheckMs())
        assertEquals(3L, second.dismissedVersionCode())
    }
}