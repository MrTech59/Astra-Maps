package com.astramaps.app.data.packs

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.data.local.AstraDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * The Phase 6 pack install proof, on a real device against a real (in-memory)
 * Room database: manifest fetch, SHA-256 verification of every artifact,
 * atomic install under BRouter's derived cell name, registry rows, the
 * up-to-date no-op, and deletion.
 *
 * The "server" is a directory in the test app's own cache, assembled from the
 * pushed routing fixture (`/data/local/tmp/astra-routing`); `FilePackFetcher`
 * serves it exactly as GitHub Releases would serve production packs. The cell
 * is published as `E5_N50`, whose derived disk name `W175_S40.rd5` cannot
 * collide with `RouteSmokeTest`'s `W170_S40.rd5` — the bytes are the real
 * E10_N50 graph, whose header carries readVersion 11 the installer must
 * confirm against the manifest.
 *
 * Runs inside the offline acceptance harness (airplane mode): no step here
 * touches the network.
 */
@RunWith(AndroidJUnit4::class)
class PackInstallTest {

    private lateinit var database: AstraDatabase
    private lateinit var manager: PackManager
    private lateinit var serverRoot: File
    private lateinit var packsDir: File
    private lateinit var routingDir: File

    private val targetContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        requireOfflineOrSkip()

        serverRoot = File(targetContext.cacheDir, "pack-server").apply {
            deleteRecursively()
            mkdirs()
        }
        packsDir = File(targetContext.filesDir, "packs")
        routingDir = File(targetContext.filesDir, "routing")

        database = Room.inMemoryDatabaseBuilder(targetContext, AstraDatabase::class.java).build()
        manager = PackManager(
            dirs = PackDirectories(packsDir, routingDir),
            repository = RoomPackRepository(database.packDao()),
            fetcher = FilePackFetcher(serverRoot),
        )
    }

    @After
    fun tearDown() {
        database.close()
        serverRoot.deleteRecursively()
        File(routingDir, "segments/W175_S40.rd5").delete()
        File(packsDir, "astra-de-01.pmtiles").delete()
        File(packsDir, "astra-de-01.poi.db").delete()
        File(packsDir, "astra-de-01.pmtiles.part").delete()
        File(packsDir, "astra-de-01.poi.db.part").delete()
    }

    @Test
    fun installVerifyUpdateAndDeleteAPackEndToEnd() = runBlocking {
        val manifest = publishPackFixture()

        val decoded = PackManifestCodec.decode(File(serverRoot, "manifest.json").readText())
        assertEquals("astra-de-01", decoded.packId)
        assertEquals(manifest, decoded)

        manager.install(manifest)

        val pack = database.packDao().pack("astra-de-01")
        assertNotNull("install recorded the pack row", pack)
        assertEquals("1.0.0", pack!!.version)
        assertEquals(11, pack.routingLookupVersion)
        assertEquals(File(packsDir, "astra-de-01.pmtiles").absolutePath, pack.mapArchivePath)

        val cell = database.packDao().cellsForPack("astra-de-01").single()
        assertEquals("E5_N50", cell.cellName)
        assertEquals(11, cell.readVersion)
        assertEquals(manifest.artifacts.first { it.id == "rd5" }.md5, cell.md5)

        val installedCell = File(cell.filePath)
        assertTrue("cell installed under BRouter's derived name: ${installedCell.name}", installedCell.isFile)
        assertEquals(manifest.artifacts.first { it.id == "rd5" }.size, installedCell.length())
        assertTrue("map archive in place", File(pack.mapArchivePath).isFile)
        assertFalse(
            "no .part residue",
            File(routingDir, "segments/W175_S40.rd5.part").exists(),
        )

        assertEquals(UpdateOutcome.UpToDate, manager.update(manifest))

        manager.delete("astra-de-01")
        assertFalse("cell file removed", installedCell.exists())
        assertFalse("map file removed", File(packsDir, "astra-de-01.pmtiles").exists())
        assertEquals(null, database.packDao().pack("astra-de-01"))
    }

    /**
     * Publishes the fixture pack: real routing-fixture bytes under the
     * `E5_N50` server name, dummies for map and place index, and a manifest
     * whose SHA-256s are computed from the actual bytes.
     */
    private fun publishPackFixture(): PackManifest {
        val fixture = File("/data/local/tmp/astra-routing")
        Assume.assumeTrue(
            "routing fixture not pushed: run scripts/run-offline-instrumented-tests.sh " +
                "(or the adb push commands in RouteSmokeTest's KDoc) first",
            File(fixture, "segments/W170_S40.rd5").isFile,
        )

        val cellBytes = File(fixture, "segments/W170_S40.rd5").readBytes()
        val lookupsBytes = File(fixture, "profiles/lookups.dat").readBytes()
        val brfBytes = File(fixture, "profiles/trekking.brf").readBytes()
        val mapBytes = "PMTiles v3 fixture payload for PackInstallTest".toByteArray()
        val poiBytes = "sqlite fixture payload for PackInstallTest".toByteArray()

        File(serverRoot, "E5_N50.rd5").writeBytes(cellBytes)
        File(serverRoot, "lookups.dat").writeBytes(lookupsBytes)
        File(serverRoot, "trekking.brf").writeBytes(brfBytes)
        File(serverRoot, "map.pmtiles").writeBytes(mapBytes)
        File(serverRoot, "poi.db").writeBytes(poiBytes)

        val manifest = PackManifest(
            packId = "astra-de-01",
            version = "1.0.0",
            schemaVersion = "1.0.0",
            osmBuildDate = "2026-10-20",
            bbox = listOf(13.08, 52.33, 13.76, 52.68),
            artifacts = listOf(
                PackArtifact(
                    id = "map",
                    url = "map.pmtiles",
                    size = mapBytes.size.toLong(),
                    sha256 = sha256(mapBytes),
                ),
                PackArtifact(
                    id = "poi",
                    url = "poi.db",
                    size = poiBytes.size.toLong(),
                    sha256 = sha256(poiBytes),
                ),
                PackArtifact(
                    id = "rd5",
                    url = "E5_N50.rd5",
                    size = cellBytes.size.toLong(),
                    sha256 = sha256(cellBytes),
                    cells = listOf("E5_N50"),
                    readVersion = 11,
                    md5 = md5(cellBytes),
                ),
                PackArtifact(
                    id = "lookups",
                    url = "lookups.dat",
                    size = lookupsBytes.size.toLong(),
                    sha256 = sha256(lookupsBytes),
                    lookupVersion = 11,
                    minorVersion = 2,
                ),
                PackArtifact(
                    id = "brf",
                    url = "trekking.brf",
                    size = brfBytes.size.toLong(),
                    sha256 = sha256(brfBytes),
                ),
            ),
        )
        File(serverRoot, "manifest.json").writeText(
            Json { encodeDefaults = true }.encodeToString(PackManifest.serializer(), manifest),
        )
        return manifest
    }

    private fun requireOfflineOrSkip() {
        val connectivity = targetContext.getSystemService(android.net.ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        if (active == null) return

        val detail = buildString {
            append("the device still has an active network (")
            append(connectivity.getNetworkCapabilities(active))
            append("); this test only proves something with the radios off.")
        }
        val strict = InstrumentationRegistry.getArguments()
            .getString("astra.requireOffline")
            .toBoolean()
        if (strict) {
            throw AssertionError(detail)
        } else {
            Assume.assumeTrue(detail, false)
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun md5(bytes: ByteArray) =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
}
