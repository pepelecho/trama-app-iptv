package com.trama.trama.core.util

import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.player.vlc.ChannelKeys

/**
 * Clave estable para [com.trama.trama.data.local.ChannelOptionsStore] ("Opciones de canal") —
 * pensada para sobrevivir a recargas del catálogo. [ChannelKeyResolver.compositeKey]
 * (`playlistId:streamId`, usado para grabaciones/catchup/favoritos) no sirve aquí: en playlists
 * solo-M3U sin `streamId`, cae a la URL cruda del canal, y algunos proveedores rotan tokens de
 * sesión en cada descarga — con eso, la clave cambiaría en cada recarga de la guía y las
 * opciones guardadas por canal "desaparecerían". Aquí se normaliza la URL igual que
 * [ChannelKeys.fromUrl] (usado con éxito para el mismo problema en la memoria de fallback del
 * decodificador): host + path, sin query ni tokens.
 *
 * Se calcula UNA sola vez a partir de datos crudos del catálogo — en el origen (`buildChannel`,
 * `toSliderItem`, `toPlayerChannelItem`) — y se guarda como campo (`TvChannel.optionsKey`,
 * `HomeSliderItem.optionsKey`, `PlayerChannelItem.optionsKey`). Los consumidores deben LEER ese
 * campo, nunca volver a llamar a `build()` a partir de esos objetos ya construidos: `name`/
 * `title` en ellos puede llevar ya el nombre override aplicado, y recalcular la clave desde ahí
 * (en vez del nombre original de catálogo) produce una clave distinta a la usada para guardar,
 * dejando el override huérfano.
 */
object ChannelOptionsKey {

    fun build(playlistId: Long?, streamId: String?, streamUrl: String?, name: String): String {
        val stable = streamId?.trim()?.takeIf { it.isNotEmpty() }
            ?: streamUrl?.let { ChannelKeys.fromUrl(it) }?.takeIf { it.isNotEmpty() }
            ?: name.trim().lowercase()
        return "${playlistId ?: 0L}:$stable"
    }

    fun build(playlistId: Long, item: AnalyzedItem, resolvedUrl: String?): String =
        build(playlistId, item.streamId, resolvedUrl ?: item.url, item.name)
}
