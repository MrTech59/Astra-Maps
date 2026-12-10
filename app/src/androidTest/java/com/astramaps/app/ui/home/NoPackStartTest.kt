package com.astramaps.app.ui.home

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
 * Matrix row 12: the app starts and works with no pack and no network.
 *
 * `docs/PHASES.md` demands the whole app degrade gracefully to a first-run
 * state, and this is that state driven end to end on a real Android: the
 * packs directory is emptied before launch, the activity is started under
 * the offline gate (`astra.requireOffline=true` fails the run if a network
 * is up, so a passing test can only mean the radios were really off), and
 * the fallback panel must be usable rather than a blank screen or a crash.
 *
 * Like `AttributionScreenTest`, this uses an empty compose rule with the
 * activity launched inside the test, because a leftover pack would put the
 * app on the map surface before cleanup could run.
 */
@RunWith(AndroidJUnit4::class)
class NoPackStartTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    private val targetContext
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val packsDir: File get() = File(targetContext.filesDir, "packs")

    @Before
    fun startWithNoPackAndNoNetwork() {
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
        requireOfflineOrSkip()
    }

    @After
    fun closeActivityAndLeaveNoPackBehind() {
        if (::scenario.isInitialized) scenario.close()
        packsDir.listFiles()?.forEach { it.delete() }
        packsDir.delete()
    }

    @Test
    fun theFirstRunFallbackPanelIsUsableOffline() {
        scenario = ActivityScenario.launch(MainActivity::class.java)

        composeRule.waitUntil(timeoutMillis = 20_000) {
            runCatching {
                composeRule.onNode(hasText("Astra Maps")).assertExists()
            }.isSuccess
        }

        composeRule.onNodeWithText("Astra Maps").assertIsDisplayed()
        composeRule.onNodeWithText("Offline-first cycling navigation").assertIsDisplayed()
        // The install card grew the panel taller than one screen, so the
        // About button only exists once the list has been scrolled to it:
        // a LazyColumn simply does not compose items below the fold.
        composeRule.onNodeWithTag("home_panel")
            .performScrollToNode(hasText("About & attribution"))
        composeRule.onNodeWithText("About & attribution").assertIsDisplayed()
        composeRule.onNodeWithText(
            "None yet — the map, search and routing activate once a regional " +
                "pack is installed.",
        ).assertIsDisplayed()
    }

    private fun requireOfflineOrSkip() {
        val connectivity = targetContext.getSystemService(android.net.ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        if (active == null) return

        val detail = buildString {
            append("the device still has an active network (")
            append(connectivity.getNetworkCapabilities(active))
            append("); this test only proves the no-pack first run with the radios off. ")
            append("Run `adb shell cmd connectivity airplane-mode enable`, or use ")
            append("scripts/run-instrumented-tests.ps1 -AirplaneMode.")
        }
        val strict = InstrumentationRegistry.getArguments()
            .getString("astra.requireOffline")
            .toBoolean()
        if (strict) {
            throw AssertionError(detail)
        } else {
            org.junit.Assume.assumeTrue(detail, false)
        }
    }
}
