package com.bdhackers.aputui.profile

import android.content.Context
import android.content.Intent
import android.net.Uri

object EmergencyDialHelper {
    /** Opens the dialer for [displayNumber]; false when no dialer could be opened. */
    fun dial(context: Context, displayNumber: String): Boolean {
        return try {
            context.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse(EmergencyHotline.telUri(displayNumber)))
            )
            true
        } catch (_: Exception) {
            false
        }
    }
}
