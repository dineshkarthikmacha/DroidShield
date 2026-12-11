package com.droidshield.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.CompactMetricTile
import com.droidshield.app.ui.components.ExpandableSection
import com.droidshield.app.ui.components.SocCard
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.theme.LocalSocSpacing
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCrimson
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald
import com.droidshield.core.models.CapabilityStatus
import com.droidshield.security.compat.FuntouchCompatibilityInspector

@Composable
fun DeviceScreen(viewModel: DroidShieldViewModel) {
    val context = LocalContext.current
    val spacing = LocalSocSpacing.current
    val compat by viewModel.compatSnapshot.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val assessment by viewModel.protectionAssessment.collectAsStateWithLifecycle()
    val serviceRunning by viewModel.monitorServiceRunning.collectAsStateWithLifecycle()

    var expandPermissions by remember { mutableStateOf(true) }
    var expandAdmin by remember { mutableStateOf(false) }
    var expandBackground by remember { mutableStateOf(false) }
    var expandMatrix by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshCompatibility()
    }
    val bgLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshCompatibility()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        item {
            SocCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${compat.manufacturer} ${compat.model}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${compat.funtouchVersion} • Android SDK ${compat.sdkInt}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "ID: ${viewModel.deviceId}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(
                        label = "${assessment.readinessPercent}% READY",
                        tone = if (assessment.readinessPercent == 100) SocEmerald else SocAmber,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    val battText = if (compat.batteryLevelPercent >= 0) {
                        "${compat.batteryLevelPercent}%${if (compat.isCharging) " ⚡" else ""}"
                    } else {
                        "N/A"
                    }
                    CompactMetricTile(
                        label = "Battery",
                        value = battText,
                        accent = if (compat.batteryLevelPercent in 0..15) SocCrimson else SocEmerald,
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricTile(
                        label = "Thermal",
                        value = if (compat.batteryTemperatureCelsius > 0f) "${compat.batteryTemperatureCelsius}°C" else "N/A",
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricTile(
                        label = "Service",
                        value = if (serviceRunning) "RUNNING" else "STOPPED",
                        accent = if (serviceRunning) SocEmerald else SocAmber,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            val missingPerms = listOf(
                compat.fineLocationGranted,
                compat.backgroundLocationGranted,
                compat.cameraGranted,
                compat.notificationsGranted,
            ).count { !it }
            ExpandableSection(
                title = "Runtime Permissions",
                subtitle = "Location, background location, camera, notifications",
                badgeLabel = if (missingPerms == 0) "ALL GRANTED" else "$missingPerms MISSING",
                badgeColor = if (missingPerms == 0) SocEmerald else SocAmber,
                expanded = expandPermissions,
                onToggle = { expandPermissions = !expandPermissions },
            ) {
                StatusRow("Fine Location", compat.fineLocationGranted)
                StatusRow("Background Location", compat.backgroundLocationGranted)
                StatusRow("Camera Access", compat.cameraGranted)
                StatusRow("Post Notifications", compat.notificationsGranted)
                StatusRow("Display Over Other Apps", compat.overlayGranted)
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        val perms = buildList {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                            add(Manifest.permission.CAMERA)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        permissionLauncher.launch(perms)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Grant Core Permissions")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !compat.backgroundLocationGranted) {
                    OutlinedButton(
                        onClick = { bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Allow Background Location (All The Time)")
                    }
                }
                if (!compat.overlayGranted) {
                    OutlinedButton(
                        onClick = { context.startActivity(FuntouchCompatibilityInspector.requestOverlayPermissionIntent(context)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Allow Display Over Other Apps (Auto-Capture)")
                    }
                }
            }
        }

        item {
            ExpandableSection(
                title = "Device Administration",
                subtitle = "Failed lock-screen callbacks & supported remote lock",
                badgeLabel = if (compat.deviceAdminEnabled) "ACTIVE" else "INACTIVE",
                badgeColor = if (compat.deviceAdminEnabled) SocEmerald else SocCrimson,
                expanded = expandAdmin,
                onToggle = { expandAdmin = !expandAdmin },
            ) {
                StatusRow("Device Administrator", compat.deviceAdminEnabled)
                StatusRow("Device Owner Provisioned", compat.isDeviceOwner)
                Text(
                    text = "Android only exposes failed unlock counts to an active Device Administrator with the watch-login policy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { context.startActivity(FuntouchCompatibilityInspector.requestDeviceAdminIntent(context)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (compat.deviceAdminEnabled) "Review Device Admin" else "Activate Device Admin")
                }
            }
        }

        item {
            ExpandableSection(
                title = "Background Execution & Funtouch OS",
                subtitle = "Battery unrestricted, Autostart, and process survival",
                badgeLabel = if (compat.batteryUnrestricted) "UNRESTRICTED" else "RESTRICTED",
                badgeColor = if (compat.batteryUnrestricted) SocEmerald else SocAmber,
                expanded = expandBackground,
                onToggle = { expandBackground = !expandBackground },
            ) {
                StatusRow("Battery Optimization Exempt", compat.batteryUnrestricted)
                StatusRow("Accelerometer Sensor", compat.hasAccelerometer)
                Text(
                    text = "On iQOO / Funtouch OS, also enable Autostart, High background power consumption, lock DroidShield in Recents, and turn on 'Unlock to power off' + Theft Protection in System Security Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(FuntouchCompatibilityInspector.requestIgnoreBatteryOptimizationsIntent(context))
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Battery Unrestricted")
                    }
                    OutlinedButton(
                        onClick = {
                            context.startActivity(FuntouchCompatibilityInspector.openVivoAutostartOrFallback(context))
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Funtouch Settings")
                    }
                }
                OutlinedButton(
                    onClick = { context.startActivity(FuntouchCompatibilityInspector.systemSecuritySettingsIntent()) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("System Security (Power-Off Lock & Theft Protection)")
                }
            }
        }

        item {
            ExpandableSection(
                title = "OS Capability Matrix",
                subtitle = "Verified platform support & Android restrictions",
                badgeLabel = "${capabilities.count { it.status == CapabilityStatus.SUPPORTED }}/${capabilities.size}",
                badgeColor = SocCyan,
                expanded = expandMatrix,
                onToggle = { expandMatrix = !expandMatrix },
            ) {
                capabilities.forEachIndexed { idx, cap ->
                    val tone = when (cap.status) {
                        CapabilityStatus.SUPPORTED -> SocEmerald
                        CapabilityStatus.REQUIRES_SETUP -> SocAmber
                        CapabilityStatus.UNSUPPORTED_BY_OS -> SocCrimson
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(cap.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            StatusBadge(label = cap.status.name, tone = tone)
                        }
                        Text(cap.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (idx < capabilities.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, active: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        StatusBadge(
            label = if (active) "GRANTED" else "MISSING",
            tone = if (active) SocEmerald else SocAmber,
        )
    }
}
