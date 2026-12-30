package com.trama.trama.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.provider.Settings

/**
 * Giro rápido del reproductor móvil. El giro automático del sistema espera a estabilizar el sensor
 * y tarda más de un segundo; aquí se decide leyendo el acelerómetro ([RotationZones]) y la zona
 * tiene que mantenerse ~0,35 s. Respeta el bloqueo de giro del sistema, salvo tras pulsar pantalla
 * completa ([forceLandscape]): entonces volver a vertical con el teléfono sí cambia.
 */
class PortraitRotationAssist(private val activity: Activity) {

    private var listener: SensorEventListener? = null
    private var forcedLandscapeByButton = false
    private var pendingZone = RotationZones.NONE
    private var pendingZoneSinceMs = 0L

    fun start() {
        val sm = activity.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val l = listener ?: object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                handle(RotationZones.zoneFor(event.values[0], event.values[1], event.values[2]))
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }.also { listener = it }
        sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        val l = listener ?: return
        (activity.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(l)
        pendingZone = RotationZones.NONE
    }

    /** Botón de pantalla completa: pasa a horizontal aunque el giro automático esté bloqueado. */
    fun forceLandscape() {
        forcedLandscapeByButton = true
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun handle(zone: Int) {
        if (zone == RotationZones.NONE) { pendingZone = RotationZones.NONE; return }
        val now = SystemClock.elapsedRealtime()
        if (zone != pendingZone) { pendingZone = zone; pendingZoneSinceMs = now; return }
        if (now - pendingZoneSinceMs < STABLE_MS) return
        apply(zone)
    }

    private fun apply(zone: Int) {
        val autoRotate = Settings.System.getInt(
            activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0
        ) == 1
        if (!autoRotate && !forcedLandscapeByButton) return
        if (zone == RotationZones.PORTRAIT &&
            activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ) {
            forcedLandscapeByButton = false
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else if (zone == RotationZones.LANDSCAPE && autoRotate &&
            activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        ) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private companion object {
        const val STABLE_MS = 350L
    }
}
