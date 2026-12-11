package com.droidshield.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.ProtectionCapability
import com.droidshield.core.models.ProtectionSettings
import com.droidshield.core.models.SecurityIncident
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.data.cloud.CloudSyncResult
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.location.LocationCaptureResult
import com.droidshield.location.LocationCollector
import com.droidshield.security.compat.FuntouchCompatibilityInspector
import com.droidshield.security.service.AntiTheftMonitorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AuthUiState(
    val busy: Boolean = false,
    val statusMessage: String? = null,
)

class DroidShieldViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ShieldRepositoryProvider.get(application)
    private val locationCollector = LocationCollector(application)

    val deviceId: String = repo.deviceId
    val settings: StateFlow<ProtectionSettings> = repo.settings
    val locations: StateFlow<List<LocationSample>> = repo.locations
    val incidents: StateFlow<List<SecurityIncident>> = repo.incidents
    val evidence: StateFlow<List<EvidenceRecord>> = repo.evidence
    val auditLogs: StateFlow<List<AuditLogEntry>> = repo.auditLogs
    val alarmActive: StateFlow<Boolean> = repo.alarmActive
    val failedUnlocks: StateFlow<Int> = repo.failedUnlocks
    val firebaseConfigured: StateFlow<Boolean> = repo.firebaseConfigured
    val cloudConnected: StateFlow<Boolean> = repo.cloudConnected
    val ownerEmail: StateFlow<String?> = repo.ownerEmail

    private val _compatSnapshot = MutableStateFlow(FuntouchCompatibilityInspector.inspect(application))
    val compatSnapshot: StateFlow<DeviceCompatSnapshot> = _compatSnapshot.asStateFlow()

    private val _capabilities = MutableStateFlow(FuntouchCompatibility.evaluateCapabilities(_compatSnapshot.value))
    val capabilities: StateFlow<List<ProtectionCapability>> = _capabilities.asStateFlow()

    private val _authUiState = MutableStateFlow(AuthUiState())
    val authUiState: StateFlow<AuthUiState> = _authUiState.asStateFlow()

    private val _locationStatus = MutableStateFlow<String?>(null)
    val locationStatus: StateFlow<String?> = _locationStatus.asStateFlow()

    val isPinConfigured: StateFlow<Boolean> = repo.settings
        .let { flow ->
            MutableStateFlow(flow.value.ownerPinHash.isNotBlank()).also { mapped ->
                viewModelScope.launch {
                    flow.collect { mapped.value = it.ownerPinHash.isNotBlank() }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.settings.value.ownerPinHash.isNotBlank())

    fun refreshCompatibility() {
        val snap = FuntouchCompatibilityInspector.inspect(getApplication())
        _compatSnapshot.value = snap
        _capabilities.value = FuntouchCompatibility.evaluateCapabilities(snap)
    }

    fun toggleArmed(pinInput: String? = null): Boolean {
        val current = settings.value
        if (current.armed && current.ownerPinHash.isNotBlank()) {
            val enteredHash = CommandReplayGuard.sha256(pinInput.orEmpty())
            if (enteredHash != current.ownerPinHash) {
                _authUiState.value = AuthUiState(statusMessage = "Invalid Owner PIN to disarm.")
                return false
            }
        }
        val nextArmed = !current.armed
        if (nextArmed) {
            AntiTheftMonitorService.startArmed(getApplication())
            repo.recordAudit("PROTECTION_ARMED", "Owner armed anti-theft protection")
        } else {
            AntiTheftMonitorService.stopMonitoring(getApplication())
            repo.recordAudit("PROTECTION_DISARMED", "Owner disarmed anti-theft protection")
        }
        syncDevice()
        return true
    }

    fun triggerAlarm() {
        AntiTheftMonitorService.triggerAlarm(getApplication(), "Manual owner alarm test")
        syncDevice()
    }

    fun stopAlarm(pinInput: String? = null): Boolean {
        val current = settings.value
        if (current.armed && current.ownerPinHash.isNotBlank()) {
            if (CommandReplayGuard.sha256(pinInput.orEmpty()) != current.ownerPinHash) {
                _authUiState.value = AuthUiState(statusMessage = "Invalid Owner PIN to silence alarm.")
                return false
            }
        }
        AntiTheftMonitorService.stopAlarm(getApplication())
        syncDevice()
        return true
    }

    fun updateProtectionRules(transform: (ProtectionSettings) -> ProtectionSettings) {
        repo.updateSettings(transform)
        repo.recordAudit("SETTINGS_UPDATED", "Updated anti-theft rules")
        syncDevice()
    }

    fun setOwnerPin(pin: String) {
        if (pin.length < 4) {
            _authUiState.value = AuthUiState(statusMessage = "Owner PIN must be at least 4 digits.")
            return
        }
        val hash = CommandReplayGuard.sha256(pin)
        repo.updateSettings { it.copy(ownerPinHash = hash) }
        repo.recordAudit("OWNER_PIN_SET", "Updated SHA-256 owner disarm PIN")
        _authUiState.value = AuthUiState(statusMessage = "Owner disarm PIN saved.")
    }

    fun captureLocationNow() {
        viewModelScope.launch {
            _locationStatus.value = "Requesting location fix..."
            when (val res = locationCollector.captureCurrentLocation()) {
                is LocationCaptureResult.Captured -> {
                    _locationStatus.value = "Captured (${res.sample.provider}, ±${res.sample.accuracyMeters.toInt()}m)"
                }
                is LocationCaptureResult.PermissionMissing -> {
                    _locationStatus.value = "Location permission missing. Grant permission in Device tab."
                }
                is LocationCaptureResult.Unavailable -> {
                    _locationStatus.value = res.reason
                }
            }
        }
    }

    fun signIn(email: String, password: String) {
        viewModelScope.launch {
            _authUiState.value = AuthUiState(busy = true, statusMessage = "Signing in...")
            when (val res = repo.signInOwner(email, password)) {
                is CloudSyncResult.Success -> {
                    _authUiState.value = AuthUiState(statusMessage = "Signed in as $email")
                    syncDevice()
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = AuthUiState(
                        statusMessage = "Firebase not configured yet: place google-services.json in android/app/ and rebuild.",
                    )
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = AuthUiState(statusMessage = res.message)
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
                    _authUiState.value = AuthUiState(statusMessage = "Registered $email (verification email sent)")
                    syncDevice()
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = AuthUiState(
                        statusMessage = "Firebase not configured yet: place google-services.json in android/app/ and rebuild.",
                    )
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = AuthUiState(statusMessage = res.message)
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
                    _authUiState.value = _authUiState.value.copy(statusMessage = "Device synced to Firebase.")
                }
                is CloudSyncResult.NotConfigured -> {
                    _authUiState.value = _authUiState.value.copy(
                        statusMessage = "Local mode active (add android/app/google-services.json to enable Firebase sync).",
                    )
                }
                is CloudSyncResult.Unauthenticated -> {
                    _authUiState.value = _authUiState.value.copy(statusMessage = "Sign in to sync device to cloud.")
                }
                is CloudSyncResult.Failure -> {
                    _authUiState.value = _authUiState.value.copy(statusMessage = res.message)
                }
            }
        }
    }
}
