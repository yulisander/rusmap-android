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

    fun onDeepLink(uri: String?) {
        if (uri.isNullOrBlank()) return
        _pendingLink.value = DeepLinkParser.parse(uri)
    }

    fun onDeepLinkHandled() {
        _pendingLink.value = null
    }

    fun completeOnboarding() {
        viewModelScope.launch { settingsRepository.update { it.copy(onboardingCompleted = true) } }
    }
}
