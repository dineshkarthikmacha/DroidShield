package com.droidshield.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocBackground
import com.droidshield.app.ui.theme.SocCrimson
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald
import com.droidshield.app.ui.theme.SocSurface
import com.droidshield.app.ui.theme.SocSurfaceVariant
import com.droidshield.app.ui.theme.SocTextMuted
import com.droidshield.core.models.CapabilityStatus
import com.droidshield.security.camera.AuthorizedEvidenceCaptureActivity
import com.droidshield.security.compat.FuntouchCompatibilityInspector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ShieldTab(val label: String, val icon: ImageVector) {
    HOME("Shield", Icons.Default.Security),
    DEVICE("Device", Icons.Default.PhoneAndroid),
    INCIDENTS("Incidents", Icons.Default.Warning),
    LOCATION("Location", Icons.Default.GpsFixed),
    SETTINGS("Settings", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DroidShieldApp(viewModel: DroidShieldViewModel) {
    var selectedTab by remember { mutableStateOf(ShieldTab.HOME) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val alarmActive by viewModel.alarmActive.collectAsStateWithLifecycle()
    val cloudConnected by viewModel.cloudConnected.collectAsStateWithLifecycle()
    val firebaseConfigured by viewModel.firebaseConfigured.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refreshCompatibility()
    }

    Scaffold(
        containerColor = SocBackground,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SocSurface),
                title = {
                    Column {
                        Text("DroidShield SOC", fontWeight = FontWeight.Bold)
                        val subtitle = when {
                            settings.stolenMode -> "STATUS: STOLEN RECOVERY MODE"
                            settings.armed -> "STATUS: ARMED & MONITORING"
                            else -> "STATUS: DISARMED"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                settings.stolenMode || alarmActive -> SocCrimson
                                settings.armed -> SocEmerald
                                else -> SocAmber
                            },
                        )
                    }
                },
                actions = {
                    val badgeText = when {
                        cloudConnected -> "CLOUD SYNC"
                        firebaseConfigured -> "SIGN IN"
                        else -> "LOCAL MODE"
                    }
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (cloudConnected) SocEmerald else SocAmber,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SocSurface) {
                ShieldTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            when (selectedTab) {
                ShieldTab.HOME -> ShieldDashboardScreen(viewModel)
                ShieldTab.DEVICE -> DeviceCompatibilityScreen(viewModel)
                ShieldTab.INCIDENTS -> IncidentsEvidenceScreen(viewModel)
                ShieldTab.LOCATION -> LocationHistoryScreen(viewModel)
                ShieldTab.SETTINGS -> SettingsAccountScreen(viewModel)
            }
        }
    }
}

@Composable
private fun ShieldDashboardScreen(viewModel: DroidShieldViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val alarmActive by viewModel.alarmActive.collectAsStateWithLifecycle()
    val failedUnlocks by viewModel.failedUnlocks.collectAsStateWithLifecycle()
    val locations by viewModel.locations.collectAsStateWithLifecycle()
    val incidents by viewModel.incidents.collectAsStateWithLifecycle()
    val compat by viewModel.compatSnapshot.collectAsStateWithLifecycle()
    val isPinConfigured by viewModel.isPinConfigured.collectAsStateWithLifecycle()
    var showPinPrompt by remember { mutableStateOf<String?>(null) }
    var pinInput by remember { mutableStateOf("") }

    if (showPinPrompt != null) {
        AlertDialog(
            onDismissRequest = { showPinPrompt = null; pinInput = "" },
            title = { Text("Owner PIN Required") },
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
                        val ok = if (showPinPrompt == "DISARM") {
                            viewModel.toggleArmed(pinInput)
                        } else {
                            viewModel.stopAlarm(pinInput)
                        }
                        if (ok) {
                            showPinPrompt = null
                            pinInput = ""
                        }
                    },
                ) { Text("Verify") }
            },
            dismissButton = {
                TextButton(onClick = { showPinPrompt = null; pinInput = "" }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SocSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (settings.armed) "Anti-Theft Shield Armed" else "Protection Disarmed",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (settings.armed) SocEmerald else SocAmber,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Device: ${compat.manufacturer} ${compat.model} (${compat.funtouchVersion})",
                        style = MaterialTheme.typography.bodySmall,
                        color = SocTextMuted,
                    )
                    Text(
                        text = "Device ID: ${viewModel.deviceId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SocTextMuted,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (settings.armed && isPinConfigured) {
                                    showPinPrompt = "DISARM"
                                } else {
                                    viewModel.toggleArmed()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (settings.armed) SocAmber else SocEmerald,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (settings.armed) "Disarm Shield" else "Arm Shield")
                        }
                        Button(
                            onClick = {
                                if (alarmActive) {
                                    if (settings.armed && isPinConfigured) {
                                        showPinPrompt = "ALARM"
                                    } else {
                                        viewModel.stopAlarm()
                                    }
                                } else {
                                    viewModel.triggerAlarm()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (alarmActive) SocSurfaceVariant else SocCrimson,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = null)
                            Spacer(Modifier.padding(start = 4.dp))
                            Text(if (alarmActive) "Silence Alarm" else "Trigger Alarm")
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("Failed Unlocks", failedUnlocks.toString(), Modifier.weight(1f))
                MetricCard("Incidents", incidents.size.toString(), Modifier.weight(1f))
                MetricCard(
                    "Device Admin",
                    if (compat.deviceAdminEnabled) "ACTIVE" else "OFF",
                    Modifier.weight(1f),
                )
            }
        }

        item {
            val latest = locations.firstOrNull()
            Card(
                colors = CardDefaults.cardColors(containerColor = SocSurface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Last-Known Location", fontWeight = FontWeight.SemiBold, color = SocCyan)
                    Spacer(Modifier.height(4.dp))
                    if (latest != null) {
                        Text("${"%.5f".format(latest.latitude)}, ${"%.5f".format(latest.longitude)}")
                        Text(
                            "Provider: ${latest.provider} • ±${latest.accuracyMeters.toInt()}m • ${formatTime(latest.recordedAtEpochMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SocTextMuted,
                        )
                    } else {
                        Text("No location recorded yet.", color = SocTextMuted)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.captureLocationNow() }) {
                        Text("Capture Location Now")
                    }
                }
            }
        }

        item {
            Text("Recent Security Incidents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (incidents.isEmpty()) {
            item {
                Text("No security incidents recorded.", color = SocTextMuted)
            }
        } else {
            items(incidents.take(5), key = { it.incidentId }) { incident ->
                IncidentRow(incident.type.name, incident.severity.name, incident.summary, incident.occurredAtEpochMs)
            }
        }
    }
}

@Composable
private fun DeviceCompatibilityScreen(viewModel: DroidShieldViewModel) {
    val context = LocalContext.current
    val compat by viewModel.compatSnapshot.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()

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
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SocSurface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Permission & iQOO Neo 6 Onboarding", fontWeight = FontWeight.Bold, color = SocCyan)
                    Text(
                        "${compat.manufacturer} ${compat.model} • Android SDK ${compat.sdkInt} • ${compat.funtouchVersion}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SocTextMuted,
                    )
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
                        Text("Grant Core Permissions (Location, Camera, Alerts)")
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        OutlinedButton(
                            onClick = { bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Grant Background Location (Allow All The Time)")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { context.startActivity(FuntouchCompatibilityInspector.requestDeviceAdminIntent(context)) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (compat.deviceAdminEnabled) "Admin Active" else "Enable Admin")
                        }
                        OutlinedButton(
                            onClick = { context.startActivity(FuntouchCompatibilityInspector.requestIgnoreBatteryOptimizationsIntent(context)) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (compat.batteryUnrestricted) "Battery OK" else "Unrestricted")
                        }
                    }
                    OutlinedButton(
                        onClick = { context.startActivity(FuntouchCompatibilityInspector.openVivoAutostartOrFallback(context)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Open Funtouch Autostart / App Info Settings")
                    }
                }
            }
        }

        item {
            Text("Honest Capability Matrix", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }

        items(capabilities, key = { it.id }) { cap ->
            val statusColor = when (cap.status) {
                CapabilityStatus.SUPPORTED -> SocEmerald
                CapabilityStatus.REQUIRES_SETUP -> SocAmber
                CapabilityStatus.UNSUPPORTED_BY_OS -> SocCrimson
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = SocSurface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(cap.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(cap.status.name, color = statusColor, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(cap.detail, style = MaterialTheme.typography.bodySmall, color = SocTextMuted)
                }
            }
        }
    }
}

@Composable
private fun IncidentsEvidenceScreen(viewModel: DroidShieldViewModel) {
    val context = LocalContext.current
    val incidents by viewModel.incidents.collectAsStateWithLifecycle()
    val evidence by viewModel.evidence.collectAsStateWithLifecycle()

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SocSurface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Authorized Camera Evidence", fontWeight = FontWeight.Bold, color = SocCyan)
                    Text(
                        "Android 13 shows a green camera indicator and blocks background camera starts. Capture runs only via an owner-authorized foreground session.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SocTextMuted,
                    )
                    Button(
                        onClick = {
                            context.startActivity(
                                AuthorizedEvidenceCaptureActivity.createIntent(
                                    context,
                                    note = "Owner-triggered foreground evidence capture",
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Capture Authorized Camera Snapshot")
                    }
                }
            }
        }

        item {
            Text("Captured Evidence (${evidence.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        items(evidence, key = { it.evidenceId }) { ev ->
            Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(ev.evidenceId, fontWeight = FontWeight.SemiBold)
                    Text(ev.authorizationNote, style = MaterialTheme.typography.bodySmall, color = SocTextMuted)
                    Text(
                        "File: ${ev.localPath.substringAfterLast('/')} • Cloud: ${if (ev.uploadedToCloud) "UPLOADED" else "LOCAL ONLY"} • ${formatTime(ev.capturedAtEpochMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ev.uploadedToCloud) SocEmerald else SocAmber,
                    )
                }
            }
        }

        item {
            Text("Incident Log (${incidents.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        items(incidents, key = { it.incidentId }) { incident ->
            IncidentRow(incident.type.name, incident.severity.name, incident.summary, incident.occurredAtEpochMs)
        }
    }
}

@Composable
private fun LocationHistoryScreen(viewModel: DroidShieldViewModel) {
    val locations by viewModel.locations.collectAsStateWithLifecycle()
    val status by viewModel.locationStatus.collectAsStateWithLifecycle()

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
    ) {
        item {
            Button(onClick = { viewModel.captureLocationNow() }, modifier = Modifier.fillMaxWidth()) {
                Text("Record Current Location Fix")
            }
            if (status != null) {
                Spacer(Modifier.height(6.dp))
                Text(status!!, style = MaterialTheme.typography.bodySmall, color = SocCyan)
            }
        }

        if (locations.isEmpty()) {
            item { Text("No location samples stored yet.", color = SocTextMuted) }
        } else {
            items(locations, key = { it.locationId }) { loc ->
                Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${"%.6f".format(loc.latitude)}, ${"%.6f".format(loc.longitude)}", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Provider: ${loc.provider} • Accuracy: ±${loc.accuracyMeters.toInt()}m • ${formatTime(loc.recordedAtEpochMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SocTextMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsAccountScreen(viewModel: DroidShieldViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ownerEmail by viewModel.ownerEmail.collectAsStateWithLifecycle()
    val authState by viewModel.authUiState.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()

    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Owner Firebase Account", fontWeight = FontWeight.Bold, color = SocCyan)
                    if (ownerEmail != null) {
                        Text("Signed in: $ownerEmail", color = SocEmerald)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { viewModel.syncDevice() }, modifier = Modifier.weight(1f)) {
                                Text("Register / Sync Device")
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
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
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
                        Text(authState.statusMessage!!, style = MaterialTheme.typography.bodySmall, color = SocAmber)
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Protection & Notification Controls", fontWeight = FontWeight.Bold, color = SocCyan)
                    SettingSwitchRow("Motion Alert (Accelerometer)", settings.motionAlertEnabled) { enabled ->
                        viewModel.updateProtectionRules { it.copy(motionAlertEnabled = enabled) }
                    }
                    SettingSwitchRow("Charger Unplug Alert", settings.chargerUnplugAlertEnabled) { enabled ->
                        viewModel.updateProtectionRules { it.copy(chargerUnplugAlertEnabled = enabled) }
                    }
                    SettingSwitchRow("Auto-Arm After Reboot", settings.autoStartOnBoot) { enabled ->
                        viewModel.updateProtectionRules { it.copy(autoStartOnBoot = enabled) }
                    }
                    SettingSwitchRow("Push Alerts", settings.pushAlertsEnabled) { enabled ->
                        viewModel.updateProtectionRules { it.copy(pushAlertsEnabled = enabled) }
                    }
                    SettingSwitchRow("Verified Owner Email Alerts", settings.emailAlertsEnabled) { enabled ->
                        viewModel.updateProtectionRules { it.copy(emailAlertsEnabled = enabled) }
                    }
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it },
                        label = { Text("Set Owner Disarm PIN (min 4 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(onClick = { viewModel.setOwnerPin(pinInput); pinInput = "" }) {
                        Text("Save Disarm PIN")
                    }
                }
            }
        }

        item {
            Text("Local Audit Trail (${auditLogs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        items(auditLogs.take(10), key = { it.id }) { entry ->
            Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(entry.action, style = MaterialTheme.typography.labelMedium, color = SocCyan)
                    Text("${entry.detail} • ${formatTime(entry.timestampEpochMs)}", style = MaterialTheme.typography.bodySmall, color = SocTextMuted)
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(SocSurface, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = SocTextMuted)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun IncidentRow(type: String, severity: String, summary: String, timestampMs: Long) {
    val color = when (severity) {
        "CRITICAL", "HIGH" -> SocCrimson
        "MEDIUM" -> SocAmber
        else -> SocCyan
    }
    Card(colors = CardDefaults.cardColors(containerColor = SocSurface), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(type, fontWeight = FontWeight.SemiBold)
                Text(severity, color = color, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.height(4.dp))
            Text(summary, style = MaterialTheme.typography.bodySmall, color = SocTextMuted)
            Text(formatTime(timestampMs), style = MaterialTheme.typography.labelSmall, color = SocTextMuted)
        }
    }
}

private fun formatTime(epochMs: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(epochMs))
}
