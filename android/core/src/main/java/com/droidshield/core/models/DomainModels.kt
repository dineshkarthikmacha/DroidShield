package com.droidshield.core.models

enum class IncidentType {
    FAILED_UNLOCK,
    MOTION_DETECTED,
    CHARGER_DISCONNECTED,
    SIM_CHANGED,
    SHUTDOWN_SIGNAL,
    ALARM_TRIGGERED,
    PROTECTION_DISABLED,
    STOLEN_MODE,
}

enum class Severity {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL,
}

enum class IncidentProcessingStatus {
    RECORDED,
    LOCAL_PENDING_SYNC,
    SYNCED_CLOUD,
    RESOLVED,
}

enum class ProtectionPosture {
    FULLY_CONFIGURED,
    PARTIALLY_CONFIGURED,
    NOT_PROTECTED,
    MONITORING,
    DEVICE_UNAVAILABLE,
}

data class ProtectionAssessment(
    val posture: ProtectionPosture,
    val readinessPercent: Int,
    val label: String,
    val summary: String,
    val missingRequirements: List<String>,
    val isOperational: Boolean,
)

enum class CommandType {
    ALARM_START,
    ALARM_STOP,
    LOCK_DEVICE,
    REMOTE_POWER_OFF,
    MARK_STOLEN,
    CLEAR_STOLEN,
    SYNC_LOCATION,
    CAPTURE_EVIDENCE,
    LOCATION_TRACKING_ON,
    LOCATION_TRACKING_OFF,
    AUTO_CAPTURE_ON,
    AUTO_CAPTURE_OFF,
}

enum class CommandStatus {
    PENDING,
    DELIVERED,
    ACKNOWLEDGED,
    EXECUTED,
    REJECTED,
    FAILED,
}

enum class CapabilityStatus {
    SUPPORTED,
    REQUIRES_SETUP,
    UNSUPPORTED_BY_OS,
}

data class ProtectionCapability(
    val id: String,
    val title: String,
    val status: CapabilityStatus,
    val detail: String,
)

data class LocationSample(
    val locationId: String,
    val deviceId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val provider: String,
    val recordedAtEpochMs: Long,
)

data class SecurityIncident(
    val incidentId: String,
    val deviceId: String,
    val type: IncidentType,
    val severity: Severity,
    val summary: String,
    val occurredAtEpochMs: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val evidenceId: String? = null,
    val evidenceRefs: List<String> = emptyList(),
    val processingStatus: IncidentProcessingStatus = IncidentProcessingStatus.RECORDED,
)

data class EvidenceRecord(
    val evidenceId: String,
    val deviceId: String,
    val incidentId: String?,
    val localPath: String,
    val storagePath: String,
    val mimeType: String,
    val capturedAtEpochMs: Long,
    val uploadedToCloud: Boolean,
    val authorizationNote: String,
)

data class RemoteCommand(
    val commandId: String,
    val deviceId: String,
    val commandType: CommandType,
    val nonce: String,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val status: CommandStatus = CommandStatus.PENDING,
)

data class ProtectionSettings(
    val armed: Boolean = false,
    val stolenMode: Boolean = false,
    val locationTrackingEnabled: Boolean = false,
    val autoCaptureEnabled: Boolean = false,
    val motionAlertEnabled: Boolean = true,
    val chargerUnplugAlertEnabled: Boolean = true,
    val failedUnlockThreshold: Int = 3,
    val autoCaptureOnThreshold: Boolean = false,
    val autoStartOnBoot: Boolean = true,
    val ownerPinHash: String = "",
    val emailAlertsEnabled: Boolean = false,
    val pushAlertsEnabled: Boolean = true,
    val evidenceRetentionDays: Int = 30,
    val stripExifMetadata: Boolean = true,
    val trustedDeviceLabels: List<String> = emptyList(),
)

data class DeviceRecord(
    val deviceId: String,
    val ownerUid: String?,
    val ownerEmail: String?,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val osVersion: String,
    val funtouchVersion: String,
    val armed: Boolean,
    val stolenMode: Boolean,
    val alarmActive: Boolean,
    val deviceAdminEnabled: Boolean,
    val batteryUnrestricted: Boolean,
    val failedUnlockCount: Int,
    val lastKnownLocation: LocationSample?,
    val capabilities: List<ProtectionCapability>,
    val lastSeenEpochMs: Long,
    val batteryLevelPercent: Int = -1,
    val serviceStatus: String = "STOPPED",
    val locationTrackingEnabled: Boolean = false,
    val autoCaptureEnabled: Boolean = false,
)

data class AuditLogEntry(
    val id: String,
    val deviceId: String,
    val action: String,
    val detail: String,
    val timestampEpochMs: Long,
)
