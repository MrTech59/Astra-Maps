package com.astramaps.app.ui.about

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astramaps.app.MainActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Drives the real attribution screen: no pack, no network, credits reachable.
 *
 * The rule is deliberately an *empty* compose rule and the activity is
 * launched inside the test, after the packs directory has been cleared:
 * `createAndroidComposeRule<MainActivity>()` would start the activity before
 * any cleanup could run, and a leftover pack from `MapRenderTest` would put
 * the app on the map surface instead of the fallback panel that carries the
 * About button.
 *
 * `MapRenderTest` shares the packs directory, so the cleanup runs in [After]
 * as well.
 */
@RunWith(AndroidJUnit4::class)
class AttributionScreenTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    private val targetContext
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val packsDir: File get() = File(targetContext.filesDir, "packs")

    @Before
    fun startWithNoPack() {
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
    }

    @After
    fun closeActivityAndLeaveNoPackBehind() {
        if (::scenario.isInitialized) scenario.close()
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
    }

    /**
     * Waits until a matching node exists. The speculative `assertExists()`
     * is the public way to probe: an assertion failure simply means "not
     * there yet". (`fetchSemanticsNodes()` is internal in the BOM's Compose
     * version, so it cannot be used for a poll.)
     */
    private fun waitUntilExists(matcher: SemanticsMatcher) {
        composeRule.waitUntil(timeoutMillis = 20_000) {
            runCatching {
                composeRule.onNode(matcher).assertExists()
            }.isSuccess
        }
    }

    private fun launchToHomeScreen() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitUntilExists(hasText("Astra Maps"))
    }

    private fun openAttributionScreen() {
        composeRule.onNodeWithText("About & attribution").performClick()
        waitUntilExists(hasText("Data"))
    }

    @Test
    fun theAboutButtonOpensTheAttributionScreen() {
        launchToHomeScreen()
        openAttributionScreen()

        composeRule.onNodeWithText("OpenStreetMap").assertIsDisplayed()
        composeRule.onNodeWithText("\u00a9 OpenStreetMap contributors, ODbL 1.0")
            .assertIsDisplayed()
        composeRule.onNodeWithText("https://www.openstreetmap.org/copyright")
            .assertIsDisplayed()
    }

    @Test
    fun everyCreditSectionIsReachableByScrolling() {
        launchToHomeScreen()
        openAttributionScreen()

        val list = composeRule.onNodeWithTag("attribution_credits")

        // Scroll straight to each credit line: stopping at a card's title
        // can leave the card's lower lines outside the composed window.
        list.performScrollToNode(hasText("BSD 3-Clause"))
        composeRule.onNodeWithText("BSD 3-Clause").assertExists()

        list.performScrollToNode(hasText("BSD 2-Clause"))
        composeRule.onNodeWithText("BSD 2-Clause").assertExists()

        list.performScrollToNode(hasText("MIT — vendored in third_party/brouter."))
        composeRule.onNodeWithText("MIT — vendored in third_party/brouter.").assertExists()

        list.performScrollToNode(hasText("Pack artifacts are hosted on GitHub Releases."))
        composeRule.onNodeWithText("Pack artifacts are hosted on GitHub Releases.")
            .assertExists()
    }

    @Test
    fun backReturnsToTheHomeScreen() {
        launchToHomeScreen()
        openAttributionScreen()

        composeRule.onNodeWithContentDescription("Back").performClick()

        waitUntilExists(hasText("About & attribution"))
        composeRule.onNodeWithText("Astra Maps").assertIsDisplayed()
    }
}
