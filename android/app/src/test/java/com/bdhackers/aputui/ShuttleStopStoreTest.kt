package com.bdhackers.aputui

import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.schedule.SharedPreferencesShuttleStopStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShuttleStopStoreTest {
    private val store = SharedPreferencesShuttleStopStore(
        ApplicationProvider.getApplicationContext(),
    )

    @Test
    fun unsetStoreLoadsNull() {
        assertNull(store.load())
    }

    @Test
    fun savedStopRoundTripsVerbatim() {
        store.save("LRT - Bukit Jalil")
        assertEquals("LRT - Bukit Jalil", store.load())
    }

    @Test
    fun saveTrimsAndOverwritesPreviousStop() {
        store.save("  Bayu Jalil  ")
        assertEquals("Bayu Jalil", store.load())

        store.save("M Vertica")
        assertEquals("M Vertica", store.load())
    }

    @Test
    fun blankSaveIsANoOp() {
        store.save("Bayu Jalil")
        store.save("   ")
        assertEquals("Bayu Jalil", store.load())
    }

    @Test
    fun clearReturnsToUnset() {
        store.save("LRT - Bukit Jalil")
        store.clear()
        assertNull(store.load())
    }
}
