package com.trama.trama.ui.androidtv.epg

import android.annotation.SuppressLint
import android.app.Activity
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import com.trama.trama.R

/**
 * Descripción completa de un programa (mantener pulsado OK sobre la celda, ver
 * `EpgGuideFragment.onKey`): panel a pantalla completa con velo oscuro translúcido sobre el resto
 * de la guía y una tarjeta anclada a la esquina superior derecha (mismo fondo que el resto de
 * popups de la guía). Si el texto no cabe en el alto máximo, el cuerpo se desplaza con barra
 * visible: el `ScrollView` pide su propio foco para que ↑/↓ hagan scroll en vez de mover la
 * selección de la guía por debajo.
 *
 * Recibe los textos ya formateados (título/metadatos/descripción) en vez de un `EpgProgramItem` +
 * zona horaria: la construcción de esas cadenas ya vive en `EpgGuideFragment.renderHeader`, así no
 * se duplica el formateo de fecha/hora en dos sitios.
 */
object EpgProgramDescriptionPopup {

    // Sin parent real: es el contenido de un PopupWindow que todavía no existe cuando se infla.
    @SuppressLint("InflateParams")
    fun show(
        activity: Activity,
        anchor: View,
        title: String,
        meta: String,
        description: String
    ): PopupWindow {
        val root = LayoutInflater.from(activity).inflate(R.layout.popup_epg_program_description, null)
        val card = root.findViewById<View>(R.id.epgDescriptionCard)
        root.findViewById<TextView>(R.id.epgDescriptionTitle).text = title
        val metaView = root.findViewById<TextView>(R.id.epgDescriptionMeta)
        metaView.text = meta
        metaView.visibility = if (meta.isBlank()) View.GONE else View.VISIBLE
        val scroll = root.findViewById<ScrollView>(R.id.epgDescriptionScroll)
        root.findViewById<TextView>(R.id.epgDescriptionText).text = description

        // Velo + tarjeta ya son el propio contenido (popup_epg_program_description.xml); el
        // PopupWindow solo los aloja a pantalla completa, sin fondo/sombra propios.
        val popup = PopupWindow(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, true).apply {
            setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
        }

        // Acota el alto del cuerpo si la descripción no cabe entera, para activar el scroll (con
        // barra visible) en vez de crecer sin límite fuera de la pantalla.
        card.measure(View.MeasureSpec.makeMeasureSpec((card.layoutParams as FrameLayout.LayoutParams).width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val maxHeightPx = activity.resources.getDimensionPixelSize(R.dimen.epg_description_popup_max_height)
        if (card.measuredHeight > maxHeightPx) {
            val chrome = card.measuredHeight - scroll.measuredHeight
            scroll.layoutParams = scroll.layoutParams.apply { height = (maxHeightPx - chrome).coerceAtLeast(0) }
        }

        // Tocar el velo (fuera de la tarjeta) cierra el panel, igual que BACK. OK/ENTER NO cierra
        // aquí: se abre con una pulsación larga de ese mismo botón, así que mientras el usuario
        // sigue sujetándolo Android sigue mandando ACTION_DOWN de repetición (auto-repeat de tecla
        // mantenida) -- si esos DOWN también cerraran el panel, se abriría y se cerraría solo antes
        // de que el usuario llegue a soltar el botón. BACK es una tecla distinta, sin ese problema.
        root.setOnClickListener { popup.dismiss() }
        root.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            popup.dismiss()
            true
        }
        popup.setOnDismissListener { anchor.requestFocus() }

        popup.showAtLocation(anchor, Gravity.FILL, 0, 0)
        // La primera vez que se muestra, el ScrollView puede no estar aún medido/adjunto en este
        // punto: requestFocus() no hace nada si se llama de forma síncrona aquí (mismo caso que
        // EpgGuideFragment.onResume() con el Canvas). Un post lo resuelve.
        root.post { scroll.requestFocus() }
        return popup
    }
}
