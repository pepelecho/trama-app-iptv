package com.trama.trama.ui.androidtv.fragment

import android.view.KeyEvent
import androidx.annotation.StringRes
import com.trama.trama.databinding.FragmentTvPlaceholderBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer

/**
 * Base de las secciones TV que todavía no tienen funcionalidad propia en esta fase:
 * solo muestran su título y un estado "Próximamente". No gestionan navegación interna,
 * así que el back siempre burbujea a la Activity.
 */
abstract class TvPlaceholderFragment(
    @StringRes private val sectionTitleRes: Int
) : BaseFragment<FragmentTvPlaceholderBinding>(FragmentTvPlaceholderBinding::inflate),
    BackNavigationConsumer {

    override fun initComponents() = Unit

    override fun initUi() {
        binding.tvSectionTitle.setText(sectionTitleRes)
        // Sin esto, LEFT desde el único foco de la pantalla (el mensaje) cae en la búsqueda de
        // foco genérica de Android y puede aterrizar en cualquier ítem del rail, no en el de la
        // página actual — a diferencia de Inicio, que sí enruta LEFT a focusRailMenu().
        binding.tvPlaceholderMessage.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                (activity as? TvMainActivity)?.focusRailMenu()
                true
            } else {
                false
            }
        }
    }

    override fun canHandleBack(): Boolean = false

    override fun handleBack(): Boolean = false
}
