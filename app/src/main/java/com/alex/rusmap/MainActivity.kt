package com.alex.rusmap

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.alex.rusmap.ui.AppViewModel
import com.alex.rusmap.ui.RusMapApp
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val appViewModel: AppViewModel by viewModels {
        viewModelFactory { initializer { AppViewModel((application as RusMapApplication).container.settingsRepository) } }
    }

    /** The UI is Russian regardless of the device language, so library strings match the app's own. */
    override fun attachBaseContext(newBase: Context) {
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(Locale.forLanguageTag("ru-RU"))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent { RusMapApp(appViewModel) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        appViewModel.onDeepLink(intent.dataString)
    }
}
