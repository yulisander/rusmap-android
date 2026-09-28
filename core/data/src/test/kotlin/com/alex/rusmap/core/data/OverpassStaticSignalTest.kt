package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.signal.CachedSignalTile
import com.alex.rusmap.core.data.signal.FileSignalTileCache
import com.alex.rusmap.core.data.signal.OverpassEndpoint
import com.alex.rusmap.core.data.signal.OverpassStaticSignalProvider
import com.alex.rusmap.core.data.signal.StaticSignalTileCache
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.Tiles
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.provider.ServerResult
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Traffic lights from OpenStreetMap: real answer format (recorded 2026-09-28), tiles, caches and busy servers. */
class OverpassStaticSignalTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var main: MockWebServer
    private lateinit var spare: MockWebServer

    @Before fun setUp() {
        main = MockWebServer().also { it.start() }
        spare = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        main.shutdown()
        spare.shutdown()
    }

    private val recorded = Fixtures.read("overpass_traffic_signals_seoul_city_hall.json")

    /** The two lights of the recording, near Seoul City Hall. */
    private val cityHall = GeoPoint(37.5638605, 126.9767772)
    private val street = GeoMath.boxAround(cityHall, 150.0)

    private class MemoryTiles : StaticSignalTileCache {
        val tiles = mutableMapOf<String, CachedSignalTile>()
        override fun load(key: String) = tiles[key]
        override fun save(key: String, tile: CachedSignalTile) {
            tiles[key] = tile
        }
    }

    private var now = 1_790_000_000_000L

    private fun provider(tiles: StaticSignalTileCache = MemoryTiles(), withSpare: Boolean = false) = OverpassStaticSignalProvider(
        endpoints = listOfNotNull(
            OverpassEndpoint(main.url("/api/"), RateLimiter(0)),
            if (withSpare) OverpassEndpoint(spare.url("/api/"), RateLimiter(0)) else null,
        ),
        http = HttpGateway(testClient()),
        tiles = tiles,
        wallClock = { now },
    )

    @Test
    fun `the recorded answer reads as two traffic lights`() {
        val signals = OverpassStaticSignalProvider.parse(recorded)!!
        assertEquals(listOf("osm:N11277565408", "osm:N11277565409"), signals.map { it.id })
        assertEquals(cityHall, signals.first().location)
        assertNull(OverpassStaticSignalProvider.parse("""{"elements":[],"remark":"runtime error: Query timed out in \"query\""}"""))
        val query = OverpassStaticSignalProvider.query(BoundingBox(37.562, 126.95801, 37.57941, 126.97998))
        val box = "(37.56200,126.95801,37.57941,126.97998)"
        assertEquals(
            "[out:json][timeout:25];(node[\"highway\"=\"traffic_signals\"]$box;node[\"crossing\"=\"traffic_signals\"]$box;" +
                "node[\"crossing:signals\"=\"yes\"]$box;);out body qt;",
            query,
        )
    }

    @Test
    fun `a street-level map asks once for its tile and then answers from the caches`() = runTest {
        main.enqueue(jsonResponse(recorded))
        val tiles = MemoryTiles()
        val p = provider(tiles)
        val first = assertIs<Outcome.Success<List<StaticSignal>>>(p.signalsIn(street))
        assertEquals(2, first.value.size)
        assertEquals(DataOrigin.LIVE, first.origin)
        val tile = Tiles.tileOf(cityHall, 14)
        val asked = main.takeRequest().requestUrl!!.queryParameter("data")!!
        val b = tile.bounds
        assertTrue(asked.contains("%.5f".format(java.util.Locale.ROOT, b.south)) && asked.contains("%.5f".format(java.util.Locale.ROOT, b.east)), "the whole tile: $asked")
        assertEquals(setOf(tile.key), tiles.tiles.keys)

        assertEquals(2, (p.signalsIn(street) as Outcome.Success).value.size)
        assertEquals(1, main.requestCount, "memory cache")
        assertEquals(2, (provider(tiles).signalsIn(street) as Outcome.Success).value.size)
        assertEquals(1, main.requestCount, "disk cache after a restart")
        now += OverpassStaticSignalProvider.TILE_TTL_MS + 1
        main.enqueue(jsonResponse("""{"elements":[]}"""))
        assertEquals(0, (provider(tiles).signalsIn(street) as Outcome.Success).value.size, "a week later: asked again")
        assertEquals(2, main.requestCount)
    }

    @Test
    fun `the answer is the whole tile, beyond the edges of the asked area`() = runTest {
        main.enqueue(jsonResponse(recorded))
        val tiles = MemoryTiles()
        val north = GeoMath.boxAround(GeoMath.destination(cityHall, 0.0, 60.0), 10.0)
        val result = assertIs<Outcome.Success<List<StaticSignal>>>(provider(tiles).signalsIn(north))
        assertTrue(result.value.none { it.location in north }, "both lights are outside the small box 60 m north")
        assertEquals(2, result.value.size, "but in its tile: in place when the map moves a little")
        assertEquals(2, tiles.tiles.values.single().signals.size)
    }

    @Test
    fun `a busy server hands over to the next one`() = runTest {
        main.enqueue(jsonResponse("<html>504 Gateway Timeout</html>", code = 504))
        spare.enqueue(jsonResponse(recorded))
        val result = assertIs<Outcome.Success<List<StaticSignal>>>(provider(withSpare = true).signalsIn(street))
        assertEquals(2, result.value.size)
        assertEquals(1, main.requestCount)
        assertEquals(1, spare.requestCount)

        main.enqueue(jsonResponse("""{"elements":[],"remark":"runtime error: Query timed out"}"""))
        spare.enqueue(jsonResponse("gone", code = 503))
        val failed = assertIs<Outcome.Failure>(provider(withSpare = true).signalsIn(GeoMath.boxAround(GeoPoint(35.1796, 129.0756), 150.0)))
        assertIs<AppError.Http>(failed.error)
    }

    @Test
    fun `offline, an older tile is shown as cached, and nothing cached is an error`() = runTest {
        val tiles = MemoryTiles()
        val tile = Tiles.tileOf(cityHall, 14)
        tiles.tiles[tile.key] = CachedSignalTile(listOf(StaticSignal("osm:N1", cityHall)), fetchedAtMillis = now - OverpassStaticSignalProvider.TILE_TTL_MS - 1)
        main.enqueue(jsonResponse("gone", code = 503))
        val stale = assertIs<Outcome.Success<List<StaticSignal>>>(provider(tiles).signalsIn(street))
        assertEquals(listOf("osm:N1"), stale.value.map { it.id })
        assertEquals(DataOrigin.CACHED, stale.origin)

        val gone = MockWebServer().apply { start() }
        val unreachable = OverpassStaticSignalProvider(
            listOf(OverpassEndpoint(gone.url("/api/"), RateLimiter(0))), HttpGateway(testClient()), MemoryTiles(), { now },
        )
        gone.shutdown()
        assertIs<Outcome.Failure>(unreachable.signalsIn(street), "nothing cached, no server: an error, not an empty map")
    }

    @Test
    fun `a map wider than a few tiles is not street level and asks nothing`() = runTest {
        val city = GeoMath.boxAround(cityHall, 6_000.0)
        assertEquals(Outcome.Failure(AppError.InvalidInput(OverpassStaticSignalProvider.AREA_TOO_LARGE)), provider().signalsIn(city))
        assertEquals(0, main.requestCount)

        // Exactly at the limit: twelve tiles (a 10-inch tablet at zoom 14) are asked for in one query, a thirteenth is too many.
        val first = Tiles.tileOf(cityHall, StaticSignalPolicy.TILE_ZOOM)
        fun tilesWide(columns: Int, rows: Int): BoundingBox {
            val last = Tiles.Tile(first.zoom, first.x + columns - 1, first.y + rows - 1).bounds
            return BoundingBox(last.south + 1e-6, first.bounds.west + 1e-6, first.bounds.north - 1e-6, last.east - 1e-6)
        }
        assertEquals(StaticSignalPolicy.MAX_TILES, Tiles.covering(tilesWide(4, 3), StaticSignalPolicy.TILE_ZOOM).size)
        assertEquals(StaticSignalPolicy.MAX_TILES + 1, Tiles.covering(tilesWide(13, 1), StaticSignalPolicy.TILE_ZOOM).size)
        main.enqueue(jsonResponse(recorded))
        val tiles = MemoryTiles()
        assertIs<Outcome.Success<List<StaticSignal>>>(provider(tiles).signalsIn(tilesWide(4, 3)))
        assertEquals(1, main.requestCount)
        assertEquals(StaticSignalPolicy.MAX_TILES, tiles.tiles.size)
        val refused = provider()
        assertEquals(Outcome.Failure(AppError.InvalidInput(OverpassStaticSignalProvider.AREA_TOO_LARGE)), refused.signalsIn(tilesWide(13, 1)))
        assertEquals(1, main.requestCount)
        assertEquals(13, refused.lastReport?.tiles)
        assertTrue(refused.lastReport?.attempts.orEmpty().isEmpty(), "no server asked")
    }

    @Test
    fun `tiles are kept in small files and the oldest are removed`() {
        val cache = FileSignalTileCache(tmp.newFolder("tiles"), maxFiles = 2)
        val tile = CachedSignalTile(listOf(StaticSignal("osm:N1", cityHall)), 42L)
        cache.save("14/1/1", tile)
        assertEquals(tile, cache.load("14/1/1"))
        cache.save("14/1/2", tile)
        Thread.sleep(20)
        cache.save("14/1/3", tile)
        val left = listOf("14/1/1", "14/1/2", "14/1/3").count { cache.load(it) != null }
        assertEquals(2, left)
        assertNull(cache.load("14/9/9"))
    }

    // --- Phase 3: kinds, overload pages, reports, addresses, old caches ---------------------------------------------

    /** Tags as Overpass gives them (`out body`): the four cases the query can bring. */
    private val kindsAnswer = """
        {"elements":[
          {"type":"node","id":1,"lat":37.5638,"lon":126.9767,"tags":{"highway":"traffic_signals","traffic_signals":"signal"}},
          {"type":"node","id":2,"lat":37.5640,"lon":126.9770,"tags":{"highway":"crossing","crossing":"traffic_signals"}},
          {"type":"node","id":3,"lat":37.5642,"lon":126.9772,"tags":{"highway":"crossing","crossing":"marked","crossing:signals":"yes"}},
          {"type":"node","id":4,"lat":37.5644,"lon":126.9774,"tags":{"highway":"traffic_signals","crossing":"traffic_signals"}},
          {"type":"node","id":5,"lat":37.5646,"lon":126.9776,"tags":{"highway":"crossing","crossing":"uncontrolled"}}
        ]}
    """.trimIndent()

    @Test
    fun `the tags tell vehicle lights from signalised crossings, and nothing else is taken`() {
        val signals = OverpassStaticSignalProvider.parse(kindsAnswer)!!
        assertEquals(
            listOf("osm:N1" to StaticSignalKind.VEHICLE, "osm:N2" to StaticSignalKind.CROSSING, "osm:N3" to StaticSignalKind.CROSSING, "osm:N4" to StaticSignalKind.VEHICLE),
            signals.map { it.id to it.kind },
            "a node with highway=traffic_signals is a vehicle light even at a crossing; an uncontrolled crossing is no light",
        )
        assertEquals(StaticSignalKind.VEHICLE, OverpassStaticSignalProvider.parse(recorded)!!.first().kind)
        val query = OverpassStaticSignalProvider.query(BoundingBox(37.562, 126.95801, 37.57941, 126.97998))
        listOf("node[\"highway\"=\"traffic_signals\"]", "node[\"crossing\"=\"traffic_signals\"]", "node[\"crossing:signals\"=\"yes\"]", "out body qt;").forEach {
            assertTrue(query.contains(it), "$it in $query")
        }
    }

    @Test
    fun `an overload page, even with HTTP 200, hands over to the next server, which then rests the busy one`() = runTest {
        val busyPage = "<html><body><p><strong style=\"color:#FF0000\">Error</strong>: runtime error: open64: 0 Success /osm3s_osm_base " +
            "Dispatcher_Client::request_read_and_idx::timeout. The server is probably too busy to handle your request.</p></body></html>"
        main.enqueue(jsonResponse(busyPage, code = 200))
        spare.enqueue(jsonResponse(recorded))
        val p = provider(withSpare = true)
        assertEquals(2, assertIs<Outcome.Success<List<StaticSignal>>>(p.signalsIn(street)).value.size)
        assertEquals(listOf(ServerResult.Busy, ServerResult.Answered(2)), p.lastReport!!.attempts.map { it.result })
        // The busy server is left alone for a while: the next area goes to the other one at once.
        spare.enqueue(jsonResponse("""{"elements":[]}"""))
        assertIs<Outcome.Success<List<StaticSignal>>>(p.signalsIn(GeoMath.boxAround(GeoPoint(35.1796, 129.0756), 150.0)))
        assertEquals(1, main.requestCount)
        assertEquals(2, spare.requestCount)
        assertIs<ServerResult.Waiting>(p.lastReport!!.attempts.first().result)
    }

    @Test
    fun `an answer that is not Overpass is told as such, and a lone wrong server is an error`() = runTest {
        main.enqueue(jsonResponse("<html><body>Welcome to nginx!</body></html>", code = 200))
        spare.enqueue(jsonResponse(recorded))
        val p = provider(withSpare = true)
        assertIs<Outcome.Success<List<StaticSignal>>>(p.signalsIn(street))
        assertEquals(ServerResult.NotOverpass, p.lastReport!!.attempts.first().result)

        main.enqueue(jsonResponse("<html><body>Welcome to nginx!</body></html>", code = 200))
        val alone = provider()
        assertEquals(Outcome.Failure(AppError.Parse), alone.signalsIn(street))
        assertEquals(listOf(ServerResult.NotOverpass), alone.lastReport!!.attempts.map { it.result })
        assertEquals(AppError.Parse, alone.lastReport!!.error)
        assertNull(alone.lastReport!!.lights)
    }

    @Test
    fun `every request leaves a report of its tiles, servers and lights`() = runTest {
        main.enqueue(jsonResponse(recorded))
        val tiles = MemoryTiles()
        val p = provider(tiles)
        p.signalsIn(street)
        val first = p.lastReport!!
        assertEquals(1 to 0, first.tiles to first.tilesFromCache)
        assertEquals(listOf(ServerResult.Answered(2)), first.attempts.map { it.result })
        assertEquals(2 to DataOrigin.LIVE, first.lights to first.origin)
        assertEquals(now, first.atMillis)
        p.signalsIn(street)
        val cached = p.lastReport!!
        assertEquals(1 to 1, cached.tiles to cached.tilesFromCache)
        assertTrue(cached.attempts.isEmpty(), "nothing asked")
    }

    @Test
    fun `an Overpass address written with interpreter is the same server`() {
        fun base(url: String) = OverpassStaticSignalProvider.interpreterBase(url).toString()
        assertEquals("https://overpass.example.org/api/", base("https://overpass.example.org/api/interpreter"))
        assertEquals("https://overpass.example.org/api/", base("https://overpass.example.org/api/interpreter/"))
        assertEquals("https://overpass.example.org/api/", base("https://overpass.example.org/api/"))
        assertEquals("https://example.org/", base("https://example.org/interpreter"))
        assertNull(OverpassStaticSignalProvider.interpreterBase("not a url"))
    }

    @Test
    fun `tiles saved by 0_2_0 without kinds are not used, and are asked for again`() {
        val dir = tmp.newFolder("old-tiles")
        // What 0.2.0 wrote: vehicle lights only, no kinds, no format.
        java.io.File(dir, "14_13970_6344.json").writeText("""{"fetchedAt":42,"ids":["osm:N1"],"lats":[37.5638],"lons":[126.9767]}""")
        val cache = FileSignalTileCache(dir)
        assertNull(cache.load("14/13970/6344"))
        assertTrue(!java.io.File(dir, "14_13970_6344.json").exists(), "removed")
        val tile = CachedSignalTile(listOf(StaticSignal("osm:N1", cityHall), StaticSignal("osm:N2", cityHall, StaticSignalKind.CROSSING)), 43L)
        cache.save("14/13970/6344", tile)
        assertEquals(tile, cache.load("14/13970/6344"))
    }
}
