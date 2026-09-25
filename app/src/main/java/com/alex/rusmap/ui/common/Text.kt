package com.alex.rusmap.ui.common

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.format.DistanceFormatter
import com.alex.rusmap.core.domain.format.DurationFormatter
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val RUSSIAN: Locale = Locale.forLanguageTag("ru-RU")

/** User-facing Russian text for a structured error. */
@Composable
fun errorText(error: AppError): String = errorMessage(LocalResources.current, error)

fun errorMessage(context: Resources, error: AppError): String = when (error) {
    AppError.Network -> context.getString(R.string.error_network)
    AppError.Timeout -> context.getString(R.string.error_timeout)
    is AppError.RateLimited -> error.retryAfterSeconds?.let { context.getString(R.string.error_rate_limited_seconds, it.toInt()) }
        ?: context.getString(R.string.error_rate_limited)
    is AppError.Http -> context.getString(if (error.code >= 500) R.string.error_http_server else R.string.error_http, error.code)
    AppError.NoRoute -> context.getString(R.string.error_no_route)
    AppError.PointNotRoutable -> context.getString(R.string.error_point_not_routable)
    is AppError.InvalidInput -> when (error.reason) {
        "query-too-short" -> context.getString(R.string.error_query_too_short)
        "area-too-large" -> context.getString(R.string.map_zoom_in_for_nearby)
        else -> if (error.reason.firstOrNull()?.let { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC } == true) {
            // Domain validation messages are already Russian (e.g. «Точки маршрута совпадают»).
            error.reason
        } else {
            context.getString(R.string.error_invalid_input)
        }
    }
    is AppError.ProviderRequired -> context.getString(R.string.error_provider_required)
    AppError.Parse -> context.getString(R.string.error_parse)
    is AppError.Unexpected -> context.getString(R.string.error_unexpected)
}

fun formatDistance(meters: Double, units: UnitSystem): String = DistanceFormatter.format(meters, units)

fun formatDuration(seconds: Double): String = DurationFormatter.format(seconds)

private val clockFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", RUSSIAN)
private val dateTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", RUSSIAN)

fun formatClock(instant: Instant): String = clockFormat.format(instant.atZone(ZoneId.systemDefault()))

fun formatDateTime(epochMillis: Long): String = dateTimeFormat.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

@Composable
fun categoryLabel(category: PoiCategory): String = stringResource(categoryLabelRes(category))

fun categoryLabelRes(category: PoiCategory): Int = when (category) {
    PoiCategory.FOOD -> R.string.category_food
    PoiCategory.CAFE -> R.string.category_cafe
    PoiCategory.HOSPITAL -> R.string.category_hospital
    PoiCategory.PHARMACY -> R.string.category_pharmacy
    PoiCategory.FUEL -> R.string.category_fuel
    PoiCategory.PARKING -> R.string.category_parking
    PoiCategory.TRANSIT -> R.string.category_transit
    PoiCategory.SHOPPING -> R.string.category_shopping
    PoiCategory.ACCOMMODATION -> R.string.category_accommodation
    PoiCategory.ATTRACTION -> R.string.category_attraction
}

fun shortcutLabelRes(kind: ShortcutKind): Int = when (kind) {
    ShortcutKind.HOME -> R.string.shortcut_home
    ShortcutKind.WORK -> R.string.shortcut_work
}

fun modeLabelRes(mode: TravelMode): Int = when (mode) {
    TravelMode.CAR -> R.string.route_mode_car
    TravelMode.WALK -> R.string.route_mode_walk
    TravelMode.BIKE -> R.string.route_mode_bike
    TravelMode.TRANSIT -> R.string.route_mode_transit
}

@Composable
fun modeLabel(mode: TravelMode): String = stringResource(modeLabelRes(mode))

fun colorLabelRes(color: GroupColor): Int = when (color) {
    GroupColor.RED -> R.string.color_red
    GroupColor.ORANGE -> R.string.color_orange
    GroupColor.AMBER -> R.string.color_amber
    GroupColor.GREEN -> R.string.color_green
    GroupColor.TEAL -> R.string.color_teal
    GroupColor.BLUE -> R.string.color_blue
    GroupColor.INDIGO -> R.string.color_indigo
    GroupColor.PURPLE -> R.string.color_purple
    GroupColor.PINK -> R.string.color_pink
    GroupColor.GREY -> R.string.color_grey
}

fun iconLabelRes(icon: GroupIcon): Int = when (icon) {
    GroupIcon.STAR -> R.string.icon_star
    GroupIcon.HEART -> R.string.icon_heart
    GroupIcon.FLAG -> R.string.icon_flag
    GroupIcon.FOOD -> R.string.icon_food
    GroupIcon.CAFE -> R.string.icon_cafe
    GroupIcon.SHOP -> R.string.icon_shop
    GroupIcon.TRAVEL -> R.string.icon_travel
    GroupIcon.WORK -> R.string.icon_work
    GroupIcon.HOME -> R.string.icon_home
    GroupIcon.PIN -> R.string.icon_pin
}
