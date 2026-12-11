package com.bdhackers.aputui.schedule

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object IcsShareHelper {
    /** Writes [content] as [fileName] and opens a share chooser; false when that fails. */
    fun shareCalendar(context: Context, content: String, fileName: String): Boolean {
        return try {
            val dir = File(context.cacheDir, "apu-exports").apply { mkdirs() }
            val file = File(dir, fileName)
            file.writeText(content, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/calendar"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Export calendar file").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }
}
