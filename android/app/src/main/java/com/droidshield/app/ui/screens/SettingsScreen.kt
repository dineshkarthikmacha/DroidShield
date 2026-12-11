package com.droidshield.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.BuildConfig
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.ExpandableSection
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.theme.LocalSocSpacing
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCrimson
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald

@Composable
fun SettingsScreen(viewModel: DroidShieldViewModel) {
    val spacing = LocalSocSpacing.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ownerEmail by viewModel.ownerEmail.collectAsStateWithLifecycle()
    val authState by viewModel.authUiState.collectAsStateWithLifecycle()
    val compat by viewModel.compatSnapshot.collectAsStateWithLifecycle()
    val savedManifestUrl by viewModel.cloudManifestUrl.collectAsStateWithLifecycle()
    val cloudUpdateStatus by viewModel.cloudUpdateStatus.collectAsStateWithLifecycle()
    val availableUpdate by viewModel.availableCloudUpdate.collectAsStateWithLifecycle()

    var expandAccount by remember { mutableStateOf(true) }
    var expandSecurity by remember { mutableStateOf(false) }
    var expandNotifications by remember { mutableStateOf(false) }
    var expandPrivacy by remember { mutableStateOf(false) }
    var expandTrusted by remember { mutableStateOf(false) }
    var expandAbout by remember { mutableStateOf(false) }

    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var trustedInput by remember { mutableStateOf("") }
    var manifestUrlInput by remember(savedManifestUrl) { mutableStateOf(savedManifestUrl) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        item {
            ExpandableSection(
                title = "Owner Account",
                subtitle = ownerEmail ?: "Not signed in to Firebase",
                badgeLabel = if (ownerEmail != null) "VERIFIED" else "LOCAL",
                badgeColor = if (ownerEmail != null) SocEmerald else SocAmber,
                expanded = expandAccount,
                onToggle = { expandAccount = !expandAccount },
            ) {
                if (ownerEmail != null) {
                    Text("Signed in as $ownerEmail", style = MaterialTheme.typography.bodySmall, color = SocEmerald)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.syncDevice() }, modifier = Modifier.weight(1f)) {
                            Text("Sync Device")
                        }
                        OutlinedButton(onClick = { viewModel.signOut() }, modifier = Modifier.weight(1f)) {
                            Text("Sign Out")
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        label = { Text("Owner Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password (min 6 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.signIn(emailInput, passwordInput) },
                            enabled = !authState.busy && emailInput.isNotBlank() && passwordInput.length >= 6,
                            modifier = Modifier.weight(1f),
                        ) { Text("Sign In") }
                        OutlinedButton(
                            onClick = { viewModel.register(emailInput, passwordInput) },
                            enabled = !authState.busy && emailInput.isNotBlank() && passwordInput.length >= 6,
                            modifier = Modifier.weight(1f),
                        ) { Text("Register") }
                    }
                }
                if (authState.statusMessage != null) {
                    Text(
                        text = authState.statusMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (authState.isError) SocCrimson else SocAmber,
                    )
                }
            }
        }

        item {
            ExpandableSection(
                title = "Device Security",
                subtitle = "Disarm PIN, unlock threshold (${settings.failedUnlockThreshold}), sensor guards",
                badgeLabel = if (settings.ownerPinHash.isNotBlank()) "PIN SET" else "NO PIN",
                badgeColor = if (settings.ownerPinHash.isNotBlank()) SocEmerald else SocAmber,
                expanded = expandSecurity,
                onToggle = { expandSecurity = !expandSecurity },
            ) {
                SettingToggle("Motion Alert (Accelerometer)", settings.motionAlertEnabled) {
                    viewModel.updateProtectionRules { s -> s.copy(motionAlertEnabled = it) }
                }
                SettingToggle("Charger Unplug Alert", settings.chargerUnplugAlertEnabled) {
                    viewModel.updateProtectionRules { s -> s.copy(chargerUnplugAlertEnabled = it) }
                }
                SettingToggle("Auto-Arm After Reboot", settings.autoStartOnBoot) {
                    viewModel.updateProtectionRules { s -> s.copy(autoStartOnBoot = it) }
                }
                SettingToggle("Auto-Capture Photo on Wrong PIN", settings.autoCaptureOnThreshold) {
                    viewModel.updateProtectionRules { s -> s.copy(autoCaptureOnThreshold = it) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Failed Unlock Threshold", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                if (settings.failedUnlockThreshold > 1) {
                                    viewModel.updateProtectionRules { s -> s.copy(failedUnlockThreshold = s.failedUnlockThreshold - 1) }
                                }
                            },
                        ) { Text("-") }
                        Text("${settings.failedUnlockThreshold}", style = MaterialTheme.typography.titleSmall)
                        TextButton(
                            onClick = {
                                if (settings.failedUnlockThreshold < 10) {
                                    viewModel.updateProtectionRules { s -> s.copy(failedUnlockThreshold = s.failedUnlockThreshold + 1) }
                                }
                            },
                        ) { Text("+") }
                    }
                }
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text("Update Owner Disarm PIN (min 4 digits)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { viewModel.setOwnerPin(pinInput); pinInput = "" }) {
                    Text("Save Owner PIN")
                }
            }
        }

        item {
            ExpandableSection(
                title = "Notification Preferences",
                subtitle = "Push alerts & verified-owner email alerts",
                expanded = expandNotifications,
                onToggle = { expandNotifications = !expandNotifications },
            ) {
                SettingToggle("High-Priority Push Alerts", settings.pushAlertsEnabled) {
                    viewModel.updateProtectionRules { s -> s.copy(pushAlertsEnabled = it) }
                }
                SettingToggle("Verified Owner Email Alerts", settings.emailAlertsEnabled) {
                    viewModel.updateProtectionRules { s -> s.copy(emailAlertsEnabled = it) }
                }
            }
        }

        item {
            ExpandableSection(
                title = "Privacy & Evidence Retention",
                subtitle = "Retention: ${settings.evidenceRetentionDays} days • EXIF protection",
                expanded = expandPrivacy,
                onToggle = { expandPrivacy = !expandPrivacy },
            ) {
                SettingToggle("Strip GPS EXIF From Evidence", settings.stripExifMetadata) {
                    viewModel.updateProtectionRules { s -> s.copy(stripExifMetadata = it) }
                }
                Text("Local Evidence Retention Window", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 30, 90).forEach { days ->
                        FilterChip(
                            selected = settings.evidenceRetentionDays == days,
                            onClick = { viewModel.updateProtectionRules { s -> s.copy(evidenceRetentionDays = days) } },
                            label = { Text("${days}d") },
                        )
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.purgeExpiredEvidence() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Purge Expired Local Evidence")
                }
            }
        }

        item {
            ExpandableSection(
                title = "Trusted Devices",
                subtitle = "${settings.trustedDeviceLabels.size + 1} registered workstation/device(s)",
                expanded = expandTrusted,
                onToggle = { expandTrusted = !expandTrusted },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${compat.manufacturer} ${compat.model} (This Device)", style = MaterialTheme.typography.bodySmall)
                    StatusBadge(label = "PRIMARY", tone = SocCyan)
                }
                settings.trustedDeviceLabels.forEach { label ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { viewModel.removeTrustedDevice(label) }) {
                            Text("Remove", color = SocCrimson)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = trustedInput,
                        onValueChange = { trustedInput = it },
                        label = { Text("Add trusted console label") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.addTrustedDevice(trustedInput); trustedInput = "" },
                    ) { Text("Add") }
                }
            }
        }

        item {
            ExpandableSection(
                title = "Cloud OTA Updates & App Info",
                subtitle = "DroidShield v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                badgeLabel = if (availableUpdate != null) "UPDATE" else null,
                badgeColor = SocEmerald,
                expanded = expandAbout,
                onToggle = { expandAbout = !expandAbout },
            ) {
                Text("Package: ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.labelMedium)
                Text("Device ID: ${viewModel.deviceId}", style = MaterialTheme.typography.labelMedium)
                Text(
                    text = "Hardware: ${compat.manufacturer} ${compat.model} • ${compat.funtouchVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = manifestUrlInput,
                    onValueChange = { manifestUrlInput = it },
                    label = { Text("Cloud Update Manifest URL (https://.../version.json)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.saveCloudManifestUrl(manifestUrlInput) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save URL") }
                    Button(
                        onClick = {
                            viewModel.saveCloudManifestUrl(manifestUrlInput)
                            viewModel.checkForCloudUpdate()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Check Cloud") }
                }
                if (availableUpdate != null) {
                    Button(
                        onClick = { viewModel.downloadAndInstallCloudUpdate() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Download & Install v${availableUpdate!!.versionName}")
                    }
                }
                if (cloudUpdateStatus != null) {
                    Text(
                        text = cloudUpdateStatus!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = SocCyan,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
