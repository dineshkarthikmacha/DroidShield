package com.droidshield.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.LoadingStateView
import com.droidshield.app.ui.components.LocationOsmMap
import com.droidshield.app.ui.components.SocCard
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.components.formatSocTimestamp
import com.droidshield.app.ui.theme.LocalSocSpacing
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald

@Composable
fun LocationScreen(viewModel: DroidShieldViewModel) {
    val context = LocalContext.current
    val spacing = LocalSocSpacing.current
    val locations by viewModel.locations.collectAsStateWithLifecycle()
    val busy by viewModel.locationBusy.collectAsStateWithLifecycle()
    val status by viewModel.locationStatus.collectAsStateWithLifecycle()
    val unavailable by viewModel.locationUnavailable.collectAsStateWithLifecycle()
    val systemDisabled by viewModel.systemLocationDisabled.collectAsStateWithLifecycle()
    val latest = locations.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SocCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Telemetry", style = MaterialTheme.typography.titleSmall)
                    if (latest != null) {
                        Text(
                            text = "${"%.6f".format(latest.latitude)}, ${"%.6f".format(latest.longitude)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SocCyan,
                        )
                        Text(
                            text = "Accuracy ±${latest.accuracyMeters.toInt()}m • ${formatSocTimestamp(latest.recordedAtEpochMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = "No coordinates captured yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = SocAmber,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { viewModel.captureLocationNow() },
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh")
                }
            }
            if (busy) {
                Spacer(Modifier.height(6.dp))
                LoadingStateView(status ?: "Acquiring location...")
            } else if (status != null) {
                Spacer(Modifier.height(4.dp))
                Text(status!!, style = MaterialTheme.typography.labelSmall, color = if (unavailable) SocAmber else SocEmerald)
            }
            if (systemDisabled) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Enable Device Location", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Map occupies most of the screen height
        LocationOsmMap(
            latest = latest,
            history = locations,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        SocCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Location History", style = MaterialTheme.typography.titleSmall)
                StatusBadge(label = "${locations.size} FIXES", tone = SocCyan)
            }
            Spacer(Modifier.height(6.dp))
            if (locations.isEmpty()) {
                Text(
                    text = "History populates as real location fixes are recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.height(110.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(locations.take(10), key = { it.locationId }) { loc ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${"%.5f".format(loc.latitude)}, ${"%.5f".format(loc.longitude)}",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "±${loc.accuracyMeters.toInt()}m • ${formatSocTimestamp(loc.recordedAtEpochMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
