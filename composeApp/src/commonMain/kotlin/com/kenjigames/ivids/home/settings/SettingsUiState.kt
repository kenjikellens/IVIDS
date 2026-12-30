package com.kenjigames.ivids.home.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.home.CatalogSettingsTarget

/** Remember-safe UI navigation state holding the active modal and Phone sub-screen for [SettingsScreen]. */
class SettingsUiState {
    /** Currently visible modal dialog or bottom sheet route, or `null` when closed. */
    internal var activeModal by mutableStateOf<SettingsModalRoute?>(null)
        private set

    /** Currently visible Phone category drill-down page, or `null` at the root directory. */
    internal var phoneSubscreen by mutableStateOf<PhoneCategorySubscreen?>(null)
        private set

    /** Whether a settings modal dialog or bottom sheet is currently open. */
    val hasActiveModal: Boolean get() = activeModal != null

    /** Whether a Phone category drill-down sub-screen is currently open. */
    val hasPhoneSubscreen: Boolean get() = phoneSubscreen != null

    /** Opens [route] as the active modal dialog or bottom sheet. */
    internal fun openModal(route: SettingsModalRoute) {
        activeModal = route
    }

    /** Dismisses any open modal dialog or bottom sheet. */
    internal fun dismissModal() {
        activeModal = null
    }

    /** Navigates into [subscreen] inside the Phone settings layout. */
    internal fun openSubscreen(subscreen: PhoneCategorySubscreen) {
        phoneSubscreen = subscreen
    }

    /** Applies an external [CatalogSettingsTarget] deep-link route into modal or sub-screen state. */
    internal fun applyTarget(target: CatalogSettingsTarget?) {
        when (target) {
            CatalogSettingsTarget.Language -> activeModal = SettingsModalRoute.Language
            CatalogSettingsTarget.Appearance -> phoneSubscreen = PhoneCategorySubscreen.Appearance
            CatalogSettingsTarget.ResponseDelay -> activeModal = SettingsModalRoute.DelayAction
            CatalogSettingsTarget.AdultContent -> activeModal = SettingsModalRoute.AdultContent
            CatalogSettingsTarget.DataSaver -> activeModal = SettingsModalRoute.DataSaver
            CatalogSettingsTarget.PlaybackSources -> phoneSubscreen = PhoneCategorySubscreen.PlaybackSources
            CatalogSettingsTarget.LiveTvPlaylists -> activeModal = SettingsModalRoute.M3uPlaylists
            CatalogSettingsTarget.Updates -> phoneSubscreen = PhoneCategorySubscreen.Updates
            CatalogSettingsTarget.AppInfo -> activeModal = SettingsModalRoute.AppInfo
            null -> Unit
        }
    }

    /** Pops an active modal first, then an active Phone sub-screen, returning `true` when handled. */
    fun handleBack(): Boolean = when {
        activeModal != null -> {
            activeModal = null
            true
        }
        phoneSubscreen != null -> {
            phoneSubscreen = null
            true
        }
        else -> false
    }
}
