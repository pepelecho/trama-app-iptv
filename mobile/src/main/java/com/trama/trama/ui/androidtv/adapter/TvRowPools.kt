package com.trama.trama.ui.androidtv.adapter

import androidx.recyclerview.widget.RecyclerView

/*
 * Pools de reciclado de las filas horizontales de TV. Cada adaptador de secciones crea los suyos:
 * las tarjetas fijan al crearse su contexto, sus acciones de foco y su corrutina, así que no
 * pueden sobrevivir a la pantalla (con pools globales la app se cerraba al volver a Deportes).
 */

/** Carteles de Inicio. */
fun newTvRowPool() = RecyclerView.RecycledViewPool().apply {
    setMaxRecycledViews(0, 24)
}

/** Tarjetas de evento deportivo. Separado de [newTvSportsCardPool]: ambos usan viewType 0. */
fun newTvSportsEventPool() = RecyclerView.RecycledViewPool().apply {
    setMaxRecycledViews(0, 24)
    // viewType 1 = botón «Más» de [TvSportsEventRowAdapter]: su click está ligado a la fila
    // que lo creó, así que NO debe reciclarse hacia otra fila (abriría el "ver más" ajeno).
    setMaxRecycledViews(1, 0)
    // viewType 2 = panel de sección vacía: uno por fila como mucho, no merece pool.
    setMaxRecycledViews(2, 0)
}

/** Pastillas de torneo y deporte. */
fun newTvSportsCardPool() = RecyclerView.RecycledViewPool().apply {
    setMaxRecycledViews(0, 24)
    // viewType 1 = botón «Más» de [TvSportsCardRowAdapter]: mismo motivo que en los eventos.
    setMaxRecycledViews(1, 0)
}
