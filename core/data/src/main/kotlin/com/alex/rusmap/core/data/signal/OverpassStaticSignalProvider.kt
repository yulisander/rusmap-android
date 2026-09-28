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
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.ServerAttempt
import com.alex.rusmap.core.domain.provider.ServerResult
import com.alex.rusmap.core.domain.provider.StaticSignalProvider
import com.alex.rusmap.core.domain.provider.StaticSignalReport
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.util.Locale

/** One Overpass server to ask, with its own rate limiter. */
class OverpassEndpoint(val interpreterBase: HttpUrl, val limiter: RateLimiter)

/**
 * Traffic lights from OpenStreetMap through the Overpass API — vehicle lights (`highway=traffic_signals`) and signalised
 * pedestrian crossings (`crossing=traffic_signals`, `crossing:signals=yes`), told apart by [StaticSignalKind] — by fixed
 * [StaticSignalPolicy.TILE_ZOOM] tiles: the tiles of a close map that are not cached are asked for in one query (their
 * common box) and kept per tile — in memory and on disk for [TILE_TTL_MS], since traffic lights rarely move. The answer
 * is the lights of those whole tiles, a little beyond the map, so that a map moved a little already has them. When the
 * servers do not answer, older tiles are used (marked as cached); without any, the error is returned. Endpoints are tried
 * in order: a busy public server (HTTP 5xx, 429, a timeout) hands over to the next one. Every request leaves a
 * [lastReport] (servers asked, their answers, tiles from the cache) for the settings page.
 */
class OverpassStaticSignalProvider(
    /** The servers asked, in this order. */
    val endpoints: List<OverpassEndpoint>,
    private val http: HttpGateway,
    private val tiles: StaticSignalTileCache,
    private val wallClock: WallClock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Monotonic nanoseconds, for how long each server took (diagnostics only). */
    private val nanoTime: () -> Long = System::nanoTime,
) : StaticSignalProvider {
    override val info: ProviderInfo = ProviderCatalog.OSM_TRAFFIC_SIGNALS

    private val lock = Mutex()
    private val memory = LinkedHashMap<String, CachedSignalTile>(64, 0.75f, true)

    @Volatile
    override var lastReport: StaticSignalReport? = null
        private set

    init {
        require(endpoints.isNotEmpty()) { "at least one Overpass endpoint" }
    }

    override suspend fun signalsIn(area: BoundingBox): Outcome<List<StaticSignal>> = lock.withLock {
        val needed = Tiles.covering(area, StaticSignalPolicy.TILE_ZOOM)
        val now = wallClock.nowMillis()
        if (needed.size > StaticSignalPolicy.MAX_TILES) {
            val error = AppError.InvalidInput(AREA_TOO_LARGE)
            lastReport = StaticSignalReport(now, needed.size, 0, emptyList(), null, null, error)
            return Outcome.Failure(error)
        }
        val known = needed.associateWith { tile -> cached(tile.key) }
        val missing = needed.filter { tile -> known[tile]?.let { now - it.fetchedAtMillis in 0..TILE_TTL_MS } != true }
        var origin = DataOrigin.LIVE
        val fresh = mutableMapOf<Tiles.Tile, List<StaticSignal>>()
        val attempts = mutableListOf<ServerAttempt>()
        if (missing.isNotEmpty()) {
            when (val answer = fetch(union(missing), attempts)) {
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
                    if (missing.any { known[it] == null }) {
                        lastReport = StaticSignalReport(now, needed.size, needed.size - missing.size, attempts, null, null, answer.error)
                        return Outcome.Failure(answer.error)
                    }
                    origin = DataOrigin.CACHED
                }
            }
        }
        val all = needed.flatMap { tile -> fresh[tile] ?: known[tile]?.signals.orEmpty() }
        lastReport = StaticSignalReport(now, needed.size, needed.size - missing.size, attempts, all.size, origin, null)
        Outcome.Success(all, origin)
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

    private suspend fun fetch(box: BoundingBox, attempts: MutableList<ServerAttempt>): Outcome<List<StaticSignal>> {
        var last: AppError = AppError.Network
        for (endpoint in endpoints) {
            val url = endpoint.interpreterBase.newBuilder().addPathSegment("interpreter").addQueryParameter("data", query(box)).build()
            val started = nanoTime()
            fun attempt(result: ServerResult) {
                attempts += ServerAttempt(url.host, result, (nanoTime() - started) / 1_000_000)
            }
            val answer = http.get(url, endpoint.limiter)
            if (answer is Outcome.Failure) {
                last = answer.error
                attempt(
                    when (val error = answer.error) {
                        AppError.Timeout -> ServerResult.Timeout
                        is AppError.RateLimited -> ServerResult.Waiting(error.retryAfterSeconds)
                        else -> ServerResult.Unreachable
                    },
                )
                if (answer.error.isBusy()) continue else return answer
            }
            val response = (answer as Outcome.Success).value
            if (response.code !in 200..299) {
                val busy = response.code == 429 || response.code == 504 || isBusyPage(response.body)
                last = if (busy) AppError.RateLimited(null) else AppError.Http(response.code)
                attempt(if (busy) ServerResult.Busy else ServerResult.HttpError(response.code))
                if (busy) endpoint.limiter.coolDown(BUSY_COOL_DOWN_MS)
                if (busy || response.code >= 500) continue else return Outcome.Failure(last)
            }
            var readable = true
            val signals = try {
                parse(response.body)
            } catch (_: SerializationException) {
                null.also { readable = false }
            } catch (_: IllegalArgumentException) {
                null.also { readable = false }
            }
            if (signals != null) {
                attempt(ServerResult.Answered(signals.size))
                return Outcome.Success(signals, response.origin)
            }
            last = if (readable) {
                // Overpass reports its own timeouts in `remark`: the next server may manage.
                attempt(ServerResult.Busy)
                endpoint.limiter.coolDown(BUSY_COOL_DOWN_MS)
                AppError.RateLimited(null)
            } else {
                unreadableAnswer(response.body, endpoint, ::attempt)
            }
        }
        return Outcome.Failure(last)
    }

    private fun AppError.isBusy() = this == AppError.Timeout || this == AppError.Network || this is AppError.RateLimited

    /**
     * An answer that is not Overpass JSON: the overload page of a busy Overpass server (it comes as HTML, sometimes with
     * HTTP 200) — the next server may manage, and this one rests — or something else entirely (a wrong address).
     */
    private suspend fun unreadableAnswer(body: String, endpoint: OverpassEndpoint, attempt: (ServerResult) -> Unit): AppError =
        if (isBusyPage(body)) {
            attempt(ServerResult.Busy)
            endpoint.limiter.coolDown(BUSY_COOL_DOWN_MS)
            AppError.RateLimited(null)
        } else {
            attempt(ServerResult.NotOverpass)
            AppError.Parse
        }

    companion object {
        const val AREA_TOO_LARGE = "signals-area-too-large"

        /** Traffic lights rarely move: a tile is kept a week. */
        const val TILE_TTL_MS = 7 * 24 * 60 * 60 * 1000L

        /** A server that said it was overloaded is not asked again for this long (the next one is, at once). */
        const val BUSY_COOL_DOWN_MS = 30_000L

        /** Overpass's own overload and timeout pages («The server is probably too busy», «runtime error: … timeout»). */
        internal fun isBusyPage(body: String): Boolean {
            val head = body.take(4_000)
            return head.contains("too busy", ignoreCase = true) ||
                (head.contains("runtime error", ignoreCase = true) && head.contains("timeout", ignoreCase = true)) ||
                head.contains("rate_limited", ignoreCase = true)
        }
        private const val MEMORY_TILES = 64

        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        /**
         * One query for the traffic lights in [box]: vehicle lights and signalised crossings, nodes with their position
         * and tags (the tags say which of the two a node is).
         */
        fun query(box: BoundingBox): String {
            val bbox = listOf(box.south, box.west, box.north, box.east).joinToString(",") { "%.5f".format(Locale.ROOT, it) }
            return "[out:json][timeout:25];(" +
                "node[\"highway\"=\"traffic_signals\"]($bbox);" +
                "node[\"crossing\"=\"traffic_signals\"]($bbox);" +
                "node[\"crossing:signals\"=\"yes\"]($bbox);" +
                ");out body qt;"
        }

        /**
         * The server part of a configured Overpass address: `…/api/interpreter` (the address of the query itself, as some
         * services publish it) is the same server as `…/api/`, to which `interpreter` is added for each query.
         */
        fun interpreterBase(url: HttpUrl): HttpUrl {
            val segments = url.pathSegments.filter { it.isNotEmpty() }
            if (segments.lastOrNull() != "interpreter") return url
            val base = url.newBuilder().encodedPath("/")
            segments.dropLast(1).forEach { base.addPathSegment(it) }
            return base.addPathSegment("").build()
        }

        /** [interpreterBase] of a written address; null when it is not an address. */
        fun interpreterBase(url: String): HttpUrl? = url.toHttpUrlOrNull()?.let(::interpreterBase)

        /** The common box of [tiles] (they are near each other: a few tiles of one map). */
        internal fun union(tiles: List<Tiles.Tile>): BoundingBox = tiles.map { it.bounds }.reduce { a, b ->
            BoundingBox(minOf(a.south, b.south), minOf(a.west, b.west), maxOf(a.north, b.north), maxOf(a.east, b.east))
        }

        /** What a node's tags say it is; null for a node that is neither (never guessed). */
        internal fun kindOf(tags: Map<String, String>): StaticSignalKind? = when {
            tags["highway"] == "traffic_signals" -> StaticSignalKind.VEHICLE
            tags["crossing"] == "traffic_signals" || tags["crossing:signals"] == "yes" -> StaticSignalKind.CROSSING
            else -> null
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
                val kind = kindOf(element.tags) ?: return@mapNotNull null
                StaticSignal("osm:N${element.id}", GeoPoint(lat, lon), kind)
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
 * [maxFiles] are removed. Files of an older format (0.2.0 kept vehicle lights only, without kinds) are not used: they are
 * deleted when met, and the tile is asked for again.
 */
class FileSignalTileCache(private val dir: File, private val maxFiles: Int = 500) : StaticSignalTileCache {
    @Serializable
    private data class Stored(
        val fetchedAt: Long,
        val ids: List<String>,
        val lats: List<Double>,
        val lons: List<Double>,
        /** [StaticSignalKind] names; absent in files of 0.2.0. */
        val kinds: List<String>? = null,
        val format: Int = 1,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun file(key: String) = File(dir, key.replace('/', '_') + ".json")

    override fun load(key: String): CachedSignalTile? = try {
        val file = file(key)
        file.takeIf { it.isFile }?.readText()?.let { text ->
            val stored = json.decodeFromString<Stored>(text)
            val kinds = stored.kinds
            if (stored.format != FORMAT || kinds == null) {
                file.delete()
                null
            } else {
                require(stored.ids.size == stored.lats.size && stored.ids.size == stored.lons.size && stored.ids.size == kinds.size) { "damaged tile" }
                CachedSignalTile(
                    stored.ids.indices.filter { GeoPoint.isValid(stored.lats[it], stored.lons[it]) }
                        .mapNotNull { i ->
                            val kind = StaticSignalKind.entries.firstOrNull { it.name == kinds[i] } ?: return@mapNotNull null
                            StaticSignal(stored.ids[i], GeoPoint(stored.lats[i], stored.lons[i]), kind)
                        },
                    stored.fetchedAt,
                )
            }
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
            val stored = Stored(
                fetchedAt = tile.fetchedAtMillis,
                ids = tile.signals.map { it.id },
                lats = tile.signals.map { it.location.latitude },
                lons = tile.signals.map { it.location.longitude },
                kinds = tile.signals.map { it.kind.name },
                format = FORMAT,
            )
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

    private companion object {
        /** 2: with kinds (vehicle lights and signalised crossings), since 0.2.1. */
        const val FORMAT = 2
    }
}

/** No traffic-light positions (tests, or the layer switched off). */
object NoStaticSignals : StaticSignalProvider {
    override val info: ProviderInfo = ProviderCatalog.OSM_TRAFFIC_SIGNALS
    override suspend fun signalsIn(area: BoundingBox): Outcome<List<StaticSignal>> = Outcome.Success(emptyList())
}
