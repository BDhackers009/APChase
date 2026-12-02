package com.bdhackers.aputui

import com.bdhackers.aputui.auth.APU_LOGIN_URL
import com.bdhackers.aputui.auth.extractAuthCode
import com.bdhackers.aputui.auth.handleAuthRedirect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class AuthScreenTest {
    @Test
    fun redirectWithoutCodeDoesNotExchange() {
        var codes = 0
        val handled = handleAuthRedirect("https://apspace.apu.edu.my/?state=abc") { codes += 1 }

        assertFalse(handled)
        assertEquals(0, codes)
        assertNull(extractAuthCode("https://apspace.apu.edu.my/"))
    }

    @Test
    fun redirectWithCodeIsDecodedOnce() {
        var received: String? = null
        val handled = handleAuthRedirect("https://apspace.apu.edu.my/?code=code%20one") {
            received = it
        }

        assertTrue(handled)
        assertEquals("code one", received)
    }

    @Test
    fun loginUrlTargetsApuSsoWithObservedRedirect() {
        assertTrue(APU_LOGIN_URL.contains("auth.apu.edu.my"))
        assertTrue(APU_LOGIN_URL.contains("redirect_url=https://apspace.apu.edu.my"))
    }
}
