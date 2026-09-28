package com.alex.rusmap.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.common.ErrorBlock
import com.alex.rusmap.ui.common.LoadingRow
import com.alex.rusmap.ui.common.categoryLabel
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.icon

/** Bottom list for category/search results shown on the map. */
@Composable
fun ResultsPanel(
    results: ResultsState,
    reference: GeoPoint,
    units: UnitSystem,
    onSelect: (Place) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    listMaxHeight: Dp = 260.dp,
    /** How far off [reference] may be when it is a rough position of the user (distances and order are approximate). */
    referenceUncertaintyMeters: Double? = null,
) {
    val unnamed = stringResource(R.string.place_unnamed)
    // Category results are measured from where they were looked for, not from wherever the map has moved since.
    val anchor = results.anchor
    val from = anchor?.point ?: reference
    val uncertainty = if (anchor != null) anchor.uncertaintyMeters else referenceUncertaintyMeters
    Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 8.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 8.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val title = results.category?.let { categoryLabel(it) } ?: results.query.orEmpty()
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.map_results_title, title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (anchor != null) {
                        val radius = formatDistance(anchor.radiusMeters, units)
                        Text(
                            stringResource(
                                if (anchor.kind == NearbyAnchorKind.MY_LOCATION) R.string.map_nearby_from_me else R.string.map_nearby_from_map_center,
                                radius,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (!results.loading && results.error == null) {
                        Text(stringResource(R.string.map_results_count, results.places.size), style = MaterialTheme.typography.bodySmall)
                    }
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.map_results_hide)) }
            }
            when {
                results.loading -> LoadingRow(stringResource(R.string.search_loading))
                results.error != null -> ErrorBlock(results.error, onRetry = if (results.category != null) onRetry else null)
                else -> {
                    if (results.origin == DataOrigin.CACHED) {
                        Text(stringResource(R.string.search_from_cache), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    RoughLocationNote(uncertainty, units)
                    if (anchor != null && results.places.isEmpty()) {
                        Text(
                            stringResource(R.string.map_nearby_empty, formatDistance(anchor.radiusMeters, units)),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    LazyColumn(Modifier.heightIn(max = listMaxHeight)) {
                        itemsIndexed(results.places, key = { index, place -> "$index-${place.id}" }) { _, place ->
                            val distance = GeoMath.distanceMeters(from, place.location)
                            ResultRow(place, distance, units, unnamed, approximate = uncertainty != null) { onSelect(place) }
                            HorizontalDivider()
                        }
                    }
                    val fromOverpass = results.places.any { it.providerId == ProviderCatalog.OVERPASS.id }
                    Text(
                        stringResource(if (fromOverpass) R.string.overpass_attribution else R.string.search_attribution),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** One line saying that distances and the nearest-first order come from a rough position of the user. */
@Composable
fun RoughLocationNote(uncertaintyMeters: Double?, units: UnitSystem) {
    if (uncertaintyMeters == null) return
    Text(
        stringResource(R.string.results_rough_location, formatDistance(uncertaintyMeters, units)),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
fun ResultRow(
    place: Place,
    distanceMeters: Double?,
    units: UnitSystem,
    unnamed: String,
    approximate: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(place.category?.icon() ?: Icons.Filled.Place, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(place.title(unnamed), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val secondary = listOfNotNull(place.typeLabel, place.address?.shortLine()).joinToString(" · ")
            if (secondary.isNotEmpty()) {
                Text(secondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (distanceMeters != null) {
            Spacer(Modifier.width(8.dp))
            val distance = formatDistance(distanceMeters, units)
            Text(if (approximate) stringResource(R.string.distance_approximate, distance) else distance, style = MaterialTheme.typography.labelMedium)
        }
    }
}
