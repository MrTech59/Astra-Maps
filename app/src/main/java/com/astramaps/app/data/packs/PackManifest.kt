package com.astramaps.app.data.packs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The pack manifest, exactly as defined in `docs/PACKS.md` §2.
 *
 * Every artifact is content-addressed by SHA-256, so a downloaded file can be
 * verified before it is trusted, and an already-installed file can be
 * recognised as current without re-downloading it.
 */
@Serializable
data class PackManifest(
    @SerialName("pack_id") val packId: String,
    val version: String,
    @SerialName("schema_version") val schemaVersion: String,
    @SerialName("osm_build_date") val osmBuildDate: String,

    /** West, south, east, north, in degrees. */
    val bbox: List<Double>,
    val artifacts: List<PackArtifact>,
) {
    init {
        require(bbox.size == 4) { "bbox must be [west, south, east, north], was $bbox" }
    }

    fun artifact(id: String): PackArtifact? = artifacts.firstOrNull { it.id == id }
}

/**
 * One downloadable payload of a pack.
 *
 * The `url` is the location the artifact is fetched from; `cells`, `readVersion`,
 * `lookupVersion`, `minorVersion` and `md5` only exist on the artifacts they
 * describe (`rd5` and `lookups`). `md5` is the digest BRouter's delta scheme is
 * keyed on: it names the installed file a `.df5` delta transforms *from* and is
 * also what the recovered result must match before it replaces the cell.
 */
@Serializable
data class PackArtifact(
    val id: String,
    val url: String,
    val size: Long,
    @SerialName("sha256") val sha256: String,
    val cells: List<String> = emptyList(),
    @SerialName("read_version") val readVersion: Int? = null,
    @SerialName("lookup_version") val lookupVersion: Int? = null,
    @SerialName("minor_version") val minorVersion: Int? = null,
    val md5: String? = null,
)

object PackManifestCodec {

    /**
     * Unknown fields are the forward-compatibility mechanism for the manifest:
     * a new pack build can add an artifact field without breaking older
     * installs, so it must not fail parsing here.
     */
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(text: String): PackManifest = json.decodeFromString(text)
}
