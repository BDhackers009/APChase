package com.bdhackers.aputui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.profile.EmergencyDialHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmergencyDialHelperTest {

    @Test
    fun dialFiresActionDialWithPinnedTelUri() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        assertTrue(EmergencyDialHelper.dial(activity, "017-238 1300"))

        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals("tel:0172381300", intent.data.toString())
    }

    @Test
    fun dialReturnsFalseWhenStartActivityThrows() {
        val throwing = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException()
            }
        }

        assertFalse(EmergencyDialHelper.dial(throwing, "017-379 1700"))
    }
}
