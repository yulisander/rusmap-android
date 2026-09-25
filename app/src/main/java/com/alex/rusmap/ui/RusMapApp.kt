package com.alex.rusmap.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.ui.onboarding.OnboardingScreen
import com.alex.rusmap.ui.theme.RusMapTheme

/** Root: theme from settings, first-run onboarding, then the main shell. */
@Composable
fun RusMapApp(appVm: AppViewModel) {
    val settings by appVm.settings.collectAsStateWithLifecycle()
    val dark = when (settings?.themeMode ?: ThemeMode.SYSTEM) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    RusMapTheme(darkTheme = dark) {
        val current = settings
        when {
            current == null -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) }
            !current.onboardingCompleted -> OnboardingScreen(onFinished = appVm::completeOnboarding)
            else -> MainScreen(appVm)
        }
    }
}
