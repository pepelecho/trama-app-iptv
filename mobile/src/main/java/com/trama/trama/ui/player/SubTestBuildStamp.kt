package com.trama.trama.ui.player

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SUB-3 DIAG temporal — sello inequívoco del APK/ruta en los reproductores REALES.
 * `adb logcat | grep TRAMA_BUILD`. Se borra al cerrar SUB-3.
 */
internal object SubTestBuildStamp {

    private var sha: String? = null

    fun log(context: Context, activity: String, url: String?) {
        val apk = File(context.applicationInfo.sourceDir)
        val mtime = runCatching {
            SimpleDateFormat("MMdd-HH:mm:ss", Locale.US).format(Date(apk.lastModified()))
        }.getOrDefault("?")
        val shaShort = sha ?: runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            apk.inputStream().use { ins ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }.take(12)
        }.getOrDefault("?").also { sha = it }

        val cfg = runCatching {
            TramaApplication.from(context).container.configRepository.configState.value
        }.getOrNull()

        val safeUrl = runCatching {
            val u = (url ?: "").toUri()
            val segs = u.pathSegments.orEmpty()
            val shown = if (segs.size >= 2) "${segs.first()}/…/${segs.last()}" else segs.joinToString("/")
            "${u.scheme}://${u.host}/$shown"
        }.getOrDefault("***")

        TramaLog.d(
            "TramaBuild",
            "TRAMA_BUILD=$shaShort apkMtime=$mtime apk=${apk.absolutePath} " +
                "ACTIVITY=$activity playerEngineType=${cfg?.playerEngineType?.name} " +
                "videoDecoderMode=${cfg?.videoDecoderMode?.name} url=$safeUrl",
        )
    }
}
