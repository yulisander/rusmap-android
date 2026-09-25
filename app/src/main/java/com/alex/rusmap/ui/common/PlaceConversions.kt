package com.alex.rusmap.ui.common

import com.alex.rusmap.core.domain.model.Address
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.Waypoint

/** Conversions between saved items and displayable places (all offline, no provider calls). */
fun FavoritePlace.toPlace(): Place = Place(
    id = sourceId ?: "fav:$id",
    names = PlaceNames(local = title),
    location = location,
    typeLabel = typeLabel,
    address = address?.let { Address(formatted = it) },
)

fun PlaceSnapshot.toPlace(): Place = Place(
    id = placeId ?: "snapshot:${location.latitude},${location.longitude}",
    names = PlaceNames(local = title),
    location = location,
    address = address?.let { Address(formatted = it) },
)

fun Shortcut.toPlace(label: String): Place = Place(
    id = "shortcut:${kind.key}",
    names = PlaceNames(local = title.ifBlank { label }),
    location = location,
    address = address?.let { Address(formatted = it) },
)

fun Place.toSnapshot(fallbackTitle: String): PlaceSnapshot =
    PlaceSnapshot(id.takeIf { it.startsWith("osm:") }, title(fallbackTitle), location, address?.shortLine())

fun Place.toWaypoint(fallbackTitle: String): Waypoint = Waypoint(location, title(fallbackTitle), id)
