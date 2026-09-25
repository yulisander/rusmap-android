package com.alex.rusmap.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * Shows each one-shot [message] (a view-model state field) once. The message is consumed through [onConsumed] right
 * away, so it is not repeated after recreation. That changes the effect key, so [show] (usually a snackbar that waits
 * for its timeout or action) runs in the screen's scope: inside the effect it would be cancelled on the next frame
 * and the snackbar would vanish before anyone could read it.
 */
@Composable
fun <T : Any> OneShotMessageEffect(message: T?, onConsumed: () -> Unit, show: suspend (T) -> Unit) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        onConsumed()
        scope.launch { show(current) }
    }
}
