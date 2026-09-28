package com.alex.rusmap.core.data.signal

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.overpass.OverpassResponse
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.Tiles
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.StaticSignalProvider
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.WallClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import java.io.File
import java.io.IOException
import java.util.Locale

/** One Overpass server to ask, with its own rate limiter. */
class OverpassEndpoint(val interpreterBase: HttpUrl, val limiter: RateLimiter)

/**
 * Traffic lights (`highway=traffic_signals` nodes) from OpenStreetMap through the Overpass API, by fixed
 * [StaticSignalPolicy.TILE_ZOOM] tiles: the tiles of a street-level map that are not cached are asked for in one query
 * (their common box) and kept per tile — in memory and on disk for [TILE_TTL_MS], since traffic lights rarely move. The
 * answer is the lights of those whole tiles, a little beyond the map, so that a map moved a little already has them.
 * When the servers do not answer, older tiles are used (marked as cached); without any, the error is returned. Endpoints
 * are tried in order: a busy public server (HTTP 5xx, 429, a timeout) hands over to the next one.
 */
class OverpassStaticSignalProvider(
    /** The servers asked, in this order. */
    val endpoints: List<OverpassEndpoint>,
    private val http: HttpGateway,
    private val tiles: StaticSignalTileCache,
    private val wallClock: WallClock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : StaticSignalProvider {
    override val info: ProviderInfo = ProviderCatalog.OSM_TRAFFIC_SIGNALS

    private val lock = Mutex()
    private val memory = LinkedHashMap<String, CachedSignalTile>(64, 0.75f, true)

    init {
        require(endpoints.isNotEmpty()) { "at least one Overpass endpoint" }
    }

    override suspend fun signalsIn(area: BoundingBox): Outcome<List<StaticSignal>> = lock.withLock {
        val needed = Tiles.covering(area, StaticSignalPolicy.TILE_ZOOM)
        if (needed.size > StaticSignalPolicy.MAX_TILES) return Outcome.Failure(AppError.InvalidInput(AREA_TOO_LARGE))
        val now = wallClock.nowMillis()
        val known = needed.associateWith { tile -> cached(tile.key) }
        val missing = needed.filter { tile -> known[tile]?.let { now - it.fetchedAtMillis in 0..TILE_TTL_MS } != true }
        var origin = DataOrigin.LIVE
        val fresh = mutableMapOf<Tiles.Tile, List<StaticSignal>>()
        if (missing.isNotEmpty()) {
            when (val answer = fetch(union(missing))) {
                is Outcome.Success -> {
                    val byTile = answer.value.groupBy { Tiles.tileOf(it.location, StaticSignalPolicy.TILE_ZOOM) }
                    missing.forEach { tile ->
                        val signals = byTile[tile].orEmpty()
                        fresh[tile] = signals
                        remember(tile.key, CachedSignalTile(signals, now))
                    }
                    if (answer.origin == DataOrigin.CACHED) origin = DataOrigin.CACHED
                }
                is Outcome.Failure -> {
                    // Older tiles still say where the lights stand; with none at all, the error is the answer.
                    if (missing.any { known[it] == null }) return Outcome.Failure(answer.error)
                    origin = DataOrigin.CACHED
                }
            }
        }
        Outcome.Success(needed.flatMap { tile -> fresh[tile] ?: known[tile]?.signals.orEmpty() }, origin)
    }

    private suspend fun cached(key: String): CachedSignalTile? =
        memory[key] ?: withContext(io) { tiles.load(key) }?.also { memory[key] = it; trim() }

    private suspend fun remember(key: String, tile: CachedSignalTile) {
        memory[key] = tile
        trim()
        withContext(io) { tiles.save(key, tile) }
    }

    private fun trim() {
        while (memory.size > MEMORY_TILES) memory.remove(memory.keys.first())
    }

    private suspend fun fetch(box: BoundingBox): Outcome<List<StaticSignal>> {
        var last: AppError = AppError.Network
        for (endpoint in endpoints) {
            val url = endpoint.interpreterBase.newBuilder().addPathSegment("interpreter").addQueryParameter("data", query(box)).build()
            val answer = http.get(url, endpoint.limiter)
            if (answer is Outcome.Failure) {
                last = answer.error
                if (answer.error.isBusy()) continue else return answer
            }
            val response = (answer as Outcome.Success).value
            if (response.code !in 200..299) {
                last = if (response.code == 429 || response.code == 504) AppError.RateLimited(null) else AppError.Http(response.code)
                if (response.code == 429 || response.code >= 500) continue else return Outcome.Failure(last)
            }
            val signals = try {
                parse(response.body)
            } catch (_: SerializationException) {
                return Outcome.Failure(AppError.Parse)
            } catch (_: IllegalArgumentException) {
                return Outcome.Failure(AppError.Parse)
            }
            if (signals == null) {
                // Overpass reports its own timeouts in `remark`: the next server may manage.
                last = AppError.RateLimited(null)
                continue
            }
            return Outcome.Success(signals, response.origin)
        }
        return Outcome.Failure(last)
    }

    private fun AppError.isBusy() = this == AppError.Timeout || this == AppError.Network || this is AppError.RateLimited

    companion object {
        const val AREA_TOO_LARGE = "signals-area-too-large"

        /** Traffic lights rarely move: a tile is kept a week. */
        const val TILE_TTL_MS = 7 * 24 * 60 * 60 * 1000L
        private const val MEMORY_TILES = 64

        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        /** One query for all traffic lights in [box] (nodes only, with their position). */
        fun query(box: BoundingBox): String {
            val bbox = listOf(box.south, box.west, box.north, box.east).joinToString(",") { "%.5f".format(Locale.ROOT, it) }
            return "[out:json][timeout:25];node[\"highway\"=\"traffic_signals\"]($bbox);out skel qt;"
        }

        /** The common box of [tiles] (they are near each other: a few tiles of one map). */
        internal fun union(tiles: List<Tiles.Tile>): BoundingBox = tiles.map { it.bounds }.reduce { a, b ->
            BoundingBox(minOf(a.south, b.south), minOf(a.west, b.west), maxOf(a.north, b.north), maxOf(a.east, b.east))
        }

        /** Returns null when Overpass reports a runtime error or timeout in `remark`. */
        internal fun parse(body: String): List<StaticSignal>? {
            val response = json.decodeFromString<OverpassResponse>(body)
            if (response.remark?.contains("error", ignoreCase = true) == true || response.remark?.contains("timed out", ignoreCase = true) == true) {
                return null
            }
            return response.elements.mapNotNull { element ->
                val lat = element.lat ?: return@mapNotNull null
                val lon = element.lon ?: return@mapNotNull null
                if (element.type != "node" || !GeoPoint.isValid(lat, lon)) return@mapNotNull null
                StaticSignal("osm:N${element.id}", GeoPoint(lat, lon))
            }.distinctBy { it.id }
        }
    }
}

/** A tile of traffic lights as fetched. */
data class CachedSignalTile(val signals: List<StaticSignal>, val fetchedAtMillis: Long)

/** Where tiles of traffic lights are kept between runs. */
interface StaticSignalTileCache {
    fun load(key: String): CachedSignalTile?
    fun save(key: String, tile: CachedSignalTile)
}

/** Nothing kept between runs (tests, or no storage). */
object NoSignalTileCache : StaticSignalTileCache {
    override fun load(key: String): CachedSignalTile? = null
    override fun save(key: String, tile: CachedSignalTile) = Unit
}

/**
 * One small JSON file per tile in [dir] (public OpenStreetMap positions, no personal data); the oldest files beyond
 * [maxFiles] are removed.
 */
class FileSignalTileCache(private val dir: File, private val maxFiles: Int = 500) : StaticSignalTileCache {
    @Serializable
    private data class Stored(val fetchedAt: Long, val ids: List<String>, val lats: List<Double>, val lons: List<Double>)

    private val json = Json { ignoreUnknownKeys = true }

    private fun file(key: String) = File(dir, key.replace('/', '_') + ".json")

    override fun load(key: String): CachedSignalTile? = try {
        file(key).takeIf { it.isFile }?.readText()?.let { text ->
            val stored = json.decodeFromString<Stored>(text)
            require(stored.ids.size == stored.lats.size && stored.ids.size == stored.lons.size) { "damaged tile" }
            CachedSignalTile(
                stored.ids.indices.filter { GeoPoint.isValid(stored.lats[it], stored.lons[it]) }
                    .map { StaticSignal(stored.ids[it], GeoPoint(stored.lats[it], stored.lons[it])) },
                stored.fetchedAt,
            )
        }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    override fun save(key: String, tile: CachedSignalTile) {
        try {
            dir.mkdirs()
            val stored = Stored(tile.fetchedAtMillis, tile.signals.map { it.id }, tile.signals.map { it.location.latitude }, tile.signals.map { it.location.longitude })
            val target = file(key)
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(json.encodeToString(Stored.serializer(), stored))
            if (!tmp.renameTo(target)) tmp.delete()
            val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            if (files.size > maxFiles) files.sortedBy { it.lastModified() }.take(files.size - maxFiles).forEach { it.delete() }
        } catch (_: IOException) {
            // Kept in memory for this run.
        }
    }
}

/** No traffic-light positions (tests, or the layer switched off). */
object NoStaticSignals : StaticSignalProvider {
    override val info: ProviderInfo = ProviderCatalog.OSM_TRAFFIC_SIGNALS
    override suspend fun signalsIn(area: BoundingBox): Outcome<List<StaticSignal>> = Outcome.Success(emptyList())
}
