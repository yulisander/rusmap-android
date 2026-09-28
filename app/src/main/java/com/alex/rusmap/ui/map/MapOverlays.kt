package com.alex.rusmap.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import com.alex.rusmap.core.data.style.StyleFacts
import com.alex.rusmap.core.data.style.StyleInspector
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.CongestionLevel
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.TrafficSegment
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.signal.ZoomThreshold
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

enum class WaypointKind { ORIGIN, VIA, DESTINATION }

/** Route data drawn on the map (planner result or navigation preview). */
data class RouteOverlay(
    val selected: List<GeoPoint> = emptyList(),
    val alternatives: List<List<GeoPoint>> = emptyList(),
    val waypoints: List<Pair<GeoPoint, WaypointKind>> = emptyList(),
    val traffic: List<TrafficSegment> = emptyList(),
)

/** Theme colours used for app overlays (ARGB ints). */
data class OverlayColors(
    val route: Int,
    val routeCasing: Int,
    val alternative: Int,
    val pin: Int,
    val selectedPin: Int,
    val measure: Int,
    val simulated: Int,
    val building: Int,
    /** Outline and (faint) fill of the circle a category search looks in. */
    val searchArea: Int = route,
)

/** The circle a category search looks in (shown only while its results are open). */
data class SearchAreaOverlay(val center: GeoPoint, val radiusMeters: Double)

/** Everything the map draws on top of the basemap. */
data class MapRenderModel(
    val results: List<GeoPoint> = emptyList(),
    val selected: GeoPoint? = null,
    val favorites: List<FavoriteMarker> = emptyList(),
    val route: RouteOverlay = RouteOverlay(),
    val measure: List<GeoPoint> = emptyList(),
    val simulated: GeoPoint? = null,
    val buildings3d: Boolean = true,
    val searchArea: SearchAreaOverlay? = null,
    /** Traffic lights from OpenStreetMap: a neutral traffic-light symbol, no colour or time. */
    val staticSignals: List<StaticSignal> = emptyList(),
)

/**
 * App-owned sources/layers. They are (re)installed after every style load, on top of the basemap,
 * and updated through GeoJSON sources.
 */
internal object MapOverlays {
    const val SRC_ROUTE_ALT = "rusmap-route-alt"
    const val SRC_ROUTE = "rusmap-route"
    const val SRC_TRAFFIC = "rusmap-traffic"
    const val SRC_MEASURE = "rusmap-measure"
    const val SRC_FAVORITES = "rusmap-favorites"
    const val SRC_WAYPOINTS = "rusmap-waypoints"
    const val SRC_RESULTS = "rusmap-results"
    const val SRC_SELECTED = "rusmap-selected"
    const val SRC_SIMULATED = "rusmap-simulated"
    const val SRC_SEARCH_AREA = "rusmap-search-area"
    const val SRC_STATIC_SIGNALS = "rusmap-static-signals"
    const val LAYER_STATIC_SIGNALS = "rusmap-static-signals-layer"
    private const val IMG_STATIC_SIGNAL = "rusmap-static-signal"

    const val LAYER_FAVORITES = "rusmap-favorites-layer"
    const val LAYER_RESULTS = "rusmap-results-layer"
    const val LAYER_BUILDINGS_3D = "rusmap-buildings-3d"
    private const val IMG_PIN = "rusmap-pin"
    private const val IMG_PIN_SELECTED = "rusmap-pin-selected"
    const val PROP_ID = "fid"

    private val empty: FeatureCollection get() = FeatureCollection.fromFeatures(emptyList())

    fun install(context: Context, style: Style, facts: StyleFacts?, colors: OverlayColors) {
        style.addImage(IMG_PIN, pinBitmap(context, colors.pin, 28f))
        style.addImage(IMG_PIN_SELECTED, pinBitmap(context, colors.selectedPin, 36f))
        listOf(
            SRC_ROUTE_ALT, SRC_ROUTE, SRC_TRAFFIC, SRC_MEASURE, SRC_FAVORITES, SRC_WAYPOINTS, SRC_RESULTS, SRC_SELECTED, SRC_SIMULATED,
            SRC_SEARCH_AREA,
        ).forEach { id -> if (style.getSource(id) == null) style.addSource(GeoJsonSource(id, empty)) }
        // The lights of one intersection merge into one symbol until the zoom is close enough to tell them apart.
        if (style.getSource(SRC_STATIC_SIGNALS) == null) {
            val clustered = GeoJsonOptions().withCluster(true)
                .withClusterRadius(STATIC_SIGNAL_CLUSTER_RADIUS)
                .withClusterMaxZoom(STATIC_SIGNAL_CLUSTER_MAX_ZOOM)
            style.addSource(GeoJsonSource(SRC_STATIC_SIGNALS, empty, clustered))
        }
        style.addImage(IMG_STATIC_SIGNAL, staticSignalBitmap(context))

        // The searched circle lies under the map's labels (and everything of ours): a faint tint and a dashed edge.
        val searchFill = FillLayer("rusmap-search-area-fill", SRC_SEARCH_AREA).withProperties(
            PropertyFactory.fillColor(colors.searchArea),
            PropertyFactory.fillOpacity(0.07f),
        )
        val searchEdge = LineLayer("rusmap-search-area-edge", SRC_SEARCH_AREA).withProperties(
            PropertyFactory.lineColor(colors.searchArea),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineOpacity(0.75f),
            PropertyFactory.lineDasharray(arrayOf(3f, 2f)),
        )
        // OpenStreetMap traffic lights: always drawn (one symbol per intersection, see the clustering above), over every
        // road, bridge and building of the base map but under its labels, which they neither move nor cover, and under
        // everything else the app draws.
        val staticSignals = SymbolLayer(LAYER_STATIC_SIGNALS, SRC_STATIC_SIGNALS).withProperties(
            PropertyFactory.iconImage(IMG_STATIC_SIGNAL),
            PropertyFactory.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(15, 0.8f), Expression.stop(17, 1.0f), Expression.stop(19, 1.2f))),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
        staticSignals.minZoom = (StaticSignalPolicy.MIN_ZOOM - ZoomThreshold.TOLERANCE).toFloat()
        val firstLabels = facts?.firstSymbolLayerId?.takeIf { style.getLayer(it) != null }
        listOf(searchFill, searchEdge).forEach { layer ->
            if (style.getLayer(layer.id) == null) {
                if (firstLabels != null) style.addLayerBelow(layer, firstLabels) else style.addLayer(layer)
            }
        }
        if (style.getLayer(LAYER_STATIC_SIGNALS) == null) {
            val ground = StyleInspector.groundTop(style.layers.map { it.id to if (it is SymbolLayer) "symbol" else "other" })
            if (ground != null) style.addLayerAbove(staticSignals, ground) else style.addLayer(staticSignals)
        }

        if (facts != null && !facts.hasExtrusionLayer && facts.openMapTilesSourceId != null) {
            val buildings = FillExtrusionLayer(LAYER_BUILDINGS_3D, facts.openMapTilesSourceId)
                .withSourceLayer("building")
                .withProperties(
                    PropertyFactory.fillExtrusionColor(colors.building),
                    PropertyFactory.fillExtrusionHeight(Expression.coalesce(Expression.get("render_height"), Expression.literal(0))),
                    PropertyFactory.fillExtrusionBase(Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0))),
                    PropertyFactory.fillExtrusionOpacity(0.65f),
                )
            buildings.minZoom = 14f
            val below = facts.firstSymbolLayerId
            if (below != null && style.getLayer(below) != null) style.addLayerBelow(buildings, below) else style.addLayer(buildings)
        }

        addLayer(style, LineLayer("rusmap-route-alt-layer", SRC_ROUTE_ALT).withProperties(
            PropertyFactory.lineColor(colors.alternative),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineOpacity(0.8f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ))
        addLayer(style, LineLayer("rusmap-route-casing-layer", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor(colors.routeCasing),
            PropertyFactory.lineWidth(9f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ))
        addLayer(style, LineLayer("rusmap-route-layer", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor(colors.route),
            PropertyFactory.lineWidth(6f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ))
        addLayer(style, LineLayer("rusmap-traffic-layer", SRC_TRAFFIC).withProperties(
            PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.lineWidth(6f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        ))
        addLayer(style, LineLayer("rusmap-measure-line", SRC_MEASURE).withProperties(
            PropertyFactory.lineColor(colors.measure),
            PropertyFactory.lineWidth(3f),
            PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))))
        addLayer(style, CircleLayer("rusmap-measure-points", SRC_MEASURE).withProperties(
            PropertyFactory.circleColor(colors.measure),
            PropertyFactory.circleRadius(5f),
            PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
            PropertyFactory.circleStrokeWidth(2f),
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))))
        addLayer(style, CircleLayer(LAYER_FAVORITES, SRC_FAVORITES).withProperties(
            PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
            PropertyFactory.circleStrokeWidth(2f),
        ))
        addLayer(style, CircleLayer("rusmap-waypoints-layer", SRC_WAYPOINTS).withProperties(
            PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
            PropertyFactory.circleStrokeWidth(3f),
        ))
        addLayer(style, SymbolLayer(LAYER_RESULTS, SRC_RESULTS).withProperties(
            PropertyFactory.iconImage(IMG_PIN),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ))
        addLayer(style, SymbolLayer("rusmap-selected-layer", SRC_SELECTED).withProperties(
            PropertyFactory.iconImage(IMG_PIN_SELECTED),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ))
        addLayer(style, CircleLayer("rusmap-simulated-layer", SRC_SIMULATED).withProperties(
            PropertyFactory.circleColor(colors.simulated),
            PropertyFactory.circleRadius(9f),
            PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
            PropertyFactory.circleStrokeWidth(3f),
        ))
    }

    private fun addLayer(style: Style, layer: Layer) {
        if (style.getLayer(layer.id) == null) style.addLayer(layer)
    }

    fun setResults(style: Style, points: List<GeoPoint>) = set(style, SRC_RESULTS, points.mapIndexed { index, p ->
        point(p).also { it.addStringProperty(PROP_ID, MapViewModel.FEATURE_RESULT + index) }
    })

    fun setSelected(style: Style, point: GeoPoint?) = set(style, SRC_SELECTED, listOfNotNull(point?.let(::point)))

    fun setFavorites(style: Style, markers: List<FavoriteMarker>) = set(style, SRC_FAVORITES, markers.map { m ->
        point(m.point).also {
            it.addStringProperty(PROP_ID, MapViewModel.FEATURE_FAVORITE + m.id)
            it.addStringProperty("color", cssColor(m.colorArgb))
        }
    })

    fun setRoute(style: Style, route: RouteOverlay) {
        set(style, SRC_ROUTE, listOfNotNull(route.selected.takeIf { it.size >= 2 }?.let(::line)))
        set(style, SRC_ROUTE_ALT, route.alternatives.filter { it.size >= 2 }.map(::line))
        set(style, SRC_TRAFFIC, route.traffic.filter { it.geometry.size >= 2 }.map { segment ->
            line(segment.geometry).also { it.addStringProperty("color", trafficColor(segment.level)) }
        })
        set(style, SRC_WAYPOINTS, route.waypoints.map { (p, kind) ->
            point(p).also {
                it.addStringProperty(
                    "color",
                    when (kind) {
                        WaypointKind.ORIGIN -> "#2E7D32"
                        WaypointKind.VIA -> "#EF6C00"
                        WaypointKind.DESTINATION -> "#C62828"
                    },
                )
            }
        })
    }

    fun setMeasure(style: Style, points: List<GeoPoint>) =
        set(style, SRC_MEASURE, points.map(::point) + listOfNotNull(points.takeIf { it.size >= 2 }?.let(::line)))

    fun setSimulated(style: Style, point: GeoPoint?) = set(style, SRC_SIMULATED, listOfNotNull(point?.let(::point)))

    fun setStaticSignals(style: Style, signals: List<StaticSignal>) = set(style, SRC_STATIC_SIGNALS, signals.map { point(it.location) })

    fun setSearchArea(style: Style, area: SearchAreaOverlay?) = set(style, SRC_SEARCH_AREA, listOfNotNull(area?.let {
        val ring = GeoMath.circle(it.center, it.radiusMeters).let { points -> points + points.first() }
        Feature.fromGeometry(Polygon.fromLngLats(listOf(ring.map { p -> Point.fromLngLat(p.longitude, p.latitude) })))
    }))

    /** Shows/hides our own and the style's building extrusions. */
    fun setBuildings3d(style: Style, visible: Boolean) {
        val visibility = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
        style.layers.filterIsInstance<FillExtrusionLayer>().forEach { it.setProperties(visibility) }
    }

    private fun set(style: Style, sourceId: String, features: List<Feature>) {
        style.getSourceAs<GeoJsonSource>(sourceId)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun point(p: GeoPoint): Feature = Feature.fromGeometry(Point.fromLngLat(p.longitude, p.latitude))

    private fun line(points: List<GeoPoint>): Feature =
        Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.longitude, it.latitude) }))

    private fun cssColor(argb: Long): String = "#%06X".format(argb and 0xFFFFFF)

    private fun trafficColor(level: CongestionLevel): String = when (level) {
        CongestionLevel.FREE -> "#2E7D32"
        CongestionLevel.MODERATE -> "#F9A825"
        CongestionLevel.HEAVY -> "#C62828"
        CongestionLevel.BLOCKED -> "#4A148C"
    }

    /**
     * The OpenStreetMap traffic-light symbol drawn in code: a dark housing with a white edge and three unlit grey lamps —
     * recognisably a traffic light, with no colour that could pass for a live signal.
     */
    internal fun staticSignalBitmap(context: Context): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (13 * density).toInt()
        val height = (27 * density).toInt()
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        val edge = 1.5f * density
        val body = android.graphics.RectF(edge, edge, width - edge, height - edge)
        val radius = 4f * density
        canvas.drawRoundRect(body, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STATIC_SIGNAL_BODY })
        canvas.drawRoundRect(body, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = edge
        })
        val lamp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STATIC_SIGNAL_LAMP }
        listOf(0.26f, 0.5f, 0.74f).forEach { f -> canvas.drawCircle(width / 2f, height * f, 2.6f * density, lamp) }
        return bitmap
    }

    /** Housing and unlit lamps of the static symbol (also used by the legend). */
    const val STATIC_SIGNAL_BODY = 0xFF263238.toInt()
    const val STATIC_SIGNAL_LAMP = 0xFF90A4AE.toInt()

    /** Lights closer than this on screen (pixels of a 512-pixel tile, about dp; about the symbol's size) share one symbol ... */
    private const val STATIC_SIGNAL_CLUSTER_RADIUS = 18

    /** ... up to this zoom; closer, every light has its own. */
    private const val STATIC_SIGNAL_CLUSTER_MAX_ZOOM = 18

    /** A simple original map pin (circle + point) drawn in code; no third-party marker assets. */
    private fun pinBitmap(context: Context, color: Int, sizeDp: Float): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (sizeDp * density).toInt()
        val height = (sizeDp * 1.35f * density).toInt()
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        val radius = width / 2f - 2 * density
        val cx = width / 2f
        val cy = radius + 2 * density
        val path = Path().apply {
            addCircle(cx, cy, radius, Path.Direction.CW)
            moveTo(cx - radius * 0.62f, cy + radius * 0.78f)
            lineTo(cx, height - density)
            lineTo(cx + radius * 0.62f, cy + radius * 0.78f)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
        canvas.drawCircle(cx, cy, radius * 0.38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt() })
        return bitmap
    }
}
