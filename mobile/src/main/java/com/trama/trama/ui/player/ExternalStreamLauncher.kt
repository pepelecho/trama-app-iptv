package com.trama.trama.ui.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import com.trama.trama.R

object ExternalStreamLauncher {

    fun open(context: Context, streamUrl: String, title: String? = null): Boolean {
        val url = streamUrl.trim()
        if (url.isBlank()) return false

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(url.toUri(), "video/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!title.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TITLE, title)
            }
        }

        return try {
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.playback_open_external)))
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.playback_no_external_app, Toast.LENGTH_LONG).show()
            false
        }
    }
}
