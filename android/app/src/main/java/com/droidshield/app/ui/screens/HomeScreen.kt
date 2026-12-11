package com.droidshield.app.ui.screens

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
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.CompactMetricTile
import com.droidshield.app.ui.components.EmptyStateView
import com.droidshield.app.ui.components.ErrorBanner
import com.droidshield.app.ui.components.SocCard
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.components.formatSocTimestamp
import com.droidshield.app.ui.components.severityTone
import com.droidshield.app.ui.theme.LocalSocSpacing
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCrimson
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald
import com.droidshield.core.models.ProtectionPosture

@Composable
fun HomeScreen(
    viewModel: DroidShieldViewModel,
    onNavigateToDevice: () -> Unit,
    onNavigateToLocation: () -> Unit,
) {
    val spacing = LocalSocSpacing.current
    val assessment by viewModel.protectionAssessment.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val compat by viewModel.compatSnapshot.collectAsStateWithLifecycle()
    val alarmActive by viewModel.alarmActive.collectAsStateWithLifecycle()
    val failedUnlocks by viewModel.failedUnlocks.collectAsStateWithLifecycle()
    val incidents by viewModel.incidents.collectAsStateWithLifecycle()
    val locations by viewModel.locations.collectAsStateWithLifecycle()
    val isPinConfigured by viewModel.isPinConfigured.collectAsStateWithLifecycle()
    val banner by viewModel.actionBanner.collectAsStateWithLifecycle()

    var pinDialogAction by remember { mutableStateOf<String?>(null) }
    var pinInput by remember { mutableStateOf("") }

    if (pinDialogAction != null) {
        AlertDialog(
            onDismissRequest = { pinDialogAction = null; pinInput = "" },
            title = { Text("Owner Verification") },
            text = {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text("Enter Owner PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ok = if (pinDialogAction == "DISARM") {
                            viewModel.toggleArmed(pinInput)
                        } else {
                            viewModel.stopAlarm(pinInput)
                        }
                        if (ok) {
                            pinDialogAction = null
                            pinInput = ""
                        }
                    },
                ) { Text("Verify") }
            },
            dismissButton = {
                TextButton(onClick = { pinDialogAction = null; pinInput = "" }) { Text("Cancel") }
            },
        )
    }

    val postureTone = when (assessment.posture) {
        ProtectionPosture.MONITORING, ProtectionPosture.FULLY_CONFIGURED -> SocEmerald
        ProtectionPosture.PARTIALLY_CONFIGURED -> SocAmber
        ProtectionPosture.NOT_PROTECTED, ProtectionPosture.DEVICE_UNAVAILABLE -> SocCrimson
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        if (banner != null) {
            item {
                ErrorBanner(
                    message = banner!!,
                    onDismiss = { viewModel.clearActionBanner() },
                )
            }
        }

        item {
            SocCard(accentBorder = postureTone.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${compat.manufacturer} ${compat.model}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${compat.funtouchVersion} • API ${compat.sdkInt}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(label = assessment.label, tone = postureTone)
                }

                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { assessment.readinessPercent / 100f },
                    color = postureTone,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = assessment.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (settings.armed && isPinConfigured) {
                                pinDialogAction = "DISARM"
                            } else {
                                viewModel.toggleArmed()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (settings.armed) SocAmber else SocEmerald,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = if (settings.armed) "Stop Monitor" else "Start Monitor",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    if (assessment.missingRequirements.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onNavigateToDevice,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Fix Setup (${assessment.missingRequirements.size})")
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                CompactMetricTile(
                    label = "Readiness",
                    value = "${assessment.readinessPercent}%",
                    accent = postureTone,
                    modifier = Modifier.weight(1f),
                )
                CompactMetricTile(
                    label = "Incidents",
                    value = incidents.size.toString(),
                    accent = if (incidents.isNotEmpty()) SocAmber else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                CompactMetricTile(
                    label = "Failed PINs",
                    value = if (compat.deviceAdminEnabled) failedUnlocks.toString() else "N/A",
                    accent = if (failedUnlocks > 0) SocCrimson else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            SocCard {
                Text("Quick Response", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            if (alarmActive) {
                                if (settings.armed && isPinConfigured) {
                                    pinDialogAction = "ALARM"
                                } else {
                                    viewModel.stopAlarm()
                                }
                            } else {
                                viewModel.triggerAlarm()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = if (alarmActive) SocCrimson else SocCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (alarmActive) "Silence" else "Alarm", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.captureLocationNow()
                            onNavigateToLocation()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.GpsFixed, contentDescription = null, tint = SocCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Locate", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { viewModel.lockDeviceNow() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = SocCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lock", maxLines = 1)
                    }
                }
            }
        }

        item {
            val latest = locations.firstOrNull()
            SocCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Last-Known Location", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onNavigateToLocation, contentPadding = PaddingValues(0.dp)) {
                        Text("Open Map", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (latest != null) {
                    Text(
                        text = "${"%.5f".format(latest.latitude)}, ${"%.5f".format(latest.longitude)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = SocCyan,
                    )
                    Text(
                        text = "${latest.provider} • ±${latest.accuracyMeters.toInt()}m • ${formatSocTimestamp(latest.recordedAtEpochMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "No fix recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text(
                text = "Recent Security Activity",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (incidents.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Default.Shield,
                    title = "No Recent Activity",
                    subtitle = "Security events such as failed unlocks, charger removal, and alarms appear here.",
                )
            }
        } else {
            items(incidents.take(4), key = { it.incidentId }) { inc ->
                SocCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(inc.type.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        StatusBadge(label = inc.severity.name, tone = severityTone(inc.severity.name))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(inc.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${formatSocTimestamp(inc.occurredAtEpochMs)} • ${inc.processingStatus.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
