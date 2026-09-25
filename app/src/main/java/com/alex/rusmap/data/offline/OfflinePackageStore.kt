package com.alex.rusmap.data.offline

import com.alex.rusmap.core.data.offline.MbtilesValidator
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.offline.MbtilesCheck
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import com.alex.rusmap.core.domain.util.WallClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

data class OfflineMapsState(
    val packages: List<OfflinePackage> = emptyList(),
    val activeId: String? = null,
    val use: OfflineMapUse = OfflineMapUse.WHEN_OFFLINE,
) {
    val active: OfflinePackage? get() = packages.firstOrNull { it.id == activeId }
}

sealed interface OfflineImportResult {
    data class Imported(val pkg: OfflinePackage) : OfflineImportResult
    data class Rejected(val problems: List<String>) : OfflineImportResult
}

/** Read access used by the map (fake in tests). */
interface OfflineMapSource {
    val state: StateFlow<OfflineMapsState>
    fun fileOf(pkg: OfflinePackage): File
}

/** Management of imported packages (Settings → Офлайн-карты); fake in view-model tests. */
interface OfflinePackages : OfflineMapSource {
    suspend fun import(displayName: String, declaredSize: Long?, open: () -> InputStream, onProgress: (Long) -> Unit = {}): OfflineImportResult
    suspend fun remove(id: String)
    suspend fun select(id: String?, use: OfflineMapUse)
}

/**
 * User-supplied offline map packages (MBTiles) kept in the app's no-backup storage together with a small JSON index
 * (which package is used and when). Import copies the chosen document with a size limit and a free-space check,
 * inspects it read-only and validates it strictly; nothing is kept from a rejected file.
 */
class OfflinePackageStore(
    private val root: File,
    private val wallClock: WallClock,
    /** Bytes that can still be written under the directory (Android: `StorageManager.getAllocatableBytes`). */
    private val freeSpaceBytes: (File) -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : OfflinePackages {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(OfflineMapsState())
    override val state: StateFlow<OfflineMapsState> = _state.asStateFlow()
    private val index = File(root, INDEX_FILE)

    override fun fileOf(pkg: OfflinePackage): File = File(root, "${pkg.id}$EXTENSION")

    /** Loads the index, drops entries whose file vanished and leftovers of interrupted imports. */
    suspend fun load() = withContext(io) {
        mutex.withLock {
            root.mkdirs()
            root.listFiles { f -> f.name.endsWith(PART_SUFFIX) }?.forEach { it.delete() }
            val loaded = readIndex()
            val packages = loaded.packages.filter { fileOf(it).isFile }
            val activeId = loaded.activeId?.takeIf { id -> packages.any { it.id == id } }
            _state.value = loaded.copy(packages = packages, activeId = activeId)
            if (packages.size != loaded.packages.size || activeId != loaded.activeId) writeIndex(_state.value)
        }
    }

    /**
     * @param open opens the chosen document; [declaredSize] is its size if the provider reported one.
     * @param onProgress copied bytes (called from the IO thread).
     */
    override suspend fun import(
        displayName: String,
        declaredSize: Long?,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ): OfflineImportResult = withContext(io) {
        root.mkdirs()
        if (declaredSize != null && declaredSize > MbtilesValidator.MAX_SIZE_BYTES) {
            return@withContext OfflineImportResult.Rejected(listOf("пакет больше 4 ГБ"))
        }
        if (declaredSize != null && freeSpaceBytes(root) < declaredSize + FREE_SPACE_MARGIN) {
            return@withContext OfflineImportResult.Rejected(listOf("недостаточно свободного места на устройстве"))
        }
        val id = UUID.randomUUID().toString()
        val part = File(root, "$id$PART_SUFFIX")
        try {
            val copied = try {
                copyLimited(open, part, onProgress)
            } catch (_: NotEnoughSpace) {
                return@withContext OfflineImportResult.Rejected(listOf("недостаточно свободного места на устройстве"))
            } ?: return@withContext OfflineImportResult.Rejected(listOf("пакет больше 4 ГБ"))
            val facts = MbtilesInspector.inspect(part, displayName.substringBeforeLast('.'))
                ?: return@withContext OfflineImportResult.Rejected(listOf("файл не является базой SQLite — это не пакет MBTiles"))
            when (val check = MbtilesValidator.validate(facts)) {
                is MbtilesCheck.Invalid -> OfflineImportResult.Rejected(check.problems)
                is MbtilesCheck.Valid -> {
                    val pkg = OfflinePackage(
                        id = id,
                        name = check.name,
                        description = check.description,
                        attribution = check.attribution,
                        format = check.format,
                        minZoom = check.minZoom,
                        maxZoom = check.maxZoom,
                        bounds = check.bounds,
                        sizeBytes = copied,
                        importedAt = wallClock.nowMillis(),
                    )
                    if (!part.renameTo(fileOf(pkg))) throw IOException("rename failed")
                    mutex.withLock {
                        val s = _state.value
                        // The first package is used automatically, but only when there is no network.
                        val updated = s.copy(packages = s.packages + pkg, activeId = s.activeId ?: pkg.id)
                        writeIndex(updated)
                        _state.value = updated
                    }
                    OfflineImportResult.Imported(pkg)
                }
            }
        } catch (_: IOException) {
            OfflineImportResult.Rejected(listOf("не удалось прочитать или сохранить файл"))
        } finally {
            part.delete()
        }
    }

    override suspend fun remove(id: String) = withContext(io) {
        mutex.withLock {
            val s = _state.value
            val pkg = s.packages.firstOrNull { it.id == id } ?: return@withLock
            fileOf(pkg).delete()
            val updated = s.copy(packages = s.packages - pkg, activeId = s.activeId.takeUnless { it == id })
            writeIndex(updated)
            _state.value = updated
        }
    }

    override suspend fun select(id: String?, use: OfflineMapUse) = withContext(io) {
        mutex.withLock {
            val s = _state.value
            val updated = s.copy(activeId = id?.takeIf { wanted -> s.packages.any { it.id == wanted } }, use = use)
            writeIndex(updated)
            _state.value = updated
        }
    }

    /**
     * Copies at most [MbtilesValidator.MAX_SIZE_BYTES] (null beyond). Free space is re-checked while copying, because
     * providers do not always report the size up front.
     */
    private suspend fun copyLimited(open: () -> InputStream, target: File, onProgress: (Long) -> Unit): Long? {
        var total = 0L
        var nextSpaceCheck = 0L
        open().use { input ->
            target.outputStream().buffered().use { output ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MbtilesValidator.MAX_SIZE_BYTES) return null
                    if (total >= nextSpaceCheck) {
                        if (freeSpaceBytes(root) < FREE_SPACE_MARGIN) throw NotEnoughSpace()
                        nextSpaceCheck = total + SPACE_CHECK_STEP_BYTES
                    }
                    output.write(buffer, 0, read)
                    onProgress(total)
                }
            }
        }
        return total
    }

    private class NotEnoughSpace : IOException("not enough free space")

    private fun readIndex(): OfflineMapsState {
        if (!index.isFile || index.length() > MAX_INDEX_BYTES) return OfflineMapsState()
        val dto = try {
            json.decodeFromString<IndexDto>(index.readText())
        } catch (_: SerializationException) {
            return OfflineMapsState()
        } catch (_: IllegalArgumentException) {
            return OfflineMapsState()
        }
        if (dto.format != INDEX_FORMAT || dto.version != INDEX_VERSION) return OfflineMapsState()
        return OfflineMapsState(
            packages = dto.packages.mapNotNull { it.toDomain() },
            activeId = dto.activeId,
            use = OfflineMapUse.entries.firstOrNull { it.name == dto.use } ?: OfflineMapUse.WHEN_OFFLINE,
        )
    }

    private fun writeIndex(state: OfflineMapsState) {
        val dto = IndexDto(INDEX_FORMAT, INDEX_VERSION, state.activeId, state.use.name, state.packages.map(PackageDto::from))
        val tmp = File(root, "$INDEX_FILE.tmp")
        tmp.writeText(json.encodeToString(IndexDto.serializer(), dto))
        if (!tmp.renameTo(index)) {
            index.delete()
            tmp.renameTo(index)
        }
    }

    @Serializable
    private data class IndexDto(
        val format: String,
        val version: Int,
        val activeId: String? = null,
        val use: String = OfflineMapUse.WHEN_OFFLINE.name,
        val packages: List<PackageDto> = emptyList(),
    )

    @Serializable
    private data class PackageDto(
        val id: String,
        val name: String,
        val description: String? = null,
        val attribution: String? = null,
        val format: String,
        val minZoom: Int,
        val maxZoom: Int,
        val bounds: List<Double>? = null,
        val sizeBytes: Long,
        val importedAt: Long,
    ) {
        fun toDomain(): OfflinePackage? {
            if (!ID.matches(id)) return null
            val tileFormat = TileFormat.fromMetadata(format) ?: return null
            val box = bounds?.takeIf { it.size == 4 }?.let { b ->
                runCatching { BoundingBox(south = b[1], west = b[0], north = b[3], east = b[2]) }.getOrNull()
            }
            return OfflinePackage(
                id = id,
                name = name.take(100),
                description = description?.take(500),
                attribution = attribution?.take(300),
                format = tileFormat,
                minZoom = minZoom.coerceIn(0, 24),
                maxZoom = maxZoom.coerceIn(0, 24),
                bounds = box,
                sizeBytes = sizeBytes,
                importedAt = importedAt,
            )
        }

        companion object {
            fun from(p: OfflinePackage) = PackageDto(
                id = p.id, name = p.name, description = p.description, attribution = p.attribution, format = p.format.key,
                minZoom = p.minZoom, maxZoom = p.maxZoom, bounds = p.bounds?.let { listOf(it.west, it.south, it.east, it.north) },
                sizeBytes = p.sizeBytes, importedAt = p.importedAt,
            )
        }
    }

    companion object {
        const val INDEX_FILE = "index.json"
        const val INDEX_FORMAT = "rusmap-offline-maps"
        const val INDEX_VERSION = 1
        const val EXTENSION = ".mbtiles"
        private const val PART_SUFFIX = ".part"
        private const val BUFFER_BYTES = 64 * 1024
        private const val FREE_SPACE_MARGIN = 100L * 1024 * 1024
        private const val SPACE_CHECK_STEP_BYTES = 16L * 1024 * 1024
        private const val MAX_INDEX_BYTES = 1L * 1024 * 1024
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
