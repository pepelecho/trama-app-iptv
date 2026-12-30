package com.trama.trama.data.sports

object SportsChannelHelper {

    fun channelLogos(canalTexto: String): List<String> =
        canalTexto.split(",")
            .mapNotNull { SportsChannelProvider.logoUrl(it.trim()) }

    fun channelNames(canalTexto: String): String =
        canalTexto.split(",")
            .joinToString(", ") { it.trim() }
}
