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
        // The install card grew the home panel taller than one screen, so
        // the About button only exists once the list has been scrolled to
        // it: a LazyColumn simply does not compose items below the fold.
        scrollHomeTo(hasText("About & attribution"))
        composeRule.onNodeWithText("About & attribution").performClick()
        waitUntilExists(hasText("Data"))
    }

    private fun scrollHomeTo(matcher: SemanticsMatcher) {
        composeRule.onNodeWithTag("home_panel").performScrollToNode(matcher)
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

        // Scroll to each card title: titles are short enough never to
        // soft-wrap, so their semantics text is stable. A wrapped Text's
        // lines become separate semantics leaves, so a mid-line substring
        // like "BSD 3-Clause" is not matchable on the device — the exact
        // licence strings are pinned instead by the JVM
        // AttributionContentTest against AttributionCredits.allText().
        list.performScrollToNode(hasText("Protomaps"))
        composeRule.onNodeWithText("Protomaps").assertExists()

        list.performScrollToNode(hasText("MapLibre Native for Android"))
        composeRule.onNodeWithText("MapLibre Native for Android").assertExists()

        list.performScrollToNode(hasText("BRouter"))
        composeRule.onNodeWithText("BRouter").assertExists()

        list.performScrollToNode(hasText("Remote services"))
        composeRule.onNodeWithText("Remote services").assertExists()
    }

    @Test
    fun backReturnsToTheHomeScreen() {
        launchToHomeScreen()
        openAttributionScreen()

        composeRule.onNodeWithContentDescription("Back").performClick()

        // Attribution is an overlay now, so the panel beneath never left
        // composition and its list keeps whatever scroll position
        // openAttributionScreen left it at (the About button, near the
        // bottom) — off-screen LazyColumn items are simply not composed, so
        // waiting for the headline could poll forever. Scroll first, then
        // assert on what the panel actually shows.
        scrollHomeTo(hasText("Astra Maps"))
        composeRule.onNodeWithText("Astra Maps").assertIsDisplayed()
        scrollHomeTo(hasText("About & attribution"))
        composeRule.onNodeWithText("About & attribution").assertExists()
    }
}
