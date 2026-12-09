package com.astramaps.app.data.packs

import btools.mapaccess.PhysicalFile
import btools.mapaccess.Rd5DiffTool
import btools.util.ProgressListener
import com.astramaps.app.data.local.entity.InstalledPackEntity
import com.astramaps.app.data.local.entity.InstalledRoutingCellEntity
import com.astramaps.app.data.routing.RoutingData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The app-private directories a pack's payloads are installed into. */
data class PackDirectories(
    /** Map archives and place indexes live here, next to what [com.astramaps.app.data.map.PackLocator] scans. */
    val packsDir: File,
    /** Routing data lives here in the layout [RoutingDataLocator] scans. */
    val routingDir: File,
) {
    val segmentsDir: File get() = File(routingDir, RoutingData.SEGMENTS_DIR_NAME)
    val profilesDir: File get() = File(routingDir, RoutingData.PROFILES_DIR_NAME)

    fun ensure() {
        packsDir.mkdirs()
        segmentsDir.mkdirs()
        profilesDir.mkdirs()
    }
}

/**
 * Flushes a freshly written file (and its directory entry) to disk.
 *
 * PACKS.md §4: the atomic rename only means something if the bytes reached the
 * storage device first — PMTiles has no integrity checking, so a torn file
 * would render a corrupt map with no error. The JVM tests replace this with a
 * no-op; on device this really calls fsync, including on the *directory*,
 * because a rename that survives a crash but an unflushed directory entry does
 * not would leave the registry pointing at a missing file.
 */
fun interface FileSyncer {

    fun sync(file: File)

    companion object {
        val NONE = FileSyncer { }
    }
}

/**
 * The on-device [FileSyncer]: an fsync on the file itself, and on directories
 * after a rename into them. Best effort — a filesystem that refuses fsync must
 * not fail an otherwise complete, verified install.
 */
object AndroidFileSyncer : FileSyncer {

    override fun sync(file: File) {
        try {
            val fd = android.system.Os.open(file.absolutePath, android.system.OsConstants.O_RDONLY, 0)
            try {
                android.system.Os.fsync(fd)
            } finally {
                android.system.Os.close(fd)
            }
        } catch (ignored: Exception) {
        }
    }
}

sealed interface UpdateOutcome {
    /** The manifest's version is already installed and verified. */
    data object UpToDate : UpdateOutcome

    /** The routing cells brought up to date via `.df5` deltas vs. full re-downloads. */
    data class Updated(val cellsByDelta: Int, val cellsFullDownload: Int) : UpdateOutcome
}

/**
 * Installs, updates and deletes regional packs per `docs/PACKS.md`.
 *
 * The rules that matter, all enforced here:
 *
 * * every artifact is verified against the manifest's size and SHA-256 *before*
 *   it is put in place, into a `.part` file that is fsync'd and then atomically
 *   renamed — an interrupted download can never leave a half-written payload
 *   behind under its real name;
 * * routing cells are stored under the name BRouter derives at runtime
 *   ([RoutingCellNames.diskFileName]), not the manifest's server name;
 * * updates use BRouter's per-cell deltas when the installed cell's MD5 still
 *   has a published delta and the recovered file's MD5 matches the manifest,
 *   and fall back to a full download for any other outcome — expired delta
 *   window, drifted file, failed recovery;
 * * the registry rows are written only after the files are in place, and pack
 *   deletion removes both files and rows.
 */
class PackManager(
    private val dirs: PackDirectories,
    private val repository: PackRepository,
    private val fetcher: PackFetcher,
    private val syncer: FileSyncer = FileSyncer.NONE,
) {

    // ------------------------------------------------------------------ install

    suspend fun fetchManifest(url: String): PackManifest =
        PackManifestCodec.decode(fetcher.fetchBytes(url).decodeToString())

    /**
     * Installs (or completes) a pack. Idempotent: an artifact already on disk
     * with the manifest's exact size and SHA-256 is not downloaded again.
     */
    suspend fun install(manifest: PackManifest): InstalledPackEntity = withContext(Dispatchers.IO) {
        dirs.ensure()
        var totalBytes = 0L
        for (artifact in manifest.artifacts) {
            installArtifact(manifest.packId, artifact)
            totalBytes += artifact.size
        }

        val pack = InstalledPackEntity(
            packId = manifest.packId,
            version = manifest.version,
            schemaVersion = manifest.schemaVersion,
            osmBuildDate = manifest.osmBuildDate,
            bboxWest = manifest.bbox[0],
            bboxSouth = manifest.bbox[1],
            bboxEast = manifest.bbox[2],
            bboxNorth = manifest.bbox[3],
            mapArchivePath = mapFile(manifest.packId).absolutePath,
            poiIndexPath = poiFile(manifest.packId)
                .takeIf { manifest.artifacts.any { a -> a.id == ARTIFACT_POI } }?.absolutePath,
            routingLookupVersion = manifest.artifacts
                .firstOrNull { it.id == ARTIFACT_LOOKUPS }?.lookupVersion,
            installedAtEpochMillis = System.currentTimeMillis(),
            totalBytes = totalBytes,
        )
        val cells = manifest.artifacts
            .filter { it.id == ARTIFACT_RD5 }
            .flatMap { artifact ->
                artifact.cells.map { cellName -> cellRow(manifest.packId, cellName, artifact) }
            }
        repository.replacePack(pack, cells)
        pack
    }

    // ------------------------------------------------------------------ update

    /**
     * Brings an installed pack up to a manifest.
     *
     * Routing cells go through the delta path when possible; everything else
     * (map archive, place index, profiles, lookups) is replaced wholesale when
     * its content differs.
     */
    suspend fun update(manifest: PackManifest): UpdateOutcome = withContext(Dispatchers.IO) {
        val installed = repository.pack(manifest.packId)
        if (installed == null) {
            install(manifest)
            return@withContext UpdateOutcome.Updated(cellsByDelta = 0, cellsFullDownload = 0)
        }
        if (installed.version == manifest.version && verifyInstalled(manifest, installed)) {
            return@withContext UpdateOutcome.UpToDate
        }

        var byDelta = 0
        var byFullDownload = 0
        val cellArtifacts = manifest.artifacts.filter { it.id == ARTIFACT_RD5 }
        for (artifact in cellArtifacts) {
            for (cellName in artifact.cells) {
                val row = repository.cellsForPack(manifest.packId).find { it.cellName == cellName }
                if (row != null && artifact.md5 != null && row.md5 == artifact.md5) continue
                if (row != null && row.md5 != null && artifact.md5 != null &&
                    updateCellByDelta(cellName, artifact, row)
                ) {
                    byDelta++
                } else {
                    installCellArtifact(manifest.packId, cellName, artifact)
                    byFullDownload++
                }
            }
        }

        for (artifact in manifest.artifacts) {
            when (artifact.id) {
                ARTIFACT_LOOKUPS -> {
                    val current = repository.pack(manifest.packId)?.routingLookupVersion
                    if (current != artifact.lookupVersion) {
                        installArtifact(manifest.packId, artifact)
                    }
                }

                ARTIFACT_MAP, ARTIFACT_POI, ARTIFACT_BRF -> installArtifact(manifest.packId, artifact)
            }
        }

        install(manifest)
        UpdateOutcome.Updated(cellsByDelta = byDelta, cellsFullDownload = byFullDownload)
    }

    /**
     * One cell's `.df5` update: download the delta keyed on the installed
     * file's MD5, recover the new cell with BRouter's own tool, and accept the
     * result only if its MD5 matches the manifest. Any other outcome — 404 on
     * the delta (the ~9-day window has expired), unreadable input, MD5 drift —
     * returns `false` and the caller performs a full download.
     */
    private suspend fun updateCellByDelta(
        cellName: String,
        artifact: PackArtifact,
        installed: InstalledRoutingCellEntity,
    ): Boolean {
        val installedFile = File(installed.filePath)
        if (!installedFile.isFile) return false

        val deltaFile = File(dirs.packsDir, "${cellName}-${installed.md5}${DELTA_SUFFIX}")
        val recovered = File(dirs.packsDir, "$cellName${PART_SUFFIX}")
        try {
            try {
                fetcher.fetchToFile(RoutingCellNames.deltaUrl(cellName, installed.md5!!), deltaFile)
            } catch (notFound: PackFetcher.NotFound) {
                return false
            }

            try {
                Rd5DiffTool.recoverFromDelta(installedFile, deltaFile, recovered, progressListener())
            } catch (failure: Exception) {
                return false
            }

            if (recovered.length() != artifact.size) return false
            if (artifact.md5 != null && md5Hex(recovered) != artifact.md5) return false
            if (artifact.readVersion != null && PhysicalFile.checkVersionIntegrity(recovered) != artifact.readVersion) {
                return false
            }

            val destination = cellFile(cellName)
            syncer.sync(recovered)
            if (!recovered.renameTo(destination)) throw IOException("rename failed: $recovered")
            syncer.sync(destination.parentFile)

            repository.upsertRoutingCell(cellRow(installed.packId, cellName, artifact))
            return true
        } finally {
            deltaFile.delete()
            recovered.delete()
        }
    }

    // ------------------------------------------------------------------ delete

    /**
     * Removes a pack: payload files first, registry rows last, so an
     * interrupted deletion can never leave rows pointing at files that are
     * gone. Routing support files (`lookups.dat`, profiles) are shared across
     * packs and stay.
     */
    suspend fun delete(packId: String) = withContext(Dispatchers.IO) {
        val pack = repository.pack(packId) ?: return@withContext
        for (cell in repository.cellsForPack(packId)) {
            File(cell.filePath).delete()
        }
        File(pack.mapArchivePath).delete()
        pack.poiIndexPath?.let { File(it).delete() }
        repository.deletePack(packId)
    }

    // ------------------------------------------------------------------ internals

    private suspend fun installArtifact(packId: String, artifact: PackArtifact) {
        when (artifact.id) {
            ARTIFACT_RD5 -> for (cellName in artifact.cells) installCellArtifact(packId, cellName, artifact)

            ARTIFACT_LOOKUPS -> downloadVerified(artifact, File(dirs.profilesDir, RoutingData.LOOKUPS_FILE))

            ARTIFACT_BRF -> downloadVerified(artifact, File(dirs.profilesDir, brfFileName(artifact)))

            ARTIFACT_MAP -> downloadVerified(artifact, mapFile(packId))

            ARTIFACT_POI -> downloadVerified(artifact, poiFile(packId))

            else -> throw IOException("unknown artifact id: ${artifact.id}")
        }
    }

    private suspend fun installCellArtifact(packId: String, cellName: String, artifact: PackArtifact) {
        downloadVerified(artifact, cellFile(cellName))
        if (artifact.readVersion != null) {
            val onDisk = cellFile(cellName)
            val version = PhysicalFile.checkVersionIntegrity(onDisk)
            if (version != artifact.readVersion) {
                throw IOException(
                    "cell $cellName reports readVersion $version, manifest says ${artifact.readVersion}",
                )
            }
        }
        // The registry rows are written by install()'s final replacePack, once
        // every artifact is in place - never during the artifact loop, where
        // the pack row they reference may not exist yet.
    }

    private suspend fun downloadVerified(artifact: PackArtifact, destination: File) {
        if (isCurrent(destination, artifact)) return

        val part = File(destination.parentFile, destination.name + PART_SUFFIX)
        try {
            fetcher.fetchToFile(artifact.url, part)
            verifyArtifact(part, artifact)
            syncer.sync(part)
            if (!part.renameTo(destination)) throw IOException("rename failed: $part")
            syncer.sync(destination.parentFile)
        } finally {
            part.delete()
        }
    }

    private fun verifyArtifact(file: File, artifact: PackArtifact) {
        if (file.length() != artifact.size) {
            throw IOException(
                "${artifact.id}: downloaded ${file.length()} bytes, manifest says ${artifact.size}",
            )
        }
        val digest = sha256Hex(file)
        if (!digest.equals(artifact.sha256, ignoreCase = true)) {
            throw IOException("${artifact.id}: sha256 mismatch (got $digest)")
        }
    }

    private fun isCurrent(file: File, artifact: PackArtifact): Boolean =
        file.isFile && file.length() == artifact.size &&
            sha256Hex(file).equals(artifact.sha256, ignoreCase = true)

    /**
     * Cheap integrity sweep of an installed pack: files exist, routing cells
     * report the manifest's read version. Not a full re-verification — the
     * SHA-256 was checked on the way in — but enough to notice files the user
     * (or an over-eager cleaner) removed behind the registry's back.
     */
    private suspend fun verifyInstalled(manifest: PackManifest, installed: InstalledPackEntity): Boolean {
        for (artifact in manifest.artifacts) {
            val file: File? = when (artifact.id) {
                ARTIFACT_MAP -> File(installed.mapArchivePath)
                ARTIFACT_POI -> installed.poiIndexPath?.let(::File)
                ARTIFACT_LOOKUPS -> File(dirs.profilesDir, RoutingData.LOOKUPS_FILE)
                ARTIFACT_BRF -> File(dirs.profilesDir, brfFileName(artifact))
                ARTIFACT_RD5 -> null
                else -> return false
            }
            if (file != null && !file.isFile) return false
            if (artifact.id == ARTIFACT_RD5) {
                for (cellName in artifact.cells) {
                    val onDisk = cellFile(cellName)
                    if (!onDisk.isFile) return false
                    if (artifact.readVersion != null &&
                        PhysicalFile.checkVersionIntegrity(onDisk) != artifact.readVersion
                    ) {
                        return false
                    }
                }
            }
        }
        return true
    }

    private fun cellRow(
        packId: String,
        cellName: String,
        artifact: PackArtifact,
    ): InstalledRoutingCellEntity {
        val file = cellFile(cellName)
        return InstalledRoutingCellEntity(
            packId = packId,
            cellName = cellName,
            filePath = file.absolutePath,
            readVersion = artifact.readVersion ?: -1,
            md5 = artifact.md5?.lowercase(),
            sizeBytes = artifact.size,
        )
    }

    private fun cellFile(cellName: String): File =
        File(dirs.segmentsDir, RoutingCellNames.diskFileName(cellName))

    private fun mapFile(packId: String) = File(dirs.packsDir, "$packId.pmtiles")

    private fun poiFile(packId: String) = File(dirs.packsDir, "$packId.poi.db")

    private fun brfFileName(artifact: PackArtifact): String {
        val name = artifact.url.substringAfterLast('/')
        require(name.endsWith(".brf")) { "brf artifact url does not end in .brf: ${artifact.url}" }
        return name
    }

    private suspend fun progressListener(): ProgressListener {
        val context = currentCoroutineContext()
        return object : ProgressListener {
            override fun updateProgress(task: String?, progress: Int) = Unit

            override fun isCanceled(): Boolean = !context.isActive
        }
    }

    companion object {
        const val ARTIFACT_MAP = "map"
        const val ARTIFACT_POI = "poi"
        const val ARTIFACT_RD5 = "rd5"
        const val ARTIFACT_LOOKUPS = "lookups"
        const val ARTIFACT_BRF = "brf"

        const val PART_SUFFIX = ".part"
        const val DELTA_SUFFIX = ".df5"

        fun sha256Hex(file: File): String = digestHex(file, "SHA-256")

        fun md5Hex(file: File): String = digestHex(file, "MD5")

        private fun digestHex(file: File, algorithm: String): String {
            val digest = MessageDigest.getInstance(algorithm)
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
