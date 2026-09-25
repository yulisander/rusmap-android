package com.alex.rusmap.ui.panorama

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.Panorama
import com.alex.rusmap.core.domain.route.RussianInstructionBuilder
import com.alex.rusmap.ui.common.DemoBadge
import com.alex.rusmap.ui.common.ProviderRequiredCard
import com.alex.rusmap.ui.settings.MorePageScaffold
import kotlin.math.abs
import kotlin.random.Random

/**
 * Street-level view page. Without a licensed imagery provider it says so; in demo mode it renders a
 * locally generated synthetic scene that is watermarked as not being a photograph.
 */
@Composable
fun PanoramaScreen(availability: FeatureAvailability, panorama: Panorama?, onEnableDemo: () -> Unit, onBack: () -> Unit) {
    MorePageScaffold(stringResource(R.string.panorama_title), onBack) {
        when {
            availability == FeatureAvailability.ProviderRequired || panorama == null -> Column(Modifier.padding(16.dp)) {
                ProviderRequiredCard(text = stringResource(R.string.panorama_provider_required_text), onEnableDemo = onEnableDemo)
            }
            else -> SyntheticPanorama(panorama)
        }
    }
}

@Composable
private fun SyntheticPanorama(panorama: Panorama) {
    var heading by rememberSaveable { mutableDoubleStateOf(panorama.headingDegrees) }
    val seed = panorama.id.hashCode()
    val description = stringResource(R.string.panorama_demo_watermark)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = description }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { _, dragAmount -> heading = ((heading - dragAmount / 4.0) % 360 + 360) % 360 }
                    },
            ) {
                val horizon = size.height * 0.55f
                drawRect(Brush.verticalGradient(listOf(Color(0xFF7FB3E0), Color(0xFFD7E9F7)), endY = horizon), size = Size(size.width, horizon))
                drawRect(Color(0xFF8D8D8D), topLeft = Offset(0f, horizon), size = Size(size.width, size.height - horizon))
                drawRect(Color(0xFFE0E0E0), topLeft = Offset(size.width * 0.46f, horizon), size = Size(size.width * 0.08f, size.height - horizon))
                // Deterministic "buildings" around a 360° ring; offset by heading.
                val random = Random(seed)
                val buildings = List(36) { random.nextFloat() to random.nextFloat() }
                val degreesPerPx = 90f / size.width
                buildings.forEachIndexed { i, (h, shade) ->
                    val azimuth = i * 10f
                    val delta = (azimuth - heading.toFloat() + 540f) % 360f - 180f
                    if (abs(delta) > 60f) return@forEachIndexed
                    val x = size.width / 2 + delta / degreesPerPx
                    val height = horizon * (0.25f + 0.6f * h)
                    val width = size.width / 9f
                    val color = Color(0.45f + 0.3f * shade, 0.45f + 0.25f * shade, 0.5f + 0.2f * shade)
                    drawRect(color, topLeft = Offset(x - width / 2, horizon - height), size = Size(width, height))
                }
            }
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.align(Alignment.TopCenter).padding(12.dp)) {
                Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DemoBadge()
                    Text(stringResource(R.string.panorama_demo_watermark), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val normalized = heading.toInt()
            Text(
                stringResource(R.string.panorama_heading, normalized, RussianInstructionBuilder.compassDirection(normalized)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(CoordinateFormatter.decimal(panorama.location), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.panorama_drag_hint), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalIconButton(onClick = { heading = ((heading - 30) % 360 + 360) % 360 }) {
                    Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = stringResource(R.string.panorama_turn_left))
                }
                FilledTonalIconButton(onClick = { heading = (heading + 30) % 360 }) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = stringResource(R.string.panorama_turn_right))
                }
            }
        }
    }
}
