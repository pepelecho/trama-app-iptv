package com.trama.trama.ui.player

import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.trama.trama.TramaApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.util.VLCVideoLayout

object PlayerScreenHelper {

    fun applyKeepScreenOn(activity: AppCompatActivity, videoLayout: VLCVideoLayout?) {
        activity.lifecycleScope.launch {
            val keepOn = withContext(Dispatchers.IO) {
                TramaApplication.from(activity).container.configRepository.currentConfig().keepScreenOn
            }
            if (keepOn) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            videoLayout?.keepScreenOn = keepOn
        }
    }
}
