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

    @Test
    fun separatorVariantSaveReplacesInsteadOfDuplicating() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

        store.save("APU1F2501XX(ISS)", null)
        store.save("apu1f2501xx-iss", null)

        // One slot burned, latest verbatim (stored trim+uppercase) retained.
        assertEquals(
            listOf(SavedIntake("APU1F2501XX-ISS", null)),
            store.load(),
        )
    }

    @Test
    fun separatorVariantSaveKeepsCapAndOrder() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

        listOf("AAA", "BBB", "CCC", "DDD").forEach { store.save(it, null) }
        store.save("APU1F2501XX(ISS)", null)
        store.save("APU1F2501XX ISS", "G1")

        // Variant moves to the end with its group; still five entries, newest last.
        assertEquals(
            listOf("AAA", "BBB", "CCC", "DDD", "APU1F2501XX ISS"),
            store.load().map { it.code },
        )
        assertEquals("G1", store.load().last().group)
    }

    @Test
    fun removeBySeparatorVariantRemovesTheStoredEntry() {
        val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

        store.save("APU1F2501XX(ISS)", "G1")
        store.save("BBB", null)

        store.remove("APU1F2501XX ISS")

        assertEquals(listOf(SavedIntake("BBB", null)), store.load())
    }
}
