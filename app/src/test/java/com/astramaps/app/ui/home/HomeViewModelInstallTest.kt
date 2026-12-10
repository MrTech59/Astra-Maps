package com.astramaps.app.ui.home

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.astramaps.app.data.local.AstraDatabase
import com.astramaps.app.data.map.PackLocator
import com.astramaps.app.data.packs.FilePackFetcher
import com.astramaps.app.data.packs.PackDirectories
import com.astramaps.app.data.packs.PackManager
import com.astramaps.app.data.packs.RoomPackRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.MessageDigest

/**
 * The in-app install flow, end to end on the JVM: paste a manifest URL, the
 * [HomeViewModel] hands it to the real [PackManager] (fetch, size + SHA-256
 * verification, atomic renames, registry rows), and the pack shows up in the
 * installed list.
 *
 * The pack is served by a `FilePackFetcher` directory, exactly as
 * `PackManagerTest` does. The `.pmtiles` bytes satisfy the installer's
 * size/SHA-256 contract but not `PackLocator`'s archive-header validation,
 * so `mapPack` deliberately stays null and the state machine is proven in
 * isolation.
 *
 * Real dispatchers throughout: `PackManager` hops to `Dispatchers.IO`
 * internally, so the tests poll the state flow with a timeout instead of
 * trying to advance virtual time past real file I/O.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeViewModelInstallTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: AstraDatabase
    private lateinit var server: File
    private lateinit var packsDir: File
    private lateinit var routingDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AstraDatabase::class.java,
        ).allowMainThreadQueries().build()
        server = temp.newFolder("server")
        packsDir = temp.newFolder("packs")
        routingDir = temp.newFolder("routing")
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(): HomeViewModel {
        val manager = PackManager(
            dirs = PackDirectories(packsDir, routingDir),
            repository = RoomPackRepository(database.packDao()),
            fetcher = FilePackFetcher(server),
        )
        return HomeViewModel(
            packDao = database.packDao(),
            packLocator = PackLocator(ApplicationProvider.getApplicationContext()),
            packManager = manager,
        )
    }

    private fun publish(name: String, bytes: ByteArray) {
        File(server, name).writeBytes(bytes)
    }

    private fun manifestJson(): String {
        val tiles = "FAKE_PMTILES".toByteArray()
        val poi = "FAKE_POI".toByteArray()
        publish("astra-test-1.0.0.pmtiles", tiles)
        publish("astra-test-1.0.0.poi.db", poi)
        val hex = { hash: ByteArray -> hash.joinToString("") { "%02x".format(it) } }
        val tilesHash = hex(MessageDigest.getInstance("SHA-256").digest(tiles))
        val poiHash = hex(MessageDigest.getInstance("SHA-256").digest(poi))
        return """
        {
          "pack_id": "astra-test",
          "version": "1.0.0",
          "schema_version": "1.0.0",
          "osm_build_date": "2026-12-09",
          "bbox": [13.0, 52.0, 13.8, 52.7],
          "artifacts": [
            {
              "id": "map",
              "url": "http://packs.test/astra-test-1.0.0.pmtiles",
              "size": ${tiles.size},
              "sha256": "$tilesHash"
            },
            {
              "id": "poi",
              "url": "http://packs.test/astra-test-1.0.0.poi.db",
              "size": ${poi.size},
              "sha256": "$poiHash"
            }
          ]
        }
        """.trimIndent()
    }

    @Test
    fun installRegistersThePackAndClearsTheState() = runBlocking {
        publish("astra-test-1.0.0.manifest.json", manifestJson().toByteArray())
        val model = viewModel()

        model.installPack("http://packs.test/astra-test-1.0.0.manifest.json")
        withTimeout(15_000) {
            model.installState.first { it == HomeViewModel.InstallState.Idle }
        }

        assertEquals(
            listOf("astra-test"),
            database.packDao().allPacks().first().map { it.packId },
        )
        assertTrue(File(packsDir, "astra-test.pmtiles").isFile)
        assertTrue(File(packsDir, "astra-test.poi.db").isFile)
        Unit
    }

    @Test
    fun aBadManifestUrlFailsWithAMessageAndInstallsNothing() = runBlocking {
        val model = viewModel()

        model.installPack("http://packs.test/no-such.manifest.json")
        withTimeout(15_000) {
            model.installState.first { it is HomeViewModel.InstallState.Failure }
        }

        val failure = model.installState.value as HomeViewModel.InstallState.Failure
        assertTrue(failure.message.isNotBlank())
        assertTrue(database.packDao().allPacks().first().isEmpty())
        packsDir.listFiles()?.forEach { file ->
            assertTrue("no residue expected, found ${file.name}", !file.name.endsWith(".part"))
        }
        Unit
    }
}
