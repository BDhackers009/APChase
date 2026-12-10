package com.bdhackers.aputui.profile

import android.content.Context
import android.content.Intent
import android.net.Uri

object EmergencyDialHelper {
    fun dial(context: Context, displayNumber: String): Boolean {
        return try {
            context.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse(EmergencyHotline.telUri(displayNumber)))
            )
            true
        } catch (e: Exception) {
            false
        }
    }
}
