package com.alex.rusmap.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.alex.rusmap.R

/** Intents to other apps. Only http(s), tel: and mailto: targets are ever launched. */
object ExternalActions {
    fun share(context: Context, text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_TITLE, title)
        }
        start(context, Intent.createChooser(send, title))
    }

    fun openWeb(context: Context, url: String): Boolean {
        val uri = runCatching { url.toUri() }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        return start(context, Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    }

    fun dial(context: Context, phone: String): Boolean =
        start(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone.filter { it.isDigit() || it == '+' }, null)))

    fun email(context: Context, address: String): Boolean =
        start(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)))

    fun copy(context: Context, label: String, text: String) {
        ContextCompat.getSystemService(context, ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun openAppSettings(context: Context): Boolean = start(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )

    fun openLocationSettings(context: Context): Boolean = start(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, R.string.error_no_app_for_action, android.widget.Toast.LENGTH_SHORT).show()
        false
    }
}

/**
 * Opens the system file picker (Storage Access Framework). It can be missing or disabled (no «Files» app, kiosk and
 * work profiles, some emulator images): the launch then throws instead of opening anything, which crashed the app.
 * Explains with a toast instead; returns whether the picker was started.
 */
fun <I> ActivityResultLauncher<I>.launchPicker(context: Context, input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    android.widget.Toast.makeText(context, R.string.error_no_file_picker, android.widget.Toast.LENGTH_LONG).show()
    false
}

