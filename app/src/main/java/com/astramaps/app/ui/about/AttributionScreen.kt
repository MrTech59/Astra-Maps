package com.astramaps.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astramaps.app.BuildConfig

/**
 * The About / Attribution screen.
 *
 * `docs/ATTRIBUTION.md` names this screen "the canonical surface" for the
 * credits Astra Maps must display. It renders exclusively from
 * [AttributionCredits] — static, bundled strings — so it works with the
 * radios off, and every credit the document requires is reachable here.
 *
 * Links are shown as text rather than `clickable` anchors: the ODbL link is
 * still human-readable, and the screen stays a pure function of bundled data.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttributionScreen(onBack: () -> Unit) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("About & attribution") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("attribution_credits"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Astra Maps ${BuildConfig.VERSION_NAME} " +
                        "(${BuildConfig.VERSION_CODE}) — offline-first cycling " +
                        "navigation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            item {
                Text(
                    text = "Data",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            items(AttributionCredits.dataCredits.size) { index ->
                CreditCard(AttributionCredits.dataCredits[index])
            }

            item {
                Text(
                    text = "Software",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            items(AttributionCredits.softwareCredits.size) { index ->
                CreditCard(AttributionCredits.softwareCredits[index])
            }

            item {
                Text(
                    text = "Remote services",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AttributionCredits.remoteServices.forEach {
                            Text(it, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Tile User-Agent: ${BuildConfig.TILE_USER_AGENT}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@Composable
private fun CreditCard(credit: AttributionCredits.Credit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(credit.title, style = MaterialTheme.typography.labelMedium)
            credit.lines.forEach { line ->
                Text(
                    text = line,
                    style = if (line.startsWith("http")) {
                        MaterialTheme.typography.bodySmall
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = if (line.startsWith("http")) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}
