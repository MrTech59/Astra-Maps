package com.astramaps.app.data.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Host-side tests for the [RouteProvider] seam.
 *
 * These run without Android and without a routing graph: a real `.rd5` cell is
 * 119 MB and is produced by BRouter's map creator, neither of which belongs in
 * the repo. What a fake cell *can* prove here is the error contract — a bad
 * profile, a missing profile and a version mismatch must all surface as
 * [RoutingException] with BRouter's own explanation, never as a raw
 * `btools.*` exception leaking through the seam.
 *
 * The real-graph proof is the Phase 4 instrumented smoke test
 * (`RouteSmokeTest`), which runs against the actual `E10_N50` cell in CI.
 */
class RouteProviderTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `profile resolves by name with or without the extension`() {
        val root = temp.newFolder("routing")
        installProfile(root, "trekking")
        val data = routingData(root)

        assertEquals(
            File(data.profilesDir, "trekking.brf").canonicalFile,
            data.profileFile("trekking").canonicalFile,
        )
        assertEquals(
            File(data.profilesDir, "trekking.brf").canonicalFile,
            data.profileFile("trekking.brf").canonicalFile,
        )
    }

    @Test
    fun `missing profile names the profiles that are installed`() {
        val root = temp.newFolder("routing")
        installProfile(root, "trekking")
        val data = routingData(root)

        try {
            data.profileFile("quiet")
            fail("expected RoutingException")
        } catch (e: RoutingException) {
            assertTrue(
                "message should name the installed profiles, was: ${e.message}",
                e.message!!.contains("trekking"),
            )
        }
    }

    @Test
    fun `lookup version check passes when lookups and cell agree`() {
        val root = temp.newFolder("routing")
        installProfile(root, "trekking")
        installCell(root, name = "E10_N50.rd5", cellVersion = 11)
        writeLookups(root, version = 11, minorVersion = 2)

        provider(root).verifyLookupVersionCompatibility()
    }

    @Test
    fun `lookup version mismatch names both sides`() {
        val root = temp.newFolder("routing")
        installProfile(root, "trekking")
        installCell(root, name = "E10_N50.rd5", cellVersion = 10)
        writeLookups(root, version = 11, minorVersion = 2)

        try {
            provider(root).verifyLookupVersionCompatibility()
            fail("expected RoutingException")
        } catch (e: RoutingException) {
            val message = requireNotNull(e.message)
            assertTrue("message should name lookups.dat's version, was: $message", message.contains("lookups.dat=11"))
            assertTrue("message should name the cell's version, was: $message", message.contains("E10_N50.rd5=10"))
        }
    }

    @Test
    fun `routing failure surfaces as RoutingException, not as a raw btools exception`() {
        val root = temp.newFolder("routing")
        installProfile(root, "trekking")
        installCell(root, name = "E10_N50.rd5", cellVersion = 11)
        writeLookups(root, version = 11, minorVersion = 2)

        try {
            // The fake cell carries a valid version header and no graph data,
            // so BRouter fails somewhere between segment open and track build.
            // Whatever it throws, the seam must translate it.
            provider(root).routeBlocking(
                start = GeoPoint(latitude = 52.5200, longitude = 13.4050),
                end = GeoPoint(latitude = 52.3989, longitude = 13.0647),
            )
            fail("expected RoutingException")
        } catch (e: RoutingException) {
            assertTrue(
                "message should not be empty, was: ${e.message}",
                !e.message.isNullOrBlank(),
            )
        }
    }

    private fun provider(root: File) =
        RouteProvider(routingData(root), profileName = "trekking")

    private fun routingData(root: File) =
        RoutingData(
            root = root,
            segmentsDir = File(root, RoutingData.SEGMENTS_DIR_NAME).apply { mkdirs() },
            profilesDir = File(root, RoutingData.PROFILES_DIR_NAME).apply { mkdirs() },
        )

    private fun installProfile(root: File, name: String) {
        File(routingData(root).profilesDir, "$name.brf").writeText(
            "# minimal placeholder profile — enough for name resolution tests\n",
        )
    }

    private fun writeLookups(root: File, version: Int, minorVersion: Int) {
        // Upstream format: no space after the tag. BExpressionMetaData parses
        // with Short.parseShort on the raw remainder, so " 11" would throw.
        File(routingData(root).profilesDir, RoutingData.LOOKUPS_FILE).writeText(
            "---lookupversion:$version\n" +
                "---minorversion:$minorVersion\n",
        )
    }

    private fun installCell(root: File, name: String, cellVersion: Long) {
        // PhysicalFile.checkVersionIntegrity reads a 200-byte header; the
        // version is the top 16 bits of the first big-endian long.
        val bytes = ByteArrayOutputStream(200).let { buffer ->
            DataOutputStream(buffer).use { out ->
                out.writeLong(cellVersion shl 48)
                out.writeLong(0)
            }
            ByteArray(200).also { full ->
                val written = buffer.toByteArray()
                System.arraycopy(written, 0, full, 0, written.size)
            }
        }
        File(routingData(root).segmentsDir, name).writeBytes(bytes)
    }
}
