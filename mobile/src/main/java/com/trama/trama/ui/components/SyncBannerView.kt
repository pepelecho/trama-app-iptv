package com.trama.trama.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.ui.widgets.LoadingDotsView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Avisos de sincronización, comunes a toda la app: UNA instancia en la Activity raíz de cada
 * plataforma (`activity_main.xml` en móvil, `activity_tv_main.xml` en TV), por encima de
 * cualquier sección (también Opciones, que es donde se pulsa «Actualizar»). No sustituye ni tapa
 * el contenido y no recibe foco.
 *
 * Pinta lo que diga [SyncNoticeCenter] —nada más—, así que hereda su regla: solo avisa de trabajo
 * pedido por el usuario, nunca de actualizaciones automáticas en segundo plano. Una fila por
 * tipo, apiladas (lista arriba, EPG debajo) para que puedan verse las dos a la vez:
 *  - en curso: puntos animados + "Actualizando…";
 *  - recién terminada: check verde + "Lista actualizada" / "Guía EPG actualizada" unos segundos.
 */
class SyncBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private class Row(val root: View) {
        val dots: LoadingDotsView = root.findViewById(R.id.syncNoticeDots)
        val check: View = root.findViewById(R.id.syncNoticeCheck)
        val text: TextView = root.findViewById(R.id.syncNoticeText)
    }

    private val rows: Map<SyncNoticeCenter.Kind, Row>
    private var observation: Job? = null
    private var lastNotices: List<SyncNoticeCenter.Notice> = emptyList()

    /** Oculta la banda aunque haya avisos en curso (p. ej. mientras el añadidor/editor de listas
     * está en pantalla, que ya muestra su propio estado y donde la banda tapa sus botones). */
    var suppressed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            render(lastNotices)
        }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val inflater = LayoutInflater.from(context)
        rows = SyncNoticeCenter.Kind.entries.associateWith { kind ->
            val root = inflater.inflate(R.layout.view_sync_notice_row, this, false)
            if (kind != SyncNoticeCenter.Kind.entries.first()) {
                (root.layoutParams as LayoutParams).topMargin =
                    resources.getDimensionPixelSize(R.dimen.sync_notice_row_spacing)
            }
            addView(root)
            Row(root)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isInEditMode) return
        val owner = findViewTreeLifecycleOwner() ?: return
        val center = TramaApplication.from(context.applicationContext).container.syncNoticeCenter
        observation?.cancel()
        observation = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                center.notices.collect(::render)
            }
        }
    }

    override fun onDetachedFromWindow() {
        observation?.cancel()
        observation = null
        super.onDetachedFromWindow()
    }

    private fun render(notices: List<SyncNoticeCenter.Notice>) {
        lastNotices = notices
        rows.forEach { (kind, row) ->
            val notice = notices.firstOrNull { it.kind == kind }
            if (notice == null) {
                // LoadingDotsView solo anima mientras SU visibilidad es VISIBLE: se apaga también.
                row.dots.visibility = View.GONE
                row.root.visibility = View.GONE
                return@forEach
            }
            row.text.setText(messageFor(notice))
            row.dots.visibility = if (notice.done) View.GONE else View.VISIBLE
            row.check.visibility = if (notice.done) View.VISIBLE else View.GONE
            row.root.visibility = View.VISIBLE
        }
        visibility = if (notices.isEmpty() || suppressed) View.GONE else View.VISIBLE
    }

    private fun messageFor(notice: SyncNoticeCenter.Notice): Int = when (notice.kind) {
        SyncNoticeCenter.Kind.LIST ->
            if (notice.done) R.string.editor_update_success else R.string.catalog_syncing_banner
        SyncNoticeCenter.Kind.EPG ->
            if (notice.done) R.string.editor_epg_update_success else R.string.editor_epg_update_in_progress
    }
}
