package com.alex.rusmap.core.domain.offline

import com.alex.rusmap.core.domain.model.BoundingBox

/** Tile encoding of an offline package. Only formats MapLibre renders are accepted. */
enum class TileFormat(val key: String, val vector: Boolean) {
    PBF("pbf", true),
    PNG("png", false),
    JPG("jpg", false),
    WEBP("webp", false),
    ;

    companion object {
        fun fromMetadata(value: String?): TileFormat? = when (value?.trim()?.lowercase()) {
            "pbf", "mvt" -> PBF
            "png" -> PNG
            "jpg", "jpeg" -> JPG
            "webp" -> WEBP
            else -> null
        }
    }
}

/** When the imported package replaces the online map. */
enum class OfflineMapUse { WHEN_OFFLINE, ALWAYS }

/** A user-supplied MBTiles package stored inside the app (never downloaded in bulk from a public tile service). */
data class OfflinePackage(
    val id: String,
    val name: String,
    val description: String?,
    /** Attribution from the package metadata; shown on the map while the package is used. */
    val attribution: String?,
    val format: TileFormat,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: BoundingBox?,
    val sizeBytes: Long,
    val importedAt: Long,
)

/** Raw facts read from an MBTiles file (SQLite) before validation. */
data class MbtilesFacts(
    val metadata: Map<String, String>,
    val hasTilesTable: Boolean,
    val tileZoomRange: IntRange?,
    /** First bytes of one tile, used to check that the data matches the declared format. */
    val sampleTile: ByteArray?,
    val fileSizeBytes: Long,
    val fallbackName: String,
) {
    override fun equals(other: Any?): Boolean = other is MbtilesFacts && metadata == other.metadata &&
        hasTilesTable == other.hasTilesTable && tileZoomRange == other.tileZoomRange &&
        sampleTile.contentEquals(other.sampleTile) && fileSizeBytes == other.fileSizeBytes && fallbackName == other.fallbackName

    override fun hashCode(): Int = metadata.hashCode()
}

sealed interface MbtilesCheck {
    data class Valid(
        val name: String,
        val description: String?,
        val attribution: String?,
        val format: TileFormat,
        val minZoom: Int,
        val maxZoom: Int,
        val bounds: BoundingBox?,
    ) : MbtilesCheck

    data class Invalid(val problems: List<String>) : MbtilesCheck
}
