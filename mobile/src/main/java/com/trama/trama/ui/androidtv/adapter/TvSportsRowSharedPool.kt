package com.trama.trama.ui.androidtv.adapter

import androidx.recyclerview.widget.RecyclerView

/**
 * Pools compartidos para las filas horizontales de la pantalla de Deportes en TV -- separados del
 * de Home ([TvRowSharedPool]) y ENTRE SÍ (evento vs. pastilla de torneo/deporte) para no mezclar
 * ViewHolders de formas distintas bajo el mismo viewType implícito (0): ni
 * [com.trama.trama.ui.androidtv.adapter.TvSportsEventRowAdapter] ni
 * [com.trama.trama.ui.androidtv.adapter.TvSportsCardRowAdapter] lo sobrescriben, así que
 * compartir un único pool entre ambos (bug real, `ClassCastException` reciclando una tarjeta de
 * evento como si fuera una pastilla) rompía en cuanto una fila de cada tipo coincidía en pantalla
 * -- mismo motivo por el que
 * [com.trama.trama.ui.androidtv.viewholder.TvChannelSliderRowViewHolder] tampoco comparte el pool
 * de Home.
 */
object TvSportsRowSharedPool {
    val eventPool: RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 24)
        // viewType 1 = botón «Más» de [TvSportsEventRowAdapter]: su click está ligado a la fila
        // que lo creó, así que NO debe reciclarse hacia otra fila (abriría el "ver más" ajeno).
        setMaxRecycledViews(1, 0)
        // viewType 2 = panel de sección vacía: uno por fila como mucho, no merece pool.
        setMaxRecycledViews(2, 0)
    }
    val cardPool: RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 24)
        // viewType 1 = botón «Más» de [TvSportsCardRowAdapter]: mismo motivo que en eventPool (su
        // click es el de la fila que lo creó: Torneos y Deportes abren listas distintas).
        setMaxRecycledViews(1, 0)
    }
}
