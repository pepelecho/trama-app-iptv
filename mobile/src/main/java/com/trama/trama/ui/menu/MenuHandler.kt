package com.trama.trama.ui.menu

import android.view.View
import com.trama.trama.databinding.FragmentMenuBinding

class MenuHandler(
    private val binding: FragmentMenuBinding,
    private val onMenuSelected: (Int) -> Unit
) {

    private var isMenuOpen = false

    val menuOpen: Boolean
        get() = isMenuOpen

    private val menuItems = with(binding) {
        listOf(
            menuInicio, menuBuscar, menuTv, menuCine, menuSeries,
            menuDeportes, menuGrabaciones, menuMiLista, menuOpciones
        )
    }

    private val redPoints = with(binding) {
        listOf(
            redPointInicio, redPointBuscar, redPointTv, redPointCine, redPointSeries,
            redPointDeportes, redPointGrabaciones, redPointMiLista, redPointOpciones
        )
    }

    private val hamburgerLines = with(binding) {
        listOf(line1, line2, line3)
    }

    companion object {
        private const val ANIMATION_DURATION = 300L
    }

    init {
        setupListeners()
        selectMenu(0)
    }

    private fun setupListeners() {
        binding.menuToggle.setOnClickListener { toggleMenu() }
        binding.menuOverlay.setOnClickListener { closeMenu() }

        menuItems.forEachIndexed { index, item ->
            item.setOnClickListener {
                selectMenu(index)
                onMenuSelected(index)
                closeMenu()
            }
        }
    }

    fun toggleMenu() {
        if (isMenuOpen) closeMenu() else openMenu()
    }

    fun openMenu() {
        if (isMenuOpen) return

        binding.menuOverlay.visibility = View.VISIBLE
        binding.menu.apply {
            translationX = -width.toFloat()
            animate()
                .translationX(0f)
                .setDuration(ANIMATION_DURATION)
                .start()
        }

        animateHamburger(isOpen = true)
        isMenuOpen = true
    }

    fun closeMenu() {
        if (!isMenuOpen) return

        binding.menu.animate()
            .translationX(-binding.menu.width.toFloat())
            .setDuration(ANIMATION_DURATION)
            .withEndAction {
                binding.menuOverlay.visibility = View.GONE
            }
            .start()

        animateHamburger(isOpen = false)
        isMenuOpen = false
    }

    private fun animateHamburger(isOpen: Boolean) {
        val (line1, line2, line3) = hamburgerLines

        if (isOpen) {
            line1.animate()
                .rotation(-45f)
                .translationY(22f)
                .scaleX(1.20f)
            line2.animate().alpha(0f).setDuration(ANIMATION_DURATION).start()
            line3.animate()
                .rotation(45f)
                .translationY(-17f)
                .translationX(-1f)
                .scaleX(1.20f)
        } else {
            line1.animate().rotation(0f).translationY(0f).scaleX(1f).setDuration(ANIMATION_DURATION).start()
            line2.animate().alpha(1f).setDuration(ANIMATION_DURATION).start()
            line3.animate().rotation(0f).translationY(0f).scaleX(1f).setDuration(ANIMATION_DURATION).start()
        }
    }

    fun selectMenu(index: Int) {
        redPoints.forEachIndexed { i, view ->
            view.visibility = if (i == index) View.VISIBLE else View.GONE
        }
    }
}
