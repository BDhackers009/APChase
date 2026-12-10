package com.bdhackers.aputui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
// FileProvider root resolution (getUriForFile) is not honoured by Robolectric 4.17/sdk35 for this app; URI serving for cache/apu-exports is covered by the Tab A device check recorded in the ICS export plan (spec §7.4).
class IcsShareManifestTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun manifestDeclaresPrivateFileProviderForExports() {
        val info = context.packageManager.getProviderInfo(
            ComponentName(context.packageName, FileProvider::class.java.name),
            PackageManager.GET_META_DATA,
        )
        assertEquals("${context.packageName}.fileprovider", info.authority)
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
    }
}
