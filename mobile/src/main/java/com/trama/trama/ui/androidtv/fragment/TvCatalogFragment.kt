package com.trama.trama.ui.androidtv.fragment

import android.view.KeyEvent
import android.view.View
import com.trama.trama.R
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.databinding.FragmentTvCatalogBinding
import com.trama.trama.ui.androidtv.activity.TvMainActivity
import com.trama.trama.ui.androidtv.catalog.TvCatalogFragmentSetup
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.androidtv.navigation.emptyStateKeyListener
import com.trama.trama.ui.catalog.CatalogBrowseHelper
import com.trama.trama.ui.fragments.BaseFragment
import com.trama.trama.ui.navigation.BackNavigationConsumer

/**
 * Películas/Series en Android TV: mismas filas que la pantalla equivalente de móvil
 * ([com.trama.trama.ui.fragments.MoviesFragment]/[com.trama.trama.ui.fragments.SeriesFragment])
 * — Novedades, Continuar viendo, Mi lista y categorías paginadas — servidas por los mismos
 * repositorios, con la presentación en filas horizontales propia de TV (ver
 * [com.trama.trama.ui.androidtv.catalog.TvCatalogRowsCoordinator]).
 */
abstract class TvCatalogFragment(
    private val kind: CatalogKind
) : BaseFragment<FragmentTvCatalogBinding>(FragmentTvCatalogBinding::inflate),
    BackNavigationConsumer {

    private var browseHelper: CatalogBrowseHelper? = null

    override fun initComponents() = Unit

    override fun initUi() {
        binding.tvCatalogEmptyMessage.text = getString(R.string.catalog_empty)
        // Sin contenido, el mensaje es lo único enfocable (como en Grabaciones): IZQUIERDA lleva al menú.
        binding.tvCatalogEmptyMessage.setOnKeyListener(emptyStateKeyListener(::focusMenu))
        // Igual que TvPlaceholderFragment: sin esto, LEFT desde el primer foco de la pantalla
        // puede aterrizar en cualquier ítem del rail en vez del de esta sección.
        binding.rvCatalog.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                focusMenu()
                true
            } else {
                false
            }
        }

        browseHelper = TvCatalogFragmentSetup.setup(
            fragment = this,
            kind = kind,
            listView = binding.rvCatalog,
            loadingIndicator = binding.tvCatalogLoading,
            emptyView = binding.tvCatalogEmptyMessage,
            emptyMessage = getString(R.string.catalog_empty),
            onNavigateToTop = ::returnToTop,
            onNavigateToMenu = ::focusMenu,
            onFirstRowsReady = ::ensureInitialFocus
        )
    }

    override fun onResume() {
        super.onResume()
        browseHelper?.onResume()
    }

    override fun onDestroyView() {
        browseHelper?.destroy()
        browseHelper = null
        super.onDestroyView()
    }

    /** BACK con la lista desplazada: vuelve a la primera fila y enfoca su primera tarjeta -- NO
     * el contenedor de la fila (`itemView`), que no es focusable y por eso a veces el foco se
     * quedaba "perdido" en una tarjeta ya reciclada más abajo (fila visible pero sin título,
     * como si no hubiera vuelto arriba de verdad). Misma tarjeta-no-contenedor que usa
     * [com.trama.trama.ui.androidtv.viewholder.TvHeroViewHolder] al bajar del Hero. */
    private fun returnToTop() {
        val list = bindingOrNull?.rvCatalog ?: return
        TvDpadNavigation.focusFirstCardInContentRow(list, rowPosition = 0)
    }

    /**
     * Tras la primera carga de filas: si ninguna TARJETA tiene ya el foco (el RecyclerView puede
     * haberlo capturado él mismo -- foco "huérfano" que no baja a las tarjetas y deja al mando sin
     * poder navegar -- si [com.trama.trama.ui.androidtv.activity.TvMainActivity] agotó sus
     * reintentos de foco inicial mientras el catálogo aún cargaba), enfoca la primera tarjeta a
     * mano. Si el foco real ya está en otra tarjeta, o se ha ido fuera de esta pantalla (el rail),
     * no se lo quita.
     */
    private fun ensureInitialFocus() {
        val binding = bindingOrNull ?: return
        val list = binding.rvCatalog
        val currentFocus = activity?.currentFocus
        val focusedOnRealCard = currentFocus != null && currentFocus !== list && currentFocus.isDescendantOf(list)
        val focusedOutsideThisScreen = currentFocus != null && !currentFocus.isDescendantOf(binding.root)
        CatalogDebugLog.series(
            "ensureInitialFocus kind=$kind currentFocus=${currentFocus?.javaClass?.simpleName} " +
                "focusedOnRealCard=$focusedOnRealCard focusedOutsideThisScreen=$focusedOutsideThisScreen " +
                "listChildren=${list.childCount}"
        )
        if (focusedOnRealCard) return
        if (focusedOutsideThisScreen) return
        TvDpadNavigation.focusFirstCardInContentRow(list, rowPosition = 0)
        CatalogDebugLog.series("ensureInitialFocus result focus=${activity?.currentFocus?.javaClass?.simpleName}")
    }

    private fun View.isDescendantOf(ancestor: View): Boolean {
        var current: View? = this
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    private fun focusMenu() {
        (activity as? TvMainActivity)?.focusRailMenu()
    }

    override fun canHandleBack(): Boolean = binding.rvCatalog.computeVerticalScrollOffset() != 0

    override fun handleBack(): Boolean {
        if (!canHandleBack()) return false
        returnToTop()
        return true
    }
}
