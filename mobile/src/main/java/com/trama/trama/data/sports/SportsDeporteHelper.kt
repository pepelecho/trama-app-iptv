package com.trama.trama.data.sports

import com.trama.trama.R

object SportsDeporteHelper {
    private val deporteToDrawableName = mapOf(
        "artes marciales" to "artesmarciales",
        "artes marciales mixtas" to "artesmarciales",
        "mma" to "artesmarciales",
        "judo" to "artesmarciales",
        "lucha" to "artesmarciales",
        "lucha libre" to "artesmarciales",
        "lucha olimpica" to "artesmarciales",
        "atletismo" to "atletismo",
        "baloncesto" to "baloncesto",
        "balonmano" to "balonmano",
        "beisbol" to "otros",
        "boxeo" to "boxeo",
        "ciclismo" to "ciclismo",
        "esqui" to "esqui",
        "saltos de esqui" to "esqui",
        "futbol" to "futbol",
        "futbol internacional" to "futbol",
        "futbol espanol" to "futbol",
        "futbol 7" to "futbol",
        "futbol playa" to "futbol",
        "futbol sala" to "futbol",
        "golf" to "golf",
        "hipica" to "hipica",
        "hockey" to "hockey",
        "hockey hierba" to "hockey",
        "hockey patines" to "hockey",
        "hockey hielo" to "hockey",
        "motociclismo" to "motociclismo",
        "motor" to "motor",
        "formula 1" to "motor",
        "formula e" to "motor",
        "rally" to "motor",
        "natacion" to "natacion",
        "waterpolo" to "waterpolo",
        "padel" to "padel",
        "ping pong" to "pingpong",
        "tenis de mesa" to "pingpong",
        "piraguismo" to "piraguismo",
        "kayak" to "piraguismo",
        "canoa" to "piraguismo",
        "rugby" to "rugby",
        "futbol americano" to "rugby",
        "tenis" to "tenis",
        "triatlon" to "triatlon",
        "voley" to "voleybol",
        "voleibol" to "voleybol",
        "surf" to "otros",
        "motogp" to "motociclismo",
        "deportes de invierno" to "esqui",
        "esqui alpino" to "esqui",
        "esqui de fondo" to "esqui",
        "snowboard" to "esqui",
        "luge" to "esqui"
    )

    private val drawableNameToRes = mapOf(
        "artesmarciales" to R.drawable.artesmarciales,
        "atletismo" to R.drawable.atletismo,
        "baloncesto" to R.drawable.baloncesto,
        "balonmano" to R.drawable.balonmano,
        "boxeo" to R.drawable.boxeo,
        "ciclismo" to R.drawable.ciclismo,
        "esqui" to R.drawable.esqui,
        "futbol" to R.drawable.futbol,
        "golf" to R.drawable.golf,
        "hipica" to R.drawable.hipica,
        "hockey" to R.drawable.hockey,
        "motociclismo" to R.drawable.motociclismo,
        "motor" to R.drawable.motor,
        "natacion" to R.drawable.natacion,
        "padel" to R.drawable.padel,
        "pingpong" to R.drawable.pingpong,
        "piraguismo" to R.drawable.piraguismo,
        "rugby" to R.drawable.rugby,
        "tenis" to R.drawable.tenis,
        "triatlon" to R.drawable.triatlon,
        "voleybol" to R.drawable.voleybol,
        "waterpolo" to R.drawable.waterpolo,
        "otros" to R.drawable.otros
    )

    fun drawableNameForSport(deporte: String): String {
        val normalizado = SportsTextUtils.normalizar(SportsNames.spanishSport(deporte))
        return deporteToDrawableName[normalizado] ?: "otros"
    }

    fun drawableResForSport(deporte: String): Int =
        drawableNameToRes[drawableNameForSport(deporte)] ?: R.drawable.otros

    fun eventBackgroundResId(deporte: String): Int = drawableResForSport(deporte)
}
