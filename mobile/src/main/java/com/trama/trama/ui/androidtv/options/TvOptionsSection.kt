package com.trama.trama.ui.androidtv.options

import androidx.annotation.StringRes
import com.trama.trama.R

/**
 * Secciones del shell Opciones TV v2. Todas con contenido real: General, Listas, Reproducción,
 * Deportes, Control parental, Otros (estas dos replican sus pantallas de móvil con presentación
 * D-pad, ver TvOptionsParentalSection / TvOptionsOtherSection) y Legal (TvOptionsLegalSection).
 */
enum class TvOptionsSection(@param:StringRes val titleRes: Int) {
    GENERAL(R.string.settings_section_general),
    LISTS(R.string.settings_section_lists),
    PLAYBACK(R.string.settings_section_playback),
    SPORTS(R.string.settings_section_sports),
    PARENTAL(R.string.settings_section_parental),
    OTHER(R.string.settings_section_other),
    LEGAL(R.string.settings_section_legal);
}
