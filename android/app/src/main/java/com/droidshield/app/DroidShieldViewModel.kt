package com.droidshield.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.droidshield.app.update.CloudApkInstallResult
import com.droidshield.app.update.CloudAppUpdater
import com.droidshield.app.update.CloudUpdateCheckResult
import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.ProtectionAssessment
import com.droidshield.core.models.ProtectionCapability
import com.droidshield.core.models.ProtectionSettings
import com.droidshield.core.models.SecurityIncident
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.core.update.CloudUpdateManifest
import com.droidshield.data.cloud.CloudSyncResult
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.location.LocationCaptureResult
import com.droidshield.location.LocationCollector
import com.droidshield.security.admin.DroidShieldDeviceAdminReceiver
import com.droidshield.security.compat.FuntouchCompatibilityInspector
import com.droidshield.security.service.AntiTheftMonitorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AuthUiState(
    val busy: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false,
)

class DroidShieldViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ShieldRepositoryProvider.get(application)
    private val locationCollector = LocationCollector(application)
    private val cloudUpdater = CloudAppUpdater(application)

    val deviceId: String = repo.deviceId
    val settings: StateFlow<ProtectionSettings> = repo.settings
    val locations: StateFlow<List<LocationSample>> = repo.locations
    val incidents: StateFlow<List<SecurityIncident>> = repo.incidents
    val evidence: StateFlow<List<EvidenceRecord>> = repo.evidence
    val auditLogs: StateFlow<List<AuditLogEntry>> = repo.auditLogs
    val alarmActive: StateFlow<Boolean> = repo.alarmActive
    val monitorServiceRunning: StateFlow<Boolean> = repo.monitorServiceRunning
    val failedUnlocks: StateFlow<Int> = repo.failedUnlocks
    val supabaseConfigured: StateFlow<Boolean> = repo.supabaseConfigured
    val cloudConnected: StateFlow<Boolean> = repo.cloudConnected
    val ownerEmail: StateFlow<String?> = repo.ownerEmail

    private val _compatSnapshot = MutableStateFlow(FuntouchCompatibilityInspector.inspect(application))
    val compatSnapshot: StateFlow<DeviceCompatSnapshot> = _compatSnapshot.asStateFlow()

    private val _capabilities = MutableStateFlow(FuntouchCompatibility.evaluateCapabilities(_compatSnapshot.value))
    val capabilities: StateFlow<List<ProtectionCapability>> = _capabilities.asStateFlow()

    val protectionAssessment: StateFlow<ProtectionAssessment> = combine(
        _compatSnapshot,
        repo.settings,
        repo.monitorServiceRunning,
    ) { snapshot, currentSettings, serviceRunning ->
        FuntouchCompatibility.assessProtectionPosture(
            snapshot = snapshot,
            armedRequested = currentSettings.armed,
            monitorServiceRunning = serviceRunning,
            deviceAvailable = true,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        FuntouchCompatibility.assessProtectionPosture(
            snapshot = _compatSnapshot.value,
            armedRequested = repo.settings.value.armed,
            monitorServiceRunning = repo.monitorServiceRunning.value,
        ),
    )

    private val _authUiState = MutableStateFlow(AuthUiState())
    val authUiState: StateFlow<AuthUiState> = _authUiState.asStateFlow()

    private val _locationBusy = MutableStateFlow(false)
    val locationBusy: StateFlow<Boolean> = _locationBusy.asStateFlow()

    private val _locationStatus = MutableStateFlow<String?>(null)
    val locationStatus: StateFlow<String?> = _locationStatus.asStateFlow()

    private val _locationUnavailable = MutableStateFlow(false)
    val locationUnavailable: StateFlow<Boolean> = _locationUnavailable.asStateFlow()

    private val _systemLocationDisabled = MutableStateFlow(false)
    val systemLocationDisabled: StateFlow<Boolean> = _systemLocationDisabled.asStateFlow()

    private val _actionBanner = MutableStateFlow<String?>(null)
    val actionBanner: StateFlow<String?> = _actionBanner.asStateFlow()

    private val _cloudManifestUrl = MutableStateFlow(cloudUpdater.getManifestUrl())
    val cloudManifestUrl: StateFlow<String> = _cloudManifestUrl.asStateFlow()

    private val _cloudUpdateStatus = MutableStateFlow<String?>(null)
    val cloudUpdateStatus: StateFlow<String?> = _cloudUpdateStatus.asStateFlow()

    private val _availableCloudUpdate = MutableStateFlow<CloudUpdateManifest?>(null)
    val availableCloudUpdate: StateFlow<CloudUpdateManifest?> = _availableCloudUpdate.asStateFlow()

    val isPinConfigured: StateFlow<Boolean> = repo.settings
        .let { flow ->
            MutableStateFlow(flow.value.ownerPinHash.isNotBlank()).also { mapped ->
                viewModelScope.launch {
                    flow.collect { mapped.value = it.ownerPinHash.isNotBlank() }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.settings.value.ownerPinHash.isNotBlank())

    fun clearActionBanner() {
        _actionBanner.value = null
    }

    fun saveCloudManifestUrl(url: String) {
        cloudUpdater.setManifestUrl(url)
        _cloudManifestUrl.value = cloudUpdater.getManifestUrl()
        _cloudUpdateStatus.value = if (_cloudManifestUrl.value.isBlank()) {
            "Cloud update URL cleared."
        } else {
            "Cloud update endpoint saved."
        }
    }

    fun checkForCloudUpdate() {
        viewModelScope.launch {
            _cloudUpdateStatus.value = "Checking cloud manifest..."
            when (val res = cloudUpdater.checkForUpdate(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)) {
                is CloudUpdateCheckResult.UpdateAvailable -> {
                    _availableCloudUpdate.value = res.manifest
                    _cloudUpdateStatus.value = "Update v${res.manifest.versionName} (${res.manifest.versionCode}) available."
                }
                is CloudUpdateCheckResult.UpToDate -> {
                    _availableCloudUpdate.value = null
                    _cloudUpdateStatus.value = "Up to date (v${res.currentVersionName})."
                }
                is CloudUpdateCheckResult.NotConfigured -> {
                    _cloudUpdateStatus.value = "Enter your HTTPS version.json URL (e.g. a static hosting URL)."
                }
                is CloudUpdateCheckResult.Error -> {
                    _cloudUpdateStatus.value = res.message
                }
            }
        }
    }

    fun downloadAndInstallCloudUpdate() {
        val manifest = _availableCloudUpdate.value ?: return
        viewModelScope.launch {
            _cloudUpdateStatus.value = "Downloading APK and verifying SHA-256..."
            when (val res = cloudUpdater.downloadAndPrepareInstall(manifest)) {
                is CloudApkInstallResult.ReadyToInstall -> {
                    _cloudUpdateStatus.value = "Verified! Launching Android package installer..."
                    getApplication<Application>().startActivity(res.installIntent)
                }
                is CloudApkInstallResult.PermissionRequired -> {
                    _cloudUpdateStatus.value = "Allow 'Install unknown apps' for DroidShield, then tap Install again."
                    getApplication<Application>().startActivity(res.settingsIntent)
                }
                is CloudApkInstallResult.Error -> {
                    _cloudUpdateStatus.value = res.message
                }
            }
        }
    }

    fun refreshCompatibility() {
        val snap = FuntouchCompatibilityInspector.inspect(getApplication())
        _compatSnapshot.value = snap
        _capabilities.value = FuntouchCompatibility.evaluateCapabilities(snap)
        _systemLocationDisabled.value = !locationCollector.isSystemLocationEnabled()
    }

    fun toggleArmed(pinInput: String? = null): Boolean {
        refreshCompatibility()
        val current = settings.value
        if (current.armed && current.ownerPinHash.isNotBlank()) {
            val enteredHash = CommandReplayGuard.sha256(pinInput.orEmpty())
            if (enteredHash != current.ownerPinHash) {
                _actionBanner.value = "Invalid Owner PIN to disarm."
                return false
            }
        }
        val nextArmed = !current.armed
        if (nextArmed) {
            val snap = _compatSnapshot.value
            if (!snap.notificationsGranted) {
                _actionBanner.value = "Grant Notification permission in Device tab before starting foreground monitor."
                return false
            }
            AntiTheftMonitorService.startArmed(getApplication())
            repo.recordAudit("PROTECTION_ARMED", "Owner started anti-theft monitor")
            _actionBanner.value = if (snap.deviceAdminEnabled && snap.fineLocationGranted && snap.batteryUnrestricted) {
                "Monitoring started with full device readiness."
            } else {
                "Monitor started in partial mode — complete missing setup in Device tab."
            }
        } else {
            AntiTheftMonitorService.stopMonitoring(getApplication())
            repo.recordAudit("PROTECTION_DISARMED", "Owner stopped anti-theft monitor")
            _actionBanner.value = "Monitoring stopped."
        }
        syncDevice()
        return true
    }

    fun lockDeviceNow() {
        val locked = DroidShieldDeviceAdminReceiver.lockNow(getApplication())
        if (locked) {
            repo.recordAudit("DEVICE_LOCKED", "Owner triggered immediate lock via DevicePolicyManager")
        } else {
            _actionBanner.value = "Enable Device Administrator in Device tab to use remote/quick lock."
        }
    }

    fun triggerAlarm() {
        AntiTheftMonitorService.triggerAlarm(getApplication(), "Manual owner alarm trigger")
        syncDevice()
    }

    fun stopAlarm(pinInput: String? = null): Boolean {
        val current = settings.value
        if (current.armed && current.ownerPinHash.isNotBlank()) {
            if (CommandReplayGuard.sha256(pinInput.orEmpty()) != current.ownerPinHash) {
                _actionBanner.value = "Invalid Owner PIN to silence alarm."
                return false
            }
        }
        AntiTheftMonitorService.stopAlarm(getApplication())
        syncDevice()
        return true
    }

    fun resolveIncident(incidentId: String) {
        repo.resolveIncident(incidentId)
    }

    fun purgeExpiredEvidence() {
        val removed = repo.purgeExpiredEvidence()
        _actionBanner.value = if (removed > 0) {
            "Purged $removed expired evidence file(s)."
        } else {
            "No local evidence files exceeded the retention window."
        }
    }

    fun addTrustedDevice(label: String) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        repo.updateSettings { s ->
            if (s.trustedDeviceLabels.contains(clean)) s
            else s.copy(trustedDeviceLabels = s.trustedDeviceLabels + clean)
        }
        repo.recordAudit("TRUSTED_DEVICE_ADDED", clean)
    }

    fun removeTrustedDevice(label: String) {
        repo.updateSettings { s ->
            s.copy(trustedDeviceLabels = s.trustedDeviceLabels.filterNot { it == label })
        }
        repo.recordAudit("TRUSTED_DEVICE_REMOVED", label)
    }

    fun updateProtectionRules(transform: (ProtectionSettings) -> ProtectionSettings) {
        repo.updateSettings(transform)
        repo.recordAudit("SETTINGS_UPDATED", "Updated protection rules")
        syncDevice()
    }

    fun setOwnerPin(pin: String) {
        if (pin.length < 4) {
            _authUiState.value = AuthUiState(statusMessage = "Owner PIN must be at least 4 digits.", isError = true)
            return
        }
        val hash = CommandReplayGuard.sha256(pin)
        repo.updateSettings { it.copy(ownerPinHash = hash) }
        repo.recordAudit("OWNER_PIN_SET", "Updated SHA-256 owner disarm PIN")
        _authUiState.value = AuthUiState(statusMessage = "Owner disarm PIN saved.")
    }

    fun captureLocationNow() {
        viewModelScope.launch {
            _locationBusy.value = true
            _locationUnavailable.value = false
            _locationStatus.value = "Acquiring GPS / Fused fix..."
            when (val res = locationCollector.captureCurrentLocation()) {
                is LocationCaptureResult.Captured -> {
                    _systemLocationDisabled.value = false
                    _locationUnavailable.value = false
                    _locationStatus.value = "${res.sample.provider} fix (±${res.sample.accuracyMeters.toInt()}m)"
                }
                is LocationCaptureResult.PermissionMissing -> {
                    _locationUnavailable.value = true
                    _locationStatus.value = "Location permission missing — grant access in Device tab."
                }
                is LocationCaptureResult.SystemLocationDisabled -> {
                    _systemLocationDisabled.value = true
                    _locationUnavailable.value = true
                    _locationStatus.value = "Device Location Services are turned OFF."
                }
                is LocationCaptureResult.Unavailable -> {
                    _locationUnavailable.value = true
                    _locationStatus.value = res.reason
                }
            }
            _locationBusy.value = false
        }
    }

    fun signIn(email: String, password: String) {
        viewModelScope.launch {
            _authUiState.value = AuthUiState(busy = true, statusMessage = "Signing in...")
            when (val res = repo.signInOwner(email, password)) {
                is CloudSyncResult.Success -> {
                    _authUiState.value = AuthUiState(statusMessage = "Signed in as $email")
                    syncDevice()
                    AntiTheftMonitorService.wakeCommandStream(getApplication())
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = AuthUiState(
                        statusMessage = "Supabase is not configured locally (set SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY in local.properties).",
                        isError = true,
                    )
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = AuthUiState(statusMessage = res.message, isError = true)
                }
                is CloudSyncResult.Unauthenticated -> Unit
            }
        }
    }

    fun register(email: String, password: String) {
        viewModelScope.launch {
            _authUiState.value = AuthUiState(busy = true, statusMessage = "Registering owner account...")
            when (val res = repo.registerOwner(email, password)) {
                is CloudSyncResult.Success -> {
                    _authUiState.value = AuthUiState(statusMessage = "Registered $email (verification sent)")
                    syncDevice()
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = AuthUiState(
                        statusMessage = "Supabase is not configured locally (set SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY in local.properties).",
                        isError = true,
                    )
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = AuthUiState(statusMessage = res.message, isError = true)
                }
                is CloudSyncResult.Unauthenticated -> Unit
            }
        }
    }

    fun signOut() {
        repo.signOutOwner()
        _authUiState.value = AuthUiState(statusMessage = "Signed out.")
    }

    fun syncDevice() {
        viewModelScope.launch {
            refreshCompatibility()
            when (val res = repo.registerAndSyncDevice(_compatSnapshot.value)) {
                is CloudSyncResult.Success -> {
                    _authUiState.value = _authUiState.value.copy(statusMessage = "Device synced to Supabase.", isError = false)
                    AntiTheftMonitorService.wakeCommandStream(getApplication())
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = _authUiState.value.copy(
                        statusMessage = "Local mode active (set Supabase credentials in local.properties for cloud sync).",
                        isError = false,
                    )
                }
                is CloudSyncResult.Unauthenticated -> {
                    _authUiState.value = _authUiState.value.copy(statusMessage = "Sign in to enable cloud sync.", isError = false)
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = _authUiState.value.copy(statusMessage = res.message, isError = true)
                }
            }
        }
    }
}
