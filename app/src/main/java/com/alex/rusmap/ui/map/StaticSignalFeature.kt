package com.alex.rusmap.ui.map

import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind

/**
 * A tap on an OpenStreetMap light on the map: its kind, and either its OpenStreetMap node ([osmNodeId], one light) or how
 * many lights the symbol stands for ([count] > 1: lights of one junction drawn as one until the map is zoomed in).
 */
data class StaticSignalTap(val kind: StaticSignalKind, val osmNodeId: Long?, val count: Int, val location: GeoPoint)

/** The ids of OpenStreetMap light features on the map, and what a tap on one of them found. */
object StaticSignalFeature {
    private const val PREFIX = "osm-light:"
    private const val CLUSTER = "-cluster"

    /** `osm-light:vehicle:osm:N123` — the kind and the light's own id (`osm:N<node>`). */
    fun idOf(signal: StaticSignal): String = "$PREFIX${signal.kind.name.lowercase()}:${signal.id}"

    /** `osm-light:vehicle-cluster:3` — a symbol standing for [count] lights of [kind]. */
    fun clusterIdOf(kind: StaticSignalKind, count: Int): String = "$PREFIX${kind.name.lowercase()}$CLUSTER:$count"

    /** What [featureId] (from [idOf] or [clusterIdOf]) found at [at]; null for any other feature. */
    fun parse(featureId: String?, at: GeoPoint): StaticSignalTap? {
        if (featureId == null || !featureId.startsWith(PREFIX)) return null
        val rest = featureId.removePrefix(PREFIX)
        val kindName = rest.substringBefore(':')
        val value = rest.substringAfter(':', missingDelimiterValue = "")
        return if (kindName.endsWith(CLUSTER)) {
            val kind = kindOf(kindName.removeSuffix(CLUSTER)) ?: return null
            val count = value.toIntOrNull()?.takeIf { it > 0 } ?: return null
            StaticSignalTap(kind, null, count, at)
        } else {
            val kind = kindOf(kindName) ?: return null
            // `osm:N123`: an OpenStreetMap node.
            val node = value.takeIf { it.startsWith("osm:N") }?.removePrefix("osm:N")?.toLongOrNull()
            StaticSignalTap(kind, node, 1, at)
        }
    }

    private fun kindOf(name: String): StaticSignalKind? = StaticSignalKind.entries.firstOrNull { it.name.lowercase() == name }

    /** The OpenStreetMap page of a node: where anyone can check (and fix) what is mapped. */
    fun osmUrl(nodeId: Long): String = "https://www.openstreetmap.org/node/$nodeId"
}
