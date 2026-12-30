package com.trama.trama.ui.androidtv.navigation

import androidx.fragment.app.Fragment
import com.trama.trama.ui.androidtv.epg.EpgGuideFragment
import com.trama.trama.ui.androidtv.fragment.TvHomeFragment
import com.trama.trama.ui.androidtv.fragment.TvMoviesFragment
import com.trama.trama.ui.androidtv.fragment.TvMyListFragment
import com.trama.trama.ui.androidtv.fragment.TvRecordingsFragment
import com.trama.trama.ui.androidtv.fragment.TvSearchFragment
import com.trama.trama.ui.androidtv.fragment.TvSeriesFragment
import com.trama.trama.ui.androidtv.fragment.TvSportsFragment
import com.trama.trama.ui.androidtv.options.TvOptionsFragment

/**
 * Secciones del menú superior de Android TV. Mismo orden y mismos destinos
 * conceptuales que [com.trama.trama.ui.navigation.MenuDestination] (móvil), pero con
 * fragments propios de TV: la presentación no se comparte entre plataformas aunque
 * los datos subyacentes sí.
 */
enum class TvMenuDestination(val menuIndex: Int) {
    HOME(0),
    SEARCH(1),
    TV(2),
    MOVIES(3),
    SERIES(4),
    SPORTS(5),
    RECORDINGS(6),
    MY_LIST(7),
    SETTINGS(8);

    fun createFragment(): Fragment = when (this) {
        HOME -> TvHomeFragment()
        SEARCH -> TvSearchFragment()
        TV -> EpgGuideFragment()
        MOVIES -> TvMoviesFragment()
        SERIES -> TvSeriesFragment()
        SPORTS -> TvSportsFragment()
        RECORDINGS -> TvRecordingsFragment()
        MY_LIST -> TvMyListFragment()
        SETTINGS -> TvOptionsFragment()
    }

    companion object {
        fun fromMenuIndex(index: Int): TvMenuDestination? = entries.getOrNull(index)

        fun fromFragment(fragment: Fragment?): TvMenuDestination? = when (fragment) {
            is TvHomeFragment -> HOME
            is TvSearchFragment -> SEARCH
            is EpgGuideFragment -> TV
            is TvMoviesFragment -> MOVIES
            is TvSeriesFragment -> SERIES
            is TvSportsFragment -> SPORTS
            is TvRecordingsFragment -> RECORDINGS
            is TvMyListFragment -> MY_LIST
            is TvOptionsFragment -> SETTINGS
            else -> null
        }
    }
}
