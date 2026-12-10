package com.astramaps.app.data.packs

import btools.mapaccess.Rd5DiffTool
import com.astramaps.app.data.local.entity.InstalledPackEntity
import com.astramaps.app.data.local.entity.InstalledRoutingCellEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The Phase 6 pack-manager decisions, against real files and a real digest
 * implementation: verified atomic install, the SHA-256 failure path, the
 * `.df5` delta update (delta built with BRouter's own `diff2files`, applied
 * with `recoverFromDelta`), the expired-delta and MD5-drift fallbacks, and
 * deletion.
 *
 * The rd5 payloads here are fabricated — a 200-byte file index header (the
 * same shape `PhysicalFile.checkVersionIntegrity` reads, with the read version
 * in the top 16 bits of the first long) plus one data subfile. They are not
 * routable graphs, but the installer never routes: it hashes, renames and
 * version-checks, and the delta roundtrip exercises BRouter's real diff code.
 */
class PackManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: File
    private lateinit var packsDir: File
    private lateinit var routingDir: File

    private val fetches = mutableListOf<String>()

    private val repository = FakePackRepository()

    private lateinit var manager: PackManager

    private val cell = "E5_N50"

    /** The name BRouter derives for [cell] on disk. */
    private val diskCellFile = "W175_S40.rd5"

    @Before
    fun setUp() {
        server = temp.newFolder("server")
        packsDir = temp.newFolder("packs")
        routingDir = temp.newFolder("routing")
        fetches.clear()
        manager = PackManager(
            dirs = PackDirectories(packsDir, routingDir),
            repository = repository,
            fetcher = RecordingFetcher(FilePackFetcher(server), fetches),
        )
    }

    // ------------------------------------------------------------------ install

    @Test
    fun `install verifies every artifact, stores cells under BRouter's name and writes rows`() =
        runBlocking {
            val tiles = listOf(tile(1), tile(2), tile(3))
            val cellBytes = rd5(version = 11, tiles = tiles)
            publish("E5_N50.rd5", cellBytes)
            val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
            publish("lookups.dat", lookups)
            val brf = "# profile\n".toByteArray()
            publish("trekking.brf", brf)
            val map = "PMTiles-fixture".toByteArray()
            publish("map.pmtiles", map)
            val poi = "sqlite-fixture".toByteArray()
            publish("poi.db", poi)

            val pack = manager.install(manifest(cellBytes, lookups, brf, map, poi, version = "1.0.0"))

            val installedCell = File(routingDir, "segments/$diskCellFile")
            assertTrue("cell installed under BRouter's derived name", installedCell.isFile)
            assertTrue(cellBytes.contentEquals(installedCell.readBytes()))
            assertTrue(File(routingDir, "profiles/lookups.dat").isFile)
            assertTrue(File(routingDir, "profiles/trekking.brf").isFile)
            assertTrue(File(packsDir, "astra-de-01.pmtiles").isFile)
            assertTrue(File(packsDir, "astra-de-01.poi.db").isFile)
            assertFalse("no .part residue", File(routingDir, "segments/$diskCellFile.part").exists())

            val stored = repository.pack("astra-de-01")!!
            assertEquals("1.0.0", stored.version)
            assertEquals(11, stored.routingLookupVersion)
            assertEquals(
                cellBytes.size + lookups.size + brf.size + map.size + poi.size.toLong(),
                stored.totalBytes,
            )
            val cellRow = repository.cellsForPack("astra-de-01").single()
            assertEquals(cell, cellRow.cellName)
            assertEquals(diskCellFile, File(cellRow.filePath).name)
            assertEquals(11, cellRow.readVersion)
            assertEquals(md5(cellBytes), cellRow.md5)
            assertEquals(pack.packId, stored.packId)
        }

    @Test
    fun `a sha256 mismatch deletes the partial file and installs nothing`() = runBlocking {
        val cellBytes = rd5(version = 11, tiles = listOf(tile(1)))
        publish("E5_N50.rd5", cellBytes)

        val manifest = manifest(
            rd5Bytes = cellBytes,
            lookupsBytes = ByteArray(0),
            brfBytes = null,
            mapBytes = null,
            poiBytes = null,
            version = "1.0.0",
        ).let {
            it.copy(artifacts = it.artifacts.map { a -> if (a.id == "rd5") a.copy(sha256 = "00".repeat(32)) else a })
        }

        try {
            manager.install(manifest)
            throw AssertionError("expected the sha mismatch to fail the install")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("sha256 mismatch"))
        }

        assertFalse(File(routingDir, "segments/$diskCellFile").exists())
        assertFalse(File(routingDir, "segments/$diskCellFile.part").exists())
        assertNull(repository.pack("astra-de-01"))
    }

    @Test
    fun `install is idempotent - current artifacts are not downloaded again`() = runBlocking {
        val cellBytes = rd5(version = 11, tiles = listOf(tile(1)))
        publish("E5_N50.rd5", cellBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)
        val map = "PMTiles-fixture".toByteArray()
        publish("map.pmtiles", map)
        val manifest = manifest(cellBytes, lookups, brfBytes = null, mapBytes = map, poiBytes = null, version = "1.0.0")

        manager.install(manifest)
        val fetchesAfterFirst = fetches.size
        assertTrue(fetchesAfterFirst > 0)

        manager.install(manifest)
        assertEquals(fetchesAfterFirst, fetches.size)
        assertTrue("cell survived", File(routingDir, "segments/$diskCellFile").isFile)
    }

    // ------------------------------------------------------------------ delta update

    @Test
    fun `a published delta updates the cell without a full download`() = runBlocking {
        val (oldBytes, newBytes, deltaBytes) = deltaScenario()
        installVersion1(oldBytes)
        publish("brouter/segments4/diff/$cell/${md5(oldBytes)}.df5", deltaBytes)
        publish("E5_N50.rd5", newBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)

        val outcome = manager.update(manifestVersion2(newBytes, lookups))

        val updated = outcome as UpdateOutcome.Updated
        assertEquals(1, updated.cellsByDelta)
        assertEquals(0, updated.cellsFullDownload)
        assertFalse("the delta was used, the full cell was not fetched", fetched("E5_N50.rd5"))

        val cellFile = File(routingDir, "segments/$diskCellFile")
        assertTrue(newBytes.contentEquals(cellFile.readBytes()))
        assertEquals(md5(newBytes), repository.cellsForPack("astra-de-01").single().md5)
        assertFalse("delta cleaned up", File(packsDir, "$cell-${md5(oldBytes)}.df5").exists())
    }

    @Test
    fun `an expired delta (404) falls back to a full download`() = runBlocking {
        val (oldBytes, newBytes, _) = deltaScenario()
        installVersion1(oldBytes)
        publish("E5_N50.rd5", newBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)

        val outcome = manager.update(manifestVersion2(newBytes, lookups))

        val updated = outcome as UpdateOutcome.Updated
        assertEquals(0, updated.cellsByDelta)
        assertEquals(1, updated.cellsFullDownload)
        assertTrue(fetched("E5_N50.rd5"))
        assertTrue(newBytes.contentEquals(File(routingDir, "segments/$diskCellFile").readBytes()))
    }

    @Test
    fun `a delta that recovers to the wrong md5 falls back to a full download`() = runBlocking {
        val (oldBytes, newBytes, _) = deltaScenario()
        installVersion1(oldBytes)
        publish("E5_N50.rd5", newBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)

        // A delta that recovers *something*, but not the manifest's cell: the
        // recovered file's md5 must disagree, and the manager must fall back.
        val wrongTarget = rd5(version = 13, tiles = listOf(tile(1), tile(2), tile(3)))
        val wrongDelta = ByteArrayOutputStream()
        Rd5DiffTool.diff2files(oldFile(oldBytes), write("wrong-target.rd5", wrongTarget), write("wrong.df5", null))
        publish("brouter/segments4/diff/$cell/${md5(oldBytes)}.df5", wrongDelta.toByteArray())

        val outcome = manager.update(manifestVersion2(newBytes, lookups))

        val updated = outcome as UpdateOutcome.Updated
        assertEquals(0, updated.cellsByDelta)
        assertEquals(1, updated.cellsFullDownload)
        assertTrue(newBytes.contentEquals(File(routingDir, "segments/$diskCellFile").readBytes()))
    }

    // ------------------------------------------------------------------ delete

    @Test
    fun `delete removes the payloads and the rows`() = runBlocking {
        val cellBytes = rd5(version = 11, tiles = listOf(tile(1)))
        publish("E5_N50.rd5", cellBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)
        val map = "PMTiles-fixture".toByteArray()
        publish("map.pmtiles", map)
        manager.install(manifest(cellBytes, lookups, brfBytes = null, mapBytes = map, poiBytes = null, version = "1.0.0"))
        assertTrue(File(routingDir, "segments/$diskCellFile").isFile)

        manager.delete("astra-de-01")

        assertFalse("cell file gone", File(routingDir, "segments/$diskCellFile").exists())
        assertFalse("map file gone", File(packsDir, "astra-de-01.pmtiles").exists())
        assertNull(repository.pack("astra-de-01"))
        assertTrue("shared routing support stays", File(routingDir, "profiles/lookups.dat").isFile)
    }

    // ------------------------------------------------------------------ helpers

    private fun fetched(urlEndsWith: String) = fetches.any { it.endsWith(urlEndsWith) }

    private fun installVersion1(oldBytes: ByteArray) = runBlocking {
        publish("E5_N50.rd5", oldBytes)
        val lookups = "---lookupversion:11\n---minorversion:2\n".toByteArray()
        publish("lookups.dat", lookups)
        val map = "PMTiles-fixture-v1".toByteArray()
        publish("map.pmtiles", map)
        manager.install(manifest(oldBytes, lookups, brfBytes = null, mapBytes = map, poiBytes = null, version = "1.0.0"))
        fetches.clear()
    }

    private fun deltaScenario(): Triple<ByteArray, ByteArray, ByteArray> {
        val tiles = listOf(tile(1), tile(2), tile(3))
        val oldBytes = rd5(version = 11, tiles = tiles)
        val newBytes = rd5(version = 12, tiles = tiles)
        val old = write("delta-old.rd5", oldBytes)
        val new = write("delta-new.rd5", newBytes)
        val delta = write("delta.df5", null)
        Rd5DiffTool.diff2files(old, new, delta)
        assertTrue("the delta is a real file", delta.length() > 0)
        return Triple(oldBytes, newBytes, delta.readBytes())
    }

    private fun oldFile(bytes: ByteArray): File = write("recover-base.rd5", bytes)

    private fun write(name: String, bytes: ByteArray?): File {
        val file = File(temp.root, name)
        bytes?.let { file.writeBytes(it) }
        return file
    }

    private fun publish(relativeUrl: String, bytes: ByteArray) {
        val file = File(server, relativeUrl)
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }

    private fun manifest(
        rd5Bytes: ByteArray,
        lookupsBytes: ByteArray,
        brfBytes: ByteArray?,
        mapBytes: ByteArray?,
        poiBytes: ByteArray?,
        version: String,
        readVersion: Int = 11,
    ): PackManifest {
        val artifacts = buildList {
            add(
                PackArtifact(
                    id = "rd5",
                    url = "E5_N50.rd5",
                    size = rd5Bytes.size.toLong(),
                    sha256 = sha256(rd5Bytes),
                    cells = listOf(cell),
                    readVersion = readVersion,
                    md5 = md5(rd5Bytes),
                ),
            )
            add(
                PackArtifact(
                    id = "lookups",
                    url = "lookups.dat",
                    size = lookupsBytes.size.toLong(),
                    sha256 = sha256(lookupsBytes),
                    lookupVersion = 11,
                    minorVersion = 2,
                ),
            )
            if (brfBytes != null) {
                add(PackArtifact(id = "brf", url = "trekking.brf", size = brfBytes.size.toLong(), sha256 = sha256(brfBytes)))
            }
            if (mapBytes != null) {
                add(PackArtifact(id = "map", url = "map.pmtiles", size = mapBytes.size.toLong(), sha256 = sha256(mapBytes)))
            }
            if (poiBytes != null) {
                add(PackArtifact(id = "poi", url = "poi.db", size = poiBytes.size.toLong(), sha256 = sha256(poiBytes)))
            }
        }
        return PackManifest(
            packId = "astra-de-01",
            version = version,
            schemaVersion = "1.0.0",
            osmBuildDate = "2026-10-20",
            bbox = listOf(13.08, 52.33, 13.76, 52.68),
            artifacts = artifacts,
        )
    }

    private fun manifestVersion2(newBytes: ByteArray, lookups: ByteArray): PackManifest =
        manifest(
            newBytes,
            lookups,
            brfBytes = null,
            mapBytes = null,
            poiBytes = null,
            version = "2.0.0",
            readVersion = 12,
        )

    /**
     * A fabricated rd5: 25-long file index (read version in the top 16 bits of
     * the first long, absolute end offsets in the low 48), then subfile 0's
     * 4096-byte position index and its tiles. Subfiles 1-24 are empty, which
     * is all `diff2files` and `recoverFromDelta` need to stay on their
     * raw-copy paths.
     */
    private fun rd5(version: Int, tiles: List<ByteArray>): ByteArray {
        require(tiles.all { it.size == tiles[0].size }) { "uniform tile sizes keep the fabrication simple" }
        val tileSize = tiles[0].size
        val end = 200 + 4096 + tiles.sumOf { it.size }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeLong((version.toLong() shl 48) or end.toLong())
            repeat(24) { data.writeLong(0L) }
            var offset = 4096
            repeat(1024) { i ->
                offset = if (i < tiles.size) 4096 + (i + 1) * tileSize else offset
                data.writeInt(offset)
            }
            tiles.forEach { data.write(it) }
        }
        return out.toByteArray()
    }

    private fun tile(seed: Int) = ByteArray(16) { i -> (seed * 31 + i).toByte() }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun md5(bytes: ByteArray) =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private class RecordingFetcher(
        private val delegate: PackFetcher,
        private val record: MutableList<String>,
    ) : PackFetcher {

        override suspend fun fetchBytes(url: String): ByteArray {
            record.add(url)
            return delegate.fetchBytes(url)
        }

        override suspend fun fetchToFile(url: String, destination: File) {
            record.add(url)
            delegate.fetchToFile(url, destination)
        }
    }

    private class FakePackRepository : PackRepository {

        val packs = mutableMapOf<String, InstalledPackEntity>()

        val cells = mutableMapOf<String, InstalledRoutingCellEntity>()

        override suspend fun pack(packId: String): InstalledPackEntity? = packs[packId]

        override suspend fun cellsForPack(packId: String): List<InstalledRoutingCellEntity> =
            cells.values.filter { it.packId == packId }

        override suspend fun replacePack(pack: InstalledPackEntity, cells: List<InstalledRoutingCellEntity>) {
            this.cells.keys.removeAll { it.startsWith(pack.packId) }
            packs[pack.packId] = pack
            cells.forEach { this.cells[cellKey(it)] = it }
        }

        override suspend fun upsertRoutingCell(cell: InstalledRoutingCellEntity) {
            cells[cellKey(cell)] = cell
        }

        override suspend fun deletePack(packId: String) {
            packs.remove(packId)
            cells.keys.removeAll { key -> cells[key]?.packId == packId }
        }

        private fun cellKey(cell: InstalledRoutingCellEntity) = "${cell.packId}/${cell.cellName}"
    }
}
