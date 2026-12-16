package com.droidshield.data.repository

import android.content.Context
import android.os.Build
import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.CommandStatus
import com.droidshield.core.models.DeviceRecord
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.IncidentProcessingStatus
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.ProtectionSettings
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.models.SecurityIncident
import com.droidshield.core.models.Severity
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.core.security.ReplayCheckResult
import com.droidshield.data.cloud.CloudSyncResult
import com.droidshield.data.cloud.SupabaseShieldClient
import com.droidshield.data.local.LocalShieldStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

private const val COMPLETION_ATTEMPTS = 5
private const val COMPLETION_RETRY_BASE_MS = 2_000L
private const val CLAIM_ATTEMPTS = 5
private const val CLAIM_RETRY_BASE_MS = 3_000L

class ShieldRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val localStore = LocalShieldStore(context)
    private val supabaseClient = SupabaseShieldClient()
    private var commandListener: kotlinx.coroutines.Job? = null
    private var commandPoller: kotlinx.coroutines.Job? = null
    @Volatile
    private var commandListenerCallback: ((RemoteCommand) -> Unit)? = null

    val deviceId: String = localStore.getOrCreateDeviceId()

    val replayGuard = CommandReplayGuard(
        seenNoncesProvider = { localStore.getSeenNonces() },
        recordNonce = { localStore.addSeenNonce(it) },
    )

    private val _settings = MutableStateFlow(localStore.getProtectionSettings())
    val settings: StateFlow<ProtectionSettings> = _settings.asStateFlow()

    private val _locations = MutableStateFlow(localStore.getLocations())
    val locations: StateFlow<List<LocationSample>> = _locations.asStateFlow()

    private val _incidents = MutableStateFlow(localStore.getIncidents())
    val incidents: StateFlow<List<SecurityIncident>> = _incidents.asStateFlow()

    private val _evidence = MutableStateFlow(localStore.getEvidence())
    val evidence: StateFlow<List<EvidenceRecord>> = _evidence.asStateFlow()

    private val _auditLogs = MutableStateFlow(localStore.getAuditLogs())
    val auditLogs: StateFlow<List<AuditLogEntry>> = _auditLogs.asStateFlow()

    private val _alarmActive = MutableStateFlow(localStore.isAlarmActive())
    val alarmActive: StateFlow<Boolean> = _alarmActive.asStateFlow()

    private val _monitorServiceRunning = MutableStateFlow(false)
    val monitorServiceRunning: StateFlow<Boolean> = _monitorServiceRunning.asStateFlow()

    private val _failedUnlocks = MutableStateFlow(localStore.getFailedUnlockCount())
    val failedUnlocks: StateFlow<Int> = _failedUnlocks.asStateFlow()

    private val _cloudConnected = MutableStateFlow(
        supabaseClient.isConfigured() && supabaseClient.currentUserId() != null,
    )
    val cloudConnected: StateFlow<Boolean> = _cloudConnected.asStateFlow()

    private val _supabaseConfigured = MutableStateFlow(supabaseClient.isConfigured())
    val supabaseConfigured: StateFlow<Boolean> = _supabaseConfigured.asStateFlow()

    private val _ownerEmail = MutableStateFlow(
        supabaseClient.currentUserEmail() ?: localStore.getOwnerEmail(),
    )
    val ownerEmail: StateFlow<String?> = _ownerEmail.asStateFlow()

    private val _ownerUid = MutableStateFlow(
        supabaseClient.currentUserId() ?: localStore.getOwnerUid(),
    )
    val ownerUid: StateFlow<String?> = _ownerUid.asStateFlow()

    fun updateSettings(transform: (ProtectionSettings) -> ProtectionSettings) {
        val updated = transform(_settings.value)
        localStore.saveProtectionSettings(updated)
        _settings.value = updated
    }

    fun setAlarmActive(active: Boolean) {
        localStore.setAlarmActive(active)
        _alarmActive.value = active
    }

    fun setMonitorServiceRunning(running: Boolean) {
        _monitorServiceRunning.value = running
    }

    fun setFailedUnlockCount(count: Int) {
        localStore.setFailedUnlockCount(count)
        _failedUnlocks.value = count
    }

    fun recordLocation(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        provider: String,
    ): LocationSample {
        val sample = LocationSample(
            locationId = "loc-${UUID.randomUUID().toString().take(12)}",
            deviceId = deviceId,
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyMeters,
            provider = provider,
            recordedAtEpochMs = System.currentTimeMillis(),
        )
        _locations.value = localStore.appendLocation(sample)
        scope.launch { supabaseClient.pushLocation(sample) }
        return sample
    }

    fun recordIncident(
        type: IncidentType,
        severity: Severity,
        summary: String,
        evidenceId: String? = null,
    ): SecurityIncident {
        val lastLoc = _locations.value.firstOrNull()
        val initialStatus = if (supabaseClient.isConfigured() && supabaseClient.currentUserId() != null) {
            IncidentProcessingStatus.LOCAL_PENDING_SYNC
        } else {
            IncidentProcessingStatus.RECORDED
        }
        val incident = SecurityIncident(
            incidentId = "inc-${UUID.randomUUID().toString().take(12)}",
            deviceId = deviceId,
            type = type,
            severity = severity,
            summary = summary,
            occurredAtEpochMs = System.currentTimeMillis(),
            latitude = lastLoc?.latitude,
            longitude = lastLoc?.longitude,
            evidenceId = evidenceId,
            evidenceRefs = listOfNotNull(evidenceId),
            processingStatus = initialStatus,
        )
        _incidents.value = localStore.appendIncident(incident)
        recordAudit("INCIDENT:${type.name}", summary)
        scope.launch {
            val res = supabaseClient.pushIncident(incident)
            if (res is CloudSyncResult.Success) {
                val synced = incident.copy(processingStatus = IncidentProcessingStatus.SYNCED_CLOUD)
                _incidents.value = localStore.updateIncident(synced)
            }
        }
        return incident
    }

    fun resolveIncident(incidentId: String) {
        val target = _incidents.value.firstOrNull { it.incidentId == incidentId } ?: return
        val resolved = target.copy(processingStatus = IncidentProcessingStatus.RESOLVED)
        _incidents.value = localStore.updateIncident(resolved)
        recordAudit("INCIDENT_RESOLVED", "Marked $incidentId as resolved")
    }

    fun purgeExpiredEvidence(): Int {
        val before = _evidence.value.size
        val remaining = localStore.purgeExpiredEvidence(_settings.value.evidenceRetentionDays)
        _evidence.value = remaining
        val removed = (before - remaining.size).coerceAtLeast(0)
        if (removed > 0) {
            recordAudit("EVIDENCE_PURGED", "Purged $removed expired evidence item(s)")
        }
        return removed
    }

    fun recordEvidence(
        localPath: String,
        mimeType: String,
        authorizationNote: String,
        incidentId: String? = null,
    ): EvidenceRecord {
        val owner = _ownerUid.value ?: "local-owner"
        val fileName = localPath.substringAfterLast('/').substringAfterLast('\\')
        val record = EvidenceRecord(
            evidenceId = "ev-${UUID.randomUUID().toString().take(12)}",
            deviceId = deviceId,
            incidentId = incidentId,
            localPath = localPath,
            storagePath = "evidence/$owner/$deviceId/$fileName",
            mimeType = mimeType,
            capturedAtEpochMs = System.currentTimeMillis(),
            uploadedToCloud = false,
            authorizationNote = authorizationNote,
        )
        _evidence.value = localStore.appendEvidence(record)
        if (incidentId != null) {
            _incidents.value.firstOrNull { it.incidentId == incidentId }?.let { inc ->
                val updated = inc.copy(
                    evidenceId = inc.evidenceId ?: record.evidenceId,
                    evidenceRefs = (inc.evidenceRefs + record.evidenceId).distinct(),
                )
                _incidents.value = localStore.updateIncident(updated)
            }
        }
        recordAudit("EVIDENCE_CAPTURED", authorizationNote)
        scope.launch {
            val res = supabaseClient.uploadEvidence(record)
            if (res is CloudSyncResult.Success) {
                _evidence.value = localStore.appendEvidence(record.copy(uploadedToCloud = true))
            }
        }
        return record
    }

    fun recordAudit(action: String, detail: String) {
        val entry = AuditLogEntry(
            id = "aud-${UUID.randomUUID().toString().take(12)}",
            deviceId = deviceId,
            action = action,
            detail = detail,
            timestampEpochMs = System.currentTimeMillis(),
        )
        _auditLogs.value = localStore.appendAuditLog(entry)
        scope.launch { supabaseClient.pushAuditLog(entry) }
    }

    suspend fun signInOwner(email: String, password: String): CloudSyncResult<String> {
        return when (val res = supabaseClient.signIn(email, password)) {
            is CloudSyncResult.Success -> {
                localStore.setOwnerSession(res.value.first, res.value.second)
                _ownerUid.value = res.value.first
                _ownerEmail.value = res.value.second
                _cloudConnected.value = true
                recordAudit("OWNER_SIGN_IN", "Signed in ${res.value.second}")
                CloudSyncResult.Success(res.value.first)
            }
            is CloudSyncResult.NotConfigured -> CloudSyncResult.NotConfigured
            is CloudSyncResult.Unauthenticated -> CloudSyncResult.Unauthenticated
            is CloudSyncResult.Failure -> res
        }
    }

    suspend fun registerOwner(email: String, password: String): CloudSyncResult<String> {
        return when (val res = supabaseClient.register(email, password)) {
            is CloudSyncResult.Success -> {
                localStore.setOwnerSession(res.value.first, res.value.second)
                _ownerUid.value = res.value.first
                _ownerEmail.value = res.value.second
                _cloudConnected.value = true
                recordAudit("OWNER_REGISTERED", "Registered ${res.value.second}")
                CloudSyncResult.Success(res.value.first)
            }
            is CloudSyncResult.NotConfigured -> CloudSyncResult.NotConfigured
            is CloudSyncResult.Unauthenticated -> CloudSyncResult.Unauthenticated
            is CloudSyncResult.Failure -> res
        }
    }

    fun signOutOwner() {
        deviceKeyEnrolled = false
        claimedCommands.clear()
        inFlightCommandIds.clear()
        stopCommandStream()
        scope.launch {
            try {
                supabaseClient.signOut()
            } catch (error: Exception) {
                recordAudit("OWNER_SIGN_OUT_FAILED", error.message ?: "Supabase sign-out failed.")
            }
        }
        localStore.setOwnerSession(null, null)
        _ownerUid.value = null
        _ownerEmail.value = null
        _cloudConnected.value = false
        recordAudit("OWNER_SIGN_OUT", "Owner signed out on device")
    }

    suspend fun registerAndSyncDevice(snapshot: DeviceCompatSnapshot): CloudSyncResult<Unit> {
        if (!supabaseClient.isConfigured()) {
            _supabaseConfigured.value = false
            return CloudSyncResult.NotConfigured
        }
        _supabaseConfigured.value = true
        val uid = supabaseClient.currentUserId() ?: return CloudSyncResult.Unauthenticated

        val currentSettings = _settings.value
        val deviceRecord = DeviceRecord(
            deviceId = deviceId,
            ownerUid = uid,
            ownerEmail = supabaseClient.currentUserEmail(),
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            manufacturer = snapshot.manufacturer,
            model = snapshot.model,
            osVersion = "Android ${Build.VERSION.RELEASE} (API ${snapshot.sdkInt})",
            funtouchVersion = snapshot.funtouchVersion,
            armed = currentSettings.armed,
            stolenMode = currentSettings.stolenMode,
            alarmActive = _alarmActive.value,
            deviceAdminEnabled = snapshot.deviceAdminEnabled,
            batteryUnrestricted = snapshot.batteryUnrestricted,
            failedUnlockCount = _failedUnlocks.value,
            lastKnownLocation = _locations.value.firstOrNull(),
            capabilities = FuntouchCompatibility.evaluateCapabilities(snapshot),
            lastSeenEpochMs = System.currentTimeMillis(),
            batteryLevelPercent = snapshot.batteryLevelPercent,
            serviceStatus = if (_monitorServiceRunning.value) "RUNNING" else "STOPPED",
        )
        return supabaseClient.upsertDevice(deviceRecord).also {
            if (it is CloudSyncResult.Success) {
                ensureDeviceKeyEnrolled()
                _cloudConnected.value = true
                recordAudit("DEVICE_SYNCED", "Synced ${deviceRecord.deviceName}")
            }
        }
    }

    fun validateRemoteCommand(command: RemoteCommand): ReplayCheckResult {
        return replayGuard.validateAndConsume(command, expectedDeviceId = deviceId)
    }

    /** Commands this process has claimed, kept so their completion can be signed with the right nonce. */
    private val claimedCommands = java.util.concurrent.ConcurrentHashMap<String, RemoteCommand>()
    private val inFlightCommandIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Reports the real outcome of a command. The result is signed with the device key and verified
     * by the server; the dashboard only shows EXECUTED/FAILED/REJECTED after that verification.
     * Transient failures are retried and every failure is written to the audit log.
     */
    fun reportCommandOutcome(commandId: String, status: CommandStatus, message: String) {
        recordAudit("COMMAND_${status.name}", "$commandId: $message")
        val command = claimedCommands[commandId]
        if (command == null) {
            recordAudit("COMMAND_RESULT_NOT_SENT", "$commandId: command was not claimed by this device session.")
            return
        }
        scope.launch {
            var lastError = ""
            repeat(COMPLETION_ATTEMPTS) { attempt ->
                when (val r = supabaseClient.completeCommand(command, status, message)) {
                    is CloudSyncResult.Success -> {
                        claimedCommands.remove(commandId)
                        return@launch
                    }
                    is CloudSyncResult.Failure -> lastError = r.message
                    CloudSyncResult.NotConfigured, CloudSyncResult.Unauthenticated -> {
                        lastError = "Not signed in to Supabase."
                    }
                }
                kotlinx.coroutines.delay(COMPLETION_RETRY_BASE_MS * (attempt + 1))
            }
            recordAudit("COMMAND_STATUS_SYNC_FAILED", "$commandId: $lastError")
        }
    }

    /** Safe to call repeatedly: attaches the listener once the owner session is available. */
    fun startCommandStream(onValidCommand: (RemoteCommand) -> Unit) {
        commandListenerCallback = onValidCommand
        if (commandListener?.isActive == true) return
        commandListener = scope.launch {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                try {
                    supabaseClient.observeCommandChanges(deviceId, ::receiveIncomingCommand)
                } catch (error: Exception) {
                    recordAudit("COMMAND_STREAM_FAILED", error.message ?: "Supabase Realtime stream failed.")
                    kotlinx.coroutines.delay(COMMAND_POLL_INTERVAL_MS)
                }
            }
        }
        if (commandPoller?.isActive != true) {
            commandPoller = scope.launch {
                while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    when (val result = supabaseClient.fetchPendingCommands(deviceId)) {
                        is CloudSyncResult.Success -> result.value.forEach(::receiveIncomingCommand)
                        is CloudSyncResult.Failure ->
                            recordAudit("COMMAND_POLL_FAILED", result.message)
                        CloudSyncResult.NotConfigured, CloudSyncResult.Unauthenticated -> Unit
                    }
                    kotlinx.coroutines.delay(COMMAND_POLL_INTERVAL_MS)
                }
            }
        }
    }

    fun stopCommandStream() {
        commandListener?.cancel()
        commandListener = null
        commandPoller?.cancel()
        commandPoller = null
    }

    private fun receiveIncomingCommand(command: RemoteCommand) {
        if (command.status != CommandStatus.PENDING) return
        if (!inFlightCommandIds.add(command.commandId)) return
        scope.launch { processIncomingCommand(command) }
    }

    private suspend fun processIncomingCommand(command: RemoteCommand) {
        try {
            // The device key must be enrolled before it can claim anything.
            ensureDeviceKeyEnrolled()
            var attempt = 0
            while (true) {
                when (val claim = supabaseClient.claimCommand(command)) {
                    is CloudSyncResult.Success -> {
                        when (claim.value) {
                            SupabaseShieldClient.ClaimOutcome.CLAIMED -> {
                                claimedCommands[command.commandId] = command
                                when (val check = validateRemoteCommand(command)) {
                                    is ReplayCheckResult.Accepted -> commandListenerCallback?.invoke(command)
                                    is ReplayCheckResult.Rejected ->
                                        reportCommandOutcome(command.commandId, CommandStatus.REJECTED, check.reason)
                                }
                            }
                            SupabaseShieldClient.ClaimOutcome.EXPIRED ->
                                recordAudit("COMMAND_EXPIRED", "${command.commandId}: expired before claim")
                            SupabaseShieldClient.ClaimOutcome.ALREADY_CLAIMED -> Unit // duplicate delivery, not an attack
                        }
                        return
                    }
                    is CloudSyncResult.Failure -> {
                        attempt++
                        if (attempt >= CLAIM_ATTEMPTS) {
                            recordAudit("COMMAND_CLAIM_FAILED", "${command.commandId}: ${claim.message}")
                            return
                        }
                        kotlinx.coroutines.delay(CLAIM_RETRY_BASE_MS * attempt)
                    }
                    CloudSyncResult.NotConfigured, CloudSyncResult.Unauthenticated -> return
                }
            }
        } finally {
            // Allow a later snapshot to retry only if the command was never claimed.
            if (!claimedCommands.containsKey(command.commandId)) inFlightCommandIds.remove(command.commandId)
        }
    }

    @Volatile
    private var deviceKeyEnrolled = false

    /** Idempotent. Enrollment requires the device record (created by registerAndSyncDevice) to exist. */
    suspend fun ensureDeviceKeyEnrolled(): CloudSyncResult<Unit> {
        if (deviceKeyEnrolled) return CloudSyncResult.Success(Unit)
        val result = supabaseClient.enrollDeviceKey(deviceId, localStore.getRegistrationNonce())
        when (result) {
            is CloudSyncResult.Success -> {
                deviceKeyEnrolled = true
                recordAudit("DEVICE_KEY_ENROLLED", "Device-bound signing key is enrolled.")
            }
            is CloudSyncResult.Failure -> recordAudit("DEVICE_KEY_ENROLL_FAILED", result.message)
            else -> Unit
        }
        return result
    }

    private companion object {
        const val COMMAND_POLL_INTERVAL_MS = 15_000L
    }
}

object ShieldRepositoryProvider {
    @Volatile
    private var instance: ShieldRepository? = null

    fun get(context: Context): ShieldRepository {
        return instance ?: synchronized(this) {
            instance ?: ShieldRepository(context.applicationContext).also { instance = it }
        }
    }
}
