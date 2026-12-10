package com.astramaps.app.ui.home

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The pack panel stays reachable once a map pack exists.
 *
 * The map is the app's main state, but the panel behind it is the only place
 * a second region can be installed (and, with several regions, where the map
 * is switched) — so the "Packs" overlay button, the panel it opens, and the
 * "Back to map" way out are all driven here on the device, with a real map
 * pack in the real packs directory, exactly as `MapRenderTest` installs one.
 */
@RunWith(AndroidJUnit4::class)
class PackPanelTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext: Context get() = instrumentation.targetContext
    private val packsDir: File get() = File(targetContext.filesDir, "packs")

    @Before
    fun installFixturePack() {
        packsDir.mkdirs()
        packsDir.listFiles()?.forEach { it.delete() }
        val installed = File(packsDir, FIXTURE)
        instrumentation.context.assets.open(FIXTURE).use { input ->
            installed.outputStream().use { output -> input.copyTo(output) }
        }
        assertEquals("fixture copy is incomplete", FIXTURE_BYTES, installed.length())
    }

    @After
    fun closeActivityAndLeaveNoPackBehind() {
        if (::scenario.isInitialized) scenario.close()
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
    }

    private fun waitUntilExists(matcher: SemanticsMatcher) {
        composeRule.waitUntil(timeoutMillis = 20_000) {
            runCatching {
                composeRule.onNode(matcher).assertExists()
            }.isSuccess
        }
    }

    @Test
    fun theMapOffersThePackPanelAndThePanelReturnsToTheMap() {
        scenario = ActivityScenario.launch(MainActivity::class.java)

        waitUntilExists(hasText("Packs"))
        composeRule.onNodeWithText("Packs").performClick()

        waitUntilExists(hasText("Installed packs"))
        composeRule.onNodeWithText("Back to map").assertIsDisplayed()

        composeRule.onNodeWithText("Back to map").performClick()
        waitUntilExists(hasText("Packs"))
    }

    @Test
    fun theAttributionEntryPointSurvivesTheRoundTripToo() {
        scenario = ActivityScenario.launch(MainActivity::class.java)

        waitUntilExists(hasText("Packs"))
        composeRule.onNodeWithText("Packs").performClick()
        waitUntilExists(hasText("Installed packs"))

        composeRule.onNodeWithTag("home_panel")
            .performScrollToNode(hasText("About & attribution"))
        composeRule.onNodeWithText("About & attribution").performClick()
        waitUntilExists(hasText("Data"))

        composeRule.onNodeWithContentDescription("Back").performClick()

        // Same rule as AttributionScreenTest: the panel kept its scroll
        // position under the overlay, so scroll before asserting instead of
        // waiting for a node that may be above the viewport.
        composeRule.onNodeWithTag("home_panel")
            .performScrollToNode(hasText("Back to map"))
        composeRule.onNodeWithText("Back to map").assertIsDisplayed()
    }

    private companion object {
        const val FIXTURE = "berlin_mitte.pmtiles"
        const val FIXTURE_BYTES = 2_864_441L
    }
}
