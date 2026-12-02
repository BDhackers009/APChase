package com.bdhackers.aputui

import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.profile.SavedIntake
import com.bdhackers.aputui.profile.SharedPreferencesSavedLookupStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedLookupStoreTest {
    @Test
    fun keepsFiveMostRecentCodesWithNewestLast() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

        listOf("AAA", "BBB", "CCC", "DDD", "EEE", "FFF").forEach { store.save(it, null) }

        assertEquals(
            listOf("BBB", "CCC", "DDD", "EEE", "FFF"),
            store.load().map { it.code },
        )
    }

    @Test
    fun savingAnExistingCodeMovesItToTheEndAndUpdatesItsGroup() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

        store.save("ucff2511ct", null)
        store.save("BBB", null)
        store.save("UCFF2511CT", "G2")

        assertEquals(
            listOf(SavedIntake("BBB", null), SavedIntake("UCFF2511CT", "G2")),
            store.load(),
        )
    }

    @Test
    fun removeAndClearLeaveOnlyTheRequestedHistory() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())
        store.save("AAA", "G1")
        store.save("BBB", "G2")

        store.remove("AAA")
        assertEquals(listOf(SavedIntake("BBB", "G2")), store.load())

        store.clear()
        assertEquals(emptyList<SavedIntake>(), store.load())
    }
}
