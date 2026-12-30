package com.trama.trama.ui.common

import android.app.Activity
import android.widget.FrameLayout
import androidx.appcompat.view.ContextThemeWrapper
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.ui.androidtv.viewholder.TvHomeRowViewHolder
import com.trama.trama.ui.androidtv.viewholder.TvSportsCardRowViewHolder
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Una tarjeta reciclada conserva el contexto de la pantalla que la creó: si el almacén de
 * reciclado sobrevive a esa pantalla, la siguiente recibe tarjetas de una Activity destruida y
 * Glide cierra la app ("You cannot start a load for a destroyed activity").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RowPoolPerScreenTest {

    private fun newScreen(): FrameLayout {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return FrameLayout(ContextThemeWrapper(activity, R.style.Theme_Trama))
    }

    private fun pool(row: RecyclerView.ViewHolder) =
        row.itemView.findViewById<RecyclerView>(R.id.rowRecycler).recycledViewPool

    @Test
    fun `las filas de deportes de otra pantalla no comparten tarjetas`() {
        val first = TvSportsCardRowViewHolder.from(newScreen(), onClick = {})
        val second = TvSportsCardRowViewHolder.from(newScreen(), onClick = {})

        assertNotSame(pool(first), pool(second))
    }

    @Test
    fun `las filas de inicio de otra pantalla no comparten tarjetas`() {
        val first = TvHomeRowViewHolder.from(newScreen())
        val second = TvHomeRowViewHolder.from(newScreen())

        assertNotSame(pool(first), pool(second))
    }

    @Test
    fun `el pool se comparte dentro de una pantalla y se estrena en la siguiente`() {
        val shared = ScreenViewPool()
        val first = newScreen().context
        val second = newScreen().context

        val firstPool = shared.forContext(first)

        assertSame(firstPool, shared.forContext(first))
        assertNotSame(firstPool, shared.forContext(second))
    }
}
