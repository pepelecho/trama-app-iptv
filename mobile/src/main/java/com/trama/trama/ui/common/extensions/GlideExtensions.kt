package com.trama.trama.ui.common.extensions

import android.widget.ImageView
import com.bumptech.glide.Glide

/**
 * Cancela la carga Glide de esta vista sin depender de la Activity que la contiene.
 *
 * `Glide.with(view)` / `Glide.with(activityContext)` lanzan "You cannot start a load for a destroyed
 * activity" si la Activity ya está destruida, aunque solo se quiera limpiar: pasaba al desmontar
 * las listas dentro de `onDestroy` (los ViewHolder se reciclan y limpian su imagen). Con el contexto
 * de aplicación nunca falla: Glide localiza la petición por la vista y la cancela igual, y si la
 * Activity ya se destruyó, Glide ya había cancelado sus cargas.
 */
fun ImageView.clearGlideSafely() {
    Glide.with(context.applicationContext).clear(this)
}
