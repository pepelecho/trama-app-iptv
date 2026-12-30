package com.trama.trama.data.sports

import com.trama.trama.ui.sports.SportsCountryNotifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SportsDateHelper {
    /** «Hoy», «mañana» y las horas van en la zona del país elegido. */
    fun displayZone(): java.util.TimeZone = SportsTimeZone.forCountry(SportsCountryNotifier.lastKnownCountryCode())

    // crear un SimpleDateFormat por evento es caro: uno por hilo
    // los días de la semana, en el idioma de la app (la clave es el idioma del momento)
    private val dayFormat = ThreadLocal.withInitial { HashMap<String, SimpleDateFormat>() }

    private fun dayFormatter(): SimpleDateFormat {
        val locale = Locale.getDefault()
        return dayFormat.get()!!.getOrPut(locale.toLanguageTag()) { SimpleDateFormat("EEE · dd/MM/yyyy", locale) }
    }
    private val hourFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    fun formatearFecha(fecha: Date?): String =
        fecha?.let {
            dayFormatter()
                .apply { timeZone = displayZone() }
                .format(it)
                .replaceFirstChar { char -> char.uppercaseChar() }
        } ?: "Fecha no disponible"

    fun formatearHora(fecha: Date?): String =
        fecha?.let { hourFormat.get()!!.apply { timeZone = displayZone() }.format(it) }
            ?: "Hora no disponible"

}
