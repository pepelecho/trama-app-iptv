package com.trama.trama.ui.common

import android.graphics.drawable.TransitionDrawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R

/**
 * Degradado de la cabecera del móvil (logo + menú, vista [R.id.header] de la actividad). Con el
 * contenido en su posición original basta el degradado suave de siempre; en cuanto la lista se
 * desplaza, el logo queda sobre pósters y texto y se funde un degradado de negro a transparente.
 * La cabecera es de la actividad y la comparten todas las pantallas: cada una la deja como estaba
 * al pausarse.
 */
object TopBarScrim {

    private const val FADE_MS = 180
    private const val DEFAULT_THRESHOLD_DP = 12

    private fun bar(fragment: Fragment): View? = fragment.activity?.findViewById(R.id.header)

    /** Enciende o apaga el degradado con fundido. */
    fun set(fragment: Fragment, on: Boolean) {
        val bar = bar(fragment) ?: return
        var td = bar.background as? TransitionDrawable
        if (td == null || bar.getTag(R.id.tag_top_bar_scrim) != true) {
            val ctx = bar.context
            val base = ContextCompat.getDrawable(ctx, R.drawable.bg_gradient)?.mutate() ?: return
            val scrim = ContextCompat.getDrawable(ctx, R.drawable.bg_header_scrim)?.mutate() ?: return
            td = TransitionDrawable(arrayOf(base, scrim))
            bar.background = td
            bar.setTag(R.id.tag_top_bar_scrim, true)
            bar.setTag(R.id.tag_top_bar_scrim_on, false)
        }
        val current = bar.getTag(R.id.tag_top_bar_scrim_on) == true
        if (current == on) return
        bar.setTag(R.id.tag_top_bar_scrim_on, on)
        if (on) td.startTransition(FADE_MS) else td.reverseTransition(FADE_MS)
    }

    /** Deja la cabecera con su degradado de siempre. */
    fun reset(fragment: Fragment) {
        val bar = bar(fragment) ?: return
        bar.setBackgroundResource(R.drawable.bg_gradient)
        bar.setTag(R.id.tag_top_bar_scrim, false)
        bar.setTag(R.id.tag_top_bar_scrim_on, false)
    }

    /** Lista con scroll vertical: degradado cuando se ha desplazado más de [thresholdDp]. */
    fun bind(fragment: Fragment, list: RecyclerView, thresholdDp: Int = DEFAULT_THRESHOLD_DP) {
        val px = (thresholdDp * list.resources.displayMetrics.density).toInt()
        val update = { set(fragment, list.computeVerticalScrollOffset() > px) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = update()
        })
        observe(fragment, update)
    }

    /** Pantalla con [NestedScrollView]. */
    fun bind(fragment: Fragment, scroll: NestedScrollView, thresholdDp: Int = DEFAULT_THRESHOLD_DP) {
        val px = (thresholdDp * scroll.resources.displayMetrics.density).toInt()
        val update = { set(fragment, scroll.scrollY > px) }
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> update() })
        observe(fragment, update)
    }

    /** Pantalla con su propio criterio (Inicio): llama a [update] al volver y limpia al pausarse. */
    fun observe(fragment: Fragment, update: () -> Unit) {
        fragment.viewLifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> fragment.view?.post { update() }
                Lifecycle.Event.ON_PAUSE -> reset(fragment)
                else -> Unit
            }
        })
    }
}
