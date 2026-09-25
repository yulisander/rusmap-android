package com.alex.rusmap.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.alex.rusmap.RusMapApplication
import com.alex.rusmap.di.AppContainer

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as RusMapApplication).container

/** Creates a view model through the explicit [AppContainer] (no reflection-based DI). */
@Composable
inline fun <reified VM : ViewModel> rusMapViewModel(noinline create: (AppContainer) -> VM): VM {
    val container = appContainer()
    return viewModel(factory = viewModelFactory { initializer { create(container) } })
}

/** Like [rusMapViewModel], with a [SavedStateHandle] that survives process death. */
@Composable
inline fun <reified VM : ViewModel> rusMapViewModelWithState(noinline create: (AppContainer, SavedStateHandle) -> VM): VM {
    val container = appContainer()
    return viewModel(factory = viewModelFactory { initializer { create(container, createSavedStateHandle()) } })
}
