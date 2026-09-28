package com.alex.rusmap.core.data.signal

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.WallClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl

/**
 * Live signal phase and timing from Seoul's C-ITS open API on T-DATA (서울교통빅데이터플랫폼):
 *
 * - `v2xSignalPhaseTimingFusionCurrentInfo/1.0` (data_id 10381) — for one intersection (`itstId`, required): for each
 *   approach (the arm vehicles enter from, as in the police signal-controller standard) and movement, the SAE J2735
 *   event state and the time to its change in 1/10 s, stamped with the transmission time in UTC ms (`trsmUtcTime`);
 * - `v2xCrossroadMapInformation/1.0` (data_id 10121, updated daily) — the intersections and their centres, cached for a
 *   day by [sites].
 *
 * Needs the user's own key (free, t-data.seoul.go.kr): 1 000 requests a day for a development key, 100 000 for an
 * operating account. Each poll asks about [maxSitesPerPoll] intersection(s), and [budget] refuses requests before the
 * key's daily quota is used up. Live answers bypass every cache.
 */
class SeoulSignalProvider(
    private val baseUrl: HttpUrl,
    private val apiKey: String,
    private val http: HttpGateway,
    private val limiter: RateLimiter,
    private val sites: SignalSiteCache,
    private val budget: DailyRequestBudget,
    private val wallClock: WallClock,
    /** Where the budget and the catalogue touch their files (never the main thread). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TrafficSignalProvider {
    override val status: SignalSourceStatus = SignalSourceStatus.Live(ProviderCatalog.SEOUL_TDATA_SIGNALS.displayName)
    override val pollIntervalMillis: Long = POLL_INTERVAL_MS
    override val maxSitesPerPoll: Int = 1

    private val catalogueLock = Mutex()

    override suspend fun sitesNear(center: GeoPoint, radiusMeters: Double): Outcome<List<SignalSite>> =
        when (val all = catalogue()) {
            is Outcome.Success -> Outcome.Success(all.value.filter { GeoMath.distanceMeters(center, it.location) <= radiusMeters }, all.origin)
            is Outcome.Failure -> all
        }

    override suspend fun signals(sites: List<SignalSite>): Outcome<SignalSnapshot> {
        val indications = mutableListOf<SignalIndication>()
        var serverNow: Long? = null
        for (site in sites.take(maxSitesPerPoll)) {
            if (!spend()) return Outcome.Failure(AppError.RateLimited(budget.secondsUntilReset()))
            val url = endpoint(SPAT_SERVICE)
                .addQueryParameter("apikey", apiKey)
                .addQueryParameter("itstId", site.id)
                .addQueryParameter("type", "json")
                .addQueryParameter("pageNo", "1")
                .addQueryParameter("numOfRows", "1")
                .build()
            when (val answer = http.get(url, limiter, live = true)) {
                is Outcome.Failure -> return answer
                is Outcome.Success -> {
                    val response = answer.value
                    if (response.code !in 200..299) return Outcome.Failure(AppError.Http(response.code))
                    indications += try {
                        SeoulSpatParser.parse(response.body, site)
                    } catch (_: SerializationException) {
                        return Outcome.Failure(AppError.Parse)
                    } catch (_: IllegalArgumentException) {
                        return Outcome.Failure(AppError.Parse)
                    }
                    // The server's clock, to the middle of its whole second: ages do not depend on the phone's clock.
                    serverNow = response.dateMillis?.plus(HALF_SECOND_MS)
                }
            }
        }
        return Outcome.Success(SignalSnapshot(indications, providerNowMillis = serverNow))
    }

    /** The whole catalogue: from the cache while less than a day old, else fetched page by page (and cached). */
    private suspend fun catalogue(): Outcome<List<SignalSite>> = catalogueLock.withLock {
        val now = wallClock.nowMillis()
        val cached = withContext(io) { sites.load() }
        if (cached != null && now - cached.fetchedAtMillis in 0..CATALOGUE_TTL_MS) return Outcome.Success(cached.sites)
        val fetched = mutableListOf<SignalSite>()
        for (page in 1..MAX_CATALOGUE_PAGES) {
            if (!spend()) return failOrStale(cached, AppError.RateLimited(budget.secondsUntilReset()))
            val url = endpoint(CROSSROAD_SERVICE)
                .addQueryParameter("apiKey", apiKey)
                .addQueryParameter("type", "json")
                .addQueryParameter("pageNo", page.toString())
                .addQueryParameter("numOfRows", CATALOGUE_PAGE_SIZE.toString())
                .build()
            val answer = http.get(url, limiter, live = true)
            if (answer is Outcome.Failure) return failOrStale(cached, answer.error)
            val response = (answer as Outcome.Success).value
            if (response.code !in 200..299) return failOrStale(cached, AppError.Http(response.code))
            val rows = try {
                SeoulCrossroadParser.parse(response.body)
            } catch (_: SerializationException) {
                return failOrStale(cached, AppError.Parse)
            } catch (_: IllegalArgumentException) {
                return failOrStale(cached, AppError.Parse)
            }
            fetched += rows.sites
            if (rows.rowCount < CATALOGUE_PAGE_SIZE) break
        }
        val distinct = fetched.distinctBy { it.id }
        // An empty list says more about the answer than about Seoul: it is not kept for a day.
        if (distinct.isEmpty()) return failOrStale(cached, AppError.Parse)
        withContext(io) { sites.save(CachedSignalSites(distinct, now)) }
        Outcome.Success(distinct)
    }

    private suspend fun spend(): Boolean = withContext(io) { budget.tryAcquire() }

    /** A catalogue that could not be refreshed: yesterday's is still right about where intersections are. */
    private fun failOrStale(cached: CachedSignalSites?, error: AppError): Outcome<List<SignalSite>> =
        cached?.let { Outcome.Success(it.sites) } ?: Outcome.Failure(error)

    private fun endpoint(service: String): HttpUrl.Builder = baseUrl.newBuilder().addPathSegments(service)

    companion object {
        const val DEFAULT_BASE_URL = "https://t-data.seoul.go.kr/apig/apiman-gateway/tapi/"
        const val SPAT_SERVICE = "v2xSignalPhaseTimingFusionCurrentInfo/1.0"
        const val CROSSROAD_SERVICE = "v2xCrossroadMapInformation/1.0"

        /** One intersection every 3 s: about 1 200 requests an hour of driving. */
        const val POLL_INTERVAL_MS = 3_000L
        const val CATALOGUE_TTL_MS = 24 * 60 * 60 * 1000L
        const val CATALOGUE_PAGE_SIZE = 1_000
        const val MAX_CATALOGUE_PAGES = 10

        /** Limits of the T-DATA keys (requests a day). */
        const val DEVELOPMENT_KEY_DAILY_LIMIT = 1_000
        const val OPERATING_KEY_DAILY_LIMIT = 100_000

        /** A `Date` header has whole seconds: the true time lies within the next second. */
        private const val HALF_SECOND_MS = 500L

        /** Only one request on the T-DATA gateway at a time and not faster than this. */
        const val MIN_INTERVAL_MS = 1_000L
    }
}

/**
 * Parses `v2xSignalPhaseTimingFusionCurrentInfo` answers (a bare JSON array of records). Field names follow the official
 * documentation: `{dir}{type}StatNm` (J2735 event state) and `{dir}{type}RmdrCs` (time to change in 1/10 s) for
 * `dir` = the arm vehicles *enter from* (`nt`, `ne`, `et`, `se`, `st`, `sw`, `wt`, `nw`) and `type` = `Stsg` (straight),
 * `Ltsg` (left), `Utsg` (U-turn), `Pdsg` (pedestrians); bus and bicycle signals are not for drivers and are skipped.
 */
object SeoulSpatParser {
    /** Approach code → direction of travel of the vehicles entering from that arm (entering from the north: 180°). */
    val APPROACHES: Map<String, Double> = linkedMapOf(
        "nt" to 180.0, "ne" to 225.0, "et" to 270.0, "se" to 315.0, "st" to 0.0, "sw" to 45.0, "wt" to 90.0, "nw" to 135.0,
    )

    val MOVEMENTS: Map<String, SignalMovement> = linkedMapOf(
        "Stsg" to SignalMovement.STRAIGHT,
        "Ltsg" to SignalMovement.LEFT_TURN,
        "Utsg" to SignalMovement.U_TURN,
        "Pdsg" to SignalMovement.PEDESTRIAN,
    )

    /** J2735: 36000 and above is not a time (more than an hour / unknown). */
    private const val UNKNOWN_TENTHS = 36_000.0

    /** Transmission times before this (2020-01-01) are not plausible. */
    private const val MIN_PLAUSIBLE_TIME_MS = 1_577_836_800_000L

    fun parse(body: String, site: SignalSite): List<SignalIndication> {
        val records = TdataJson.rows(body).filter { row -> TdataJson.text(row, "itstId")?.let { it == site.id } ?: true }
        // The newest record of the intersection: its transmission time is the only trustworthy timestamp.
        val latest = records
            .mapNotNull { row -> TdataJson.number(row, "trsmUtcTime")?.toLong()?.takeIf { it >= MIN_PLAUSIBLE_TIME_MS }?.let { row to it } }
            .maxByOrNull { (_, time) -> time } ?: return emptyList()
        val (row, observedAt) = latest
        return APPROACHES.flatMap { (code, travel) ->
            MOVEMENTS.mapNotNull { (type, movement) ->
                val phase = TdataJson.text(row, "$code${type}StatNm")?.let(J2735::phaseOf) ?: return@mapNotNull null
                val tenths = TdataJson.number(row, "$code${type}RmdrCs")?.takeIf { it >= 0.0 && it < UNKNOWN_TENTHS }
                SignalIndication(
                    intersectionId = site.id,
                    location = site.location,
                    travelBearingDegrees = travel,
                    movement = movement,
                    phase = phase,
                    remainingMillis = tenths?.let { Math.round(it * 100.0) },
                    observedAtMillis = observedAt,
                )
            }
        }
    }
}

/** Parses `v2xCrossroadMapInformation` answers: intersection id, name and centre (degrees). */
object SeoulCrossroadParser {
    /** [rowCount] counts every row of the page, also the ones dropped for broken coordinates (for paging). */
    data class Page(val sites: List<SignalSite>, val rowCount: Int)

    fun parse(body: String): Page {
        val rows = TdataJson.rows(body)
        val sites = rows.mapNotNull { row ->
            val id = TdataJson.text(row, "itstId")?.takeIf { it.isNotBlank() && it.length <= 32 } ?: return@mapNotNull null
            val lat = TdataJson.number(row, "mapCtptIntLat") ?: return@mapNotNull null
            val lon = TdataJson.number(row, "mapCtptIntLot") ?: return@mapNotNull null
            // Rows with broken coordinates exist (e.g. a latitude of 3.7575758): only points in South Korea are kept.
            if (lat !in KOREA_LATITUDES || lon !in KOREA_LONGITUDES) return@mapNotNull null
            SignalSite(id, TdataJson.text(row, "itstNm")?.take(100), GeoPoint(lat, lon))
        }
        return Page(sites, rows.size)
    }

    private val KOREA_LATITUDES = 33.0..38.7
    private val KOREA_LONGITUDES = 124.5..131.0
}

/** SAE J2735 movement phase states (`MovementPhaseState`) as colours; anything else is not shown. */
object J2735 {
    fun phaseOf(state: String): SignalPhase? = when (state.trim().lowercase()) {
        "stop-and-remain" -> SignalPhase.RED
        "protected-movement-allowed", "permissive-movement-allowed" -> SignalPhase.GREEN
        "protected-clearance", "permissive-clearance" -> SignalPhase.YELLOW
        // dark, unavailable, flashing red (stop-Then-Proceed), flashing yellow (caution-Conflicting-Traffic), pre-Movement:
        // no single colour with a countdown.
        else -> null
    }
}
