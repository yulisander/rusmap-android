package com.alex.rusmap.core.data.signal

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.util.WallClock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Tolerant reading of T-DATA JSON: numbers may come as floats in exponent form, ids as strings or numbers. */
internal object TdataJson {
    private val json = Json { ignoreUnknownKeys = true }

    /** The records of an answer: a bare array, or the first array inside an envelope object. */
    fun rows(body: String): List<JsonObject> {
        val root = json.parseToJsonElement(body)
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root.values.firstOrNull { it is JsonArray } as? JsonArray
                ?: root.values.filterIsInstance<JsonObject>().firstNotNullOfOrNull { inner -> inner.values.firstOrNull { it is JsonArray } as? JsonArray }
            else -> null
        } ?: throw SerializationException("no records")
        return array.filterIsInstance<JsonObject>()
    }

    fun text(row: JsonObject, key: String): String? = (row[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    fun number(row: JsonObject, key: String): Double? {
        val value = row[key] as? JsonPrimitive ?: return null
        return (value.doubleOrNull ?: value.contentOrNull?.trim()?.toDoubleOrNull())?.takeIf { it.isFinite() }
    }
}

/** The intersection catalogue as last fetched. */
data class CachedSignalSites(val sites: List<SignalSite>, val fetchedAtMillis: Long)

/** Where the intersection catalogue is kept between runs. */
interface SignalSiteCache {
    fun load(): CachedSignalSites?
    fun save(sites: CachedSignalSites)
}

/** The catalogue in one JSON file (it holds no personal data: public intersection positions). */
class FileSignalSiteCache(private val file: File) : SignalSiteCache {
    @Serializable
    private data class Stored(val fetchedAt: Long, val sites: List<StoredSite>)

    @Serializable
    private data class StoredSite(val id: String, val name: String? = null, val lat: Double, val lon: Double)

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var memory: CachedSignalSites? = null

    override fun load(): CachedSignalSites? = memory ?: try {
        if (!file.isFile) {
            null
        } else {
            val stored = json.decodeFromString<Stored>(file.readText())
            CachedSignalSites(
                stored.sites.filter { GeoPoint.isValid(it.lat, it.lon) }.map { SignalSite(it.id, it.name, GeoPoint(it.lat, it.lon)) },
                stored.fetchedAt,
            ).also { memory = it }
        }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    override fun save(sites: CachedSignalSites) {
        memory = sites
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(Stored.serializer(), Stored(sites.fetchedAtMillis, sites.sites.map { StoredSite(it.id, it.name, it.location.latitude, it.location.longitude) })))
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: IOException) {
            // Kept in memory; fetched again next time.
        }
    }
}

/** Where the day's request count is kept (so that a restart does not forget what was spent). */
interface RequestCountStore {
    fun read(): Pair<LocalDate, Int>?
    fun write(day: LocalDate, count: Int)
}

class FileRequestCountStore(private val file: File) : RequestCountStore {
    override fun read(): Pair<LocalDate, Int>? = try {
        file.takeIf { it.isFile }?.readText()?.trim()?.split(' ')?.takeIf { it.size == 2 }?.let { (day, count) ->
            LocalDate.parse(day) to count.toInt()
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    override fun write(day: LocalDate, count: Int) {
        try {
            file.parentFile?.mkdirs()
            file.writeText("$day $count")
        } catch (_: IOException) {
            // Counted in memory for this run.
        }
    }
}

/**
 * The key's daily quota, spent locally before the service would block the key: [limit] requests per calendar day in
 * [zone] (T-DATA counts Korean days).
 */
class DailyRequestBudget(
    private val limit: () -> Int,
    private val store: RequestCountStore,
    private val clock: WallClock,
    private val zone: ZoneId = SEOUL,
) {
    private var day: LocalDate? = null
    private var used = 0

    @Synchronized
    fun tryAcquire(): Boolean {
        val today = today()
        if (day == null) store.read()?.let { (storedDay, count) -> if (storedDay == today) used = count }
        if (day != today) {
            if (day != null) used = 0
            day = today
        }
        if (used >= limit()) return false
        used += 1
        store.write(today, used)
        return true
    }

    @Synchronized
    fun usedToday(): Int = if (day == today()) used else store.read()?.takeIf { it.first == today() }?.second ?: 0

    /** Seconds until the next day starts in [zone]. */
    fun secondsUntilReset(): Long {
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val next = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        return (next.epochSecond - now.epochSecond).coerceAtLeast(1)
    }

    private fun today(): LocalDate = Instant.ofEpochMilli(clock.nowMillis()).atZone(zone).toLocalDate()

    companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

/** No signal source: the official API needs the user's own key, and none is set. */
object NoTrafficSignals : TrafficSignalProvider {
    override val status: SignalSourceStatus = SignalSourceStatus.NotConfigured("no-key")
    override val pollIntervalMillis: Long = 60_000L
    override val maxSitesPerPoll: Int = 0

    override suspend fun sitesNear(center: GeoPoint, radiusMeters: Double): Outcome<List<SignalSite>> =
        Outcome.Failure(AppError.ProviderRequired("traffic-signals"))

    override suspend fun signals(sites: List<SignalSite>): Outcome<SignalSnapshot> =
        Outcome.Failure(AppError.ProviderRequired("traffic-signals"))
}
