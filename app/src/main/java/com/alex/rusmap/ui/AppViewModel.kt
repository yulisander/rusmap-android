package com.alex.rusmap.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.link.DeepLink
import com.alex.rusmap.core.domain.link.DeepLinkParser
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** App-wide state: settings for theming/onboarding and the pending deep link. */
class AppViewModel(private val settingsRepository: SettingsRepository) : ViewModel() {
    /** Null until settings are loaded (avoids flashing onboarding for returning users). */
    val settings: StateFlow<AppSettings?> = settingsRepository.settings
        .map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _pendingLink = MutableStateFlow<DeepLink?>(null)
    val pendingLink: StateFlow<DeepLink?> = _pendingLink.asStateFlow()

    // A link opened during guidance waits for it to end: the guidance screen hid the place, route or search it opened,
    // and its camera move took the map away from the route. An unrecognised link is reported at once.
    private var navigating = false
    private var waitingLink: DeepLink? = null
    private val _linkWaits = MutableStateFlow(false)

    /** A link started waiting for guidance to end; a one-shot message (see [onLinkWaitsShown]). */
    val linkWaits: StateFlow<Boolean> = _linkWaits.asStateFlow()

    fun onDeepLink(uri: String?) {
        if (uri.isNullOrBlank()) return
        val link = DeepLinkParser.parse(uri)
        if (navigating && link !is DeepLink.Invalid) {
            waitingLink = link
            _linkWaits.value = true
        } else {
            _pendingLink.value = link
        }
    }

    /** Guidance started or ended; when it ends, a link that waited for it becomes the pending link. */
    fun setNavigating(active: Boolean) {
        navigating = active
        if (!active) {
            waitingLink?.let { _pendingLink.value = it }
            waitingLink = null
        }
    }

    fun onLinkWaitsShown() {
        _linkWaits.value = false
    }

    fun onDeepLinkHandled() {
        _pendingLink.value = null
    }

    fun completeOnboarding() {
        viewModelScope.launch { settingsRepository.update { it.copy(onboardingCompleted = true) } }
    }
}
