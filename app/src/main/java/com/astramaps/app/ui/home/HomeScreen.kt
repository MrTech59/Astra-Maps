package com.astramaps.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astramaps.app.BuildConfig
import com.astramaps.app.data.map.LocalPack
import com.astramaps.app.ui.about.AttributionScreen
import com.astramaps.app.ui.map.MapSurface

/**
 * Home screen.
 *
 * When a map pack is present this is the map surface: that is the whole point
 * of the app, and it is what Phase 3 puts in place. With no pack installed it
 * falls back to the build/runtime panel, which is also the state the offline
 * acceptance harness and the emulator start from.
 */
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    installedPackIds: List<String> = emptyList(),
    mapPack: LocalPack? = null,
    darkTheme: Boolean = false,
    activePackId: String? = null,
    installState: HomeViewModel.InstallState = HomeViewModel.InstallState.Idle,
    onInstallPack: (String) -> Unit = {},
    onSelectPack: (String) -> Unit = {},
) {
    var showAttribution by rememberSaveable { mutableStateOf(false) }

    // The map is the app once a pack exists, but the pack panel must stay
    // reachable: installing a second region is done there, and so is seeing
    // which region the map currently draws.
    var showPackPanel by rememberSaveable { mutableStateOf(false) }

    // Attribution is an overlay rather than an early-return branch on purpose:
    // an early return leaves composition, and a `rememberSaveable` state does
    // not survive that \u2014 returning from attribution used to discard
    // `showPackPanel` and dump the user back on the map instead of the panel
    // they had opened (first caught by PackPanelTest on the emulator).
    Box(modifier = modifier.fillMaxSize()) {
        if (mapPack != null && !showPackPanel) {
            MapSurface(
                pack = mapPack,
                darkTheme = darkTheme,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PackPanel(
                installedPackIds = installedPackIds,
                mapPack = mapPack,
                activePackId = activePackId,
                installState = installState,
                onInstallPack = onInstallPack,
                onSelectPack = onSelectPack,
                onBackToMap = { showPackPanel = false },
                onOpenAttribution = { showAttribution = true },
            )
        }

        if (mapPack != null && !showPackPanel && !showAttribution) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OverlayButton("Packs", onClick = { showPackPanel = true })
                AboutButton(
                    onClick = { showAttribution = true },
                    modifier = Modifier,
                )
            }
        }

        if (showAttribution) {
            AttributionScreen(onBack = { showAttribution = false })
        }
    }
}

/**
 * The pack panel: build details, the installed-pack list (rows switch the
 * region the map draws), the install-by-manifest-URL card, and the attribution
 * entry point. Shown with no pack installed, and over the map's shoulder via
 * the map's Packs button.
 */
@Composable
private fun PackPanel(
    installedPackIds: List<String>,
    mapPack: LocalPack?,
    activePackId: String?,
    installState: HomeViewModel.InstallState,
    onInstallPack: (String) -> Unit,
    onSelectPack: (String) -> Unit,
    onBackToMap: () -> Unit,
    onOpenAttribution: () -> Unit,
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .testTag("home_panel"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Astra Maps",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (mapPack != null) {
                item {
                    Button(
                        onClick = onBackToMap,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Back to map")
                    }
                }
            }
            item {
                Text(
                    text = "Offline-first cycling navigation",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Build", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_TYPE}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "User-Agent: ${BuildConfig.TILE_USER_AGENT}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Installed packs", style = MaterialTheme.typography.labelMedium)
                        if (installedPackIds.isEmpty()) {
                            Text(
                                text = "None yet — the map, search and routing " +
                                    "activate once a regional pack is installed.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            items(installedPackIds) { packId ->
                val active = packId == activePackId
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = mapPack != null) {
                            onSelectPack(packId)
                            onBackToMap()
                        },
                ) {
                    Text(
                        text = if (active) "$packId  \u00b7  on the map" else packId,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            item {
                InstallPackCard(
                    installState = installState,
                    onInstall = onInstallPack,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                AboutButton(
                    onClick = onOpenAttribution,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * The no-pack state's way in: paste a pack manifest URL, get a map.
 *
 * Packs are published as GitHub Releases assets (`docs/PACKS.md` §6); the
 * manifest URL is the one string a user needs. Everything below the button
 * \u2014 fetch, size + SHA-256 verification, atomic install \u2014 is [PackManager]'s
 * contract, so this card only reflects the [HomeViewModel.InstallState].
 */
@Composable
private fun InstallPackCard(
    installState: HomeViewModel.InstallState,
    onInstall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var manifestUrl by rememberSaveable { mutableStateOf("") }
    val busy = installState is HomeViewModel.InstallState.FetchingManifest ||
        installState is HomeViewModel.InstallState.Installing

    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Install a pack", style = MaterialTheme.typography.labelMedium)
            Text(
                text = "Paste a regional pack's manifest URL. Every file is " +
                    "verified against the manifest's SHA-256 before it is installed.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = manifestUrl,
                onValueChange = { manifestUrl = it },
                label = { Text("Pack manifest URL") },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            when (installState) {
                is HomeViewModel.InstallState.FetchingManifest ->
                    Text("Fetching manifest\u2026", style = MaterialTheme.typography.bodyMedium)
                is HomeViewModel.InstallState.Installing ->
                    Text(
                        "Installing ${installState.packId}\u2026",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                is HomeViewModel.InstallState.Failure ->
                    Text(
                        "Install failed: ${installState.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                HomeViewModel.InstallState.Idle -> {}
            }
            Button(
                onClick = { onInstall(manifestUrl.trim()) },
                enabled = !busy && manifestUrl.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Install pack")
            }
        }
    }
}

/**
 * The map-overlay way into the pack panel: the panel is where a second region
 * gets installed and where the map's active region is switched.
 */
@Composable
private fun OverlayButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(4.dp),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 8.dp,
            ),
        )
    }
}

/**
 * The single entry point to the attribution screen, in both home states.
 *
 * `docs/ATTRIBUTION.md` requires the credits to be reachable without a
 * network; the button itself carries no state and the screen renders from
 * bundled strings only.
 */
@Composable
private fun AboutButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(4.dp),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = "About & attribution",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 8.dp,
            ),
        )
    }
}
