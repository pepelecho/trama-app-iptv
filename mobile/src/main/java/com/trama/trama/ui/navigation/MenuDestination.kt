package com.trama.trama.ui.navigation

import androidx.fragment.app.Fragment
import com.trama.trama.ui.fragments.HomeFragment
import com.trama.trama.ui.fragments.MoviesFragment
import com.trama.trama.ui.fragments.MyListFragment
import com.trama.trama.ui.fragments.RecordingsFragment
import com.trama.trama.ui.fragments.SearchFragment
import com.trama.trama.ui.fragments.SeriesFragment
import com.trama.trama.ui.fragments.SettingsFragment
import com.trama.trama.ui.fragments.SportsFragment
import com.trama.trama.ui.fragments.TvFragment

enum class MenuDestination(val menuIndex: Int) {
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
        HOME -> HomeFragment()
        SEARCH -> SearchFragment()
        TV -> TvFragment()
        MOVIES -> MoviesFragment()
        SERIES -> SeriesFragment()
        SPORTS -> SportsFragment()
        RECORDINGS -> RecordingsFragment()
        MY_LIST -> MyListFragment()
        SETTINGS -> SettingsFragment()
    }

    companion object {
        fun fromMenuIndex(index: Int): MenuDestination? = entries.getOrNull(index)

        fun fromFragment(fragment: Fragment?): MenuDestination? = when (fragment) {
            is HomeFragment -> HOME
            is SearchFragment -> SEARCH
            is TvFragment -> TV
            is MoviesFragment -> MOVIES
            is SeriesFragment -> SERIES
            is SportsFragment -> SPORTS
            is RecordingsFragment -> RECORDINGS
            is MyListFragment -> MY_LIST
            is SettingsFragment -> SETTINGS
            else -> null
        }
    }
}
