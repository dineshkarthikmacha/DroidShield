package com.droidshield.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.ContextCompat
import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.IncidentProcessingStatus
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.ProtectionSettings
import com.droidshield.core.models.SecurityIncident
import com.droidshield.core.models.Severity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LocalShieldStore(context: Context) {

    // Device-protected storage keeps anti-theft state available even in Direct Boot / before first unlock.
    private val storageContext: Context =
        ContextCompat.createDeviceProtectedStorageContext(context.applicationContext)
            ?: context.applicationContext

    private val prefs: SharedPreferences =
        storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "ds-${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun getRegistrationNonce(): String {
        val existing = prefs.getString(KEY_REG_NONCE, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_REG_NONCE, created).apply()
        return created
    }

    fun getOwnerUid(): String? = prefs.getString(KEY_OWNER_UID, null)
    fun getOwnerEmail(): String? = prefs.getString(KEY_OWNER_EMAIL, null)

    fun setOwnerSession(uid: String?, email: String?) {
        prefs.edit()
            .putString(KEY_OWNER_UID, uid)
            .putString(KEY_OWNER_EMAIL, email)
            .apply()
    }

    fun isAlarmActive(): Boolean = prefs.getBoolean(KEY_ALARM_ACTIVE, false)
    fun setAlarmActive(active: Boolean) {
        prefs.edit().putBoolean(KEY_ALARM_ACTIVE, active).apply()
    }

    fun getFailedUnlockCount(): Int = prefs.getInt(KEY_FAILED_UNLOCKS, 0)
    fun setFailedUnlockCount(count: Int) {
        prefs.edit().putInt(KEY_FAILED_UNLOCKS, count).apply()
    }

    fun getProtectionSettings(): ProtectionSettings {
        val trustedRaw = prefs.getString(KEY_TRUSTED_DEVICES, null)
        val trustedList = trustedRaw
            ?.split("|")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        return ProtectionSettings(
            armed = prefs.getBoolean(KEY_ARMED, false),
            stolenMode = prefs.getBoolean(KEY_STOLEN, false),
            locationTrackingEnabled = prefs.getBoolean(KEY_LOCATION_TRACKING, false),
            autoCaptureEnabled = prefs.getBoolean(KEY_AUTO_CAPTURE_REMOTE, false),
            motionAlertEnabled = prefs.getBoolean(KEY_MOTION_ENABLED, true),
            chargerUnplugAlertEnabled = prefs.getBoolean(KEY_CHARGER_ENABLED, true),
            failedUnlockThreshold = prefs.getInt(KEY_FAILED_THRESHOLD, 3),
            autoCaptureOnThreshold = prefs.getBoolean(KEY_AUTO_CAPTURE, false),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_BOOT, true),
            ownerPinHash = prefs.getString(KEY_OWNER_PIN_HASH, "") ?: "",
            emailAlertsEnabled = prefs.getBoolean(KEY_EMAIL_ALERTS, false),
            pushAlertsEnabled = prefs.getBoolean(KEY_PUSH_ALERTS, true),
            evidenceRetentionDays = prefs.getInt(KEY_EVIDENCE_RETENTION_DAYS, 30),
            stripExifMetadata = prefs.getBoolean(KEY_STRIP_EXIF, true),
            trustedDeviceLabels = trustedList,
        )
    }

    fun saveProtectionSettings(settings: ProtectionSettings) {
        prefs.edit()
            .putBoolean(KEY_ARMED, settings.armed)
            .putBoolean(KEY_STOLEN, settings.stolenMode)
            .putBoolean(KEY_LOCATION_TRACKING, settings.locationTrackingEnabled)
            .putBoolean(KEY_AUTO_CAPTURE_REMOTE, settings.autoCaptureEnabled)
            .putBoolean(KEY_MOTION_ENABLED, settings.motionAlertEnabled)
            .putBoolean(KEY_CHARGER_ENABLED, settings.chargerUnplugAlertEnabled)
            .putInt(KEY_FAILED_THRESHOLD, settings.failedUnlockThreshold)
            .putBoolean(KEY_AUTO_CAPTURE, settings.autoCaptureOnThreshold)
            .putBoolean(KEY_AUTO_BOOT, settings.autoStartOnBoot)
            .putString(KEY_OWNER_PIN_HASH, settings.ownerPinHash)
            .putBoolean(KEY_EMAIL_ALERTS, settings.emailAlertsEnabled)
            .putBoolean(KEY_PUSH_ALERTS, settings.pushAlertsEnabled)
            .putInt(KEY_EVIDENCE_RETENTION_DAYS, settings.evidenceRetentionDays)
            .putBoolean(KEY_STRIP_EXIF, settings.stripExifMetadata)
            .putString(KEY_TRUSTED_DEVICES, settings.trustedDeviceLabels.joinToString("|"))
            .apply()
    }

    fun getSeenNonces(): Set<String> = prefs.getStringSet(KEY_SEEN_NONCES, emptySet()) ?: emptySet()

    fun addSeenNonce(nonce: String) {
        val current = getSeenNonces().toMutableList()
        if (!current.contains(nonce)) {
            current.add(0, nonce)
        }
        val trimmed = current.take(MAX_NONCES).toSet()
        prefs.edit().putStringSet(KEY_SEEN_NONCES, trimmed).apply()
    }

    fun getLocations(): List<LocationSample> {
        val raw = prefs.getString(KEY_LOCATIONS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        LocationSample(
                            locationId = obj.getString("locationId"),
                            deviceId = obj.getString("deviceId"),
                            latitude = obj.getDouble("latitude"),
                            longitude = obj.getDouble("longitude"),
                            accuracyMeters = obj.optDouble("accuracyMeters", 0.0).toFloat(),
                            provider = obj.optString("provider", "unknown"),
                            recordedAtEpochMs = obj.getLong("recordedAtEpochMs"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun appendLocation(sample: LocationSample): List<LocationSample> {
        val updated = (listOf(sample) + getLocations()).take(MAX_LOCATIONS)
        val arr = JSONArray()
        updated.forEach { loc ->
            arr.put(
                JSONObject().apply {
                    put("locationId", loc.locationId)
                    put("deviceId", loc.deviceId)
                    put("latitude", loc.latitude)
                    put("longitude", loc.longitude)
                    put("accuracyMeters", loc.accuracyMeters.toDouble())
                    put("provider", loc.provider)
                    put("recordedAtEpochMs", loc.recordedAtEpochMs)
                },
            )
        }
        prefs.edit().putString(KEY_LOCATIONS, arr.toString()).apply()
        return updated
    }

    fun getIncidents(): List<SecurityIncident> {
        val raw = prefs.getString(KEY_INCIDENTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val refsJson = obj.optJSONArray("evidenceRefs")
                    val refs = buildList {
                        if (refsJson != null) {
                            for (j in 0 until refsJson.length()) {
                                add(refsJson.getString(j))
                            }
                        }
                    }
                    val statusName = obj.optString("processingStatus", IncidentProcessingStatus.RECORDED.name)
                    val status = runCatching { IncidentProcessingStatus.valueOf(statusName) }
                        .getOrDefault(IncidentProcessingStatus.RECORDED)
                    add(
                        SecurityIncident(
                            incidentId = obj.getString("incidentId"),
                            deviceId = obj.getString("deviceId"),
                            type = IncidentType.valueOf(obj.getString("type")),
                            severity = Severity.valueOf(obj.getString("severity")),
                            summary = obj.getString("summary"),
                            occurredAtEpochMs = obj.getLong("occurredAtEpochMs"),
                            latitude = if (obj.has("latitude") && !obj.isNull("latitude")) obj.getDouble("latitude") else null,
                            longitude = if (obj.has("longitude") && !obj.isNull("longitude")) obj.getDouble("longitude") else null,
                            evidenceId = obj.optString("evidenceId").takeIf { it.isNotBlank() },
                            evidenceRefs = refs,
                            processingStatus = status,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveIncidents(list: List<SecurityIncident>): List<SecurityIncident> {
        val trimmed = list.take(MAX_INCIDENTS)
        val arr = JSONArray()
        trimmed.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("incidentId", item.incidentId)
                    put("deviceId", item.deviceId)
                    put("type", item.type.name)
                    put("severity", item.severity.name)
                    put("summary", item.summary)
                    put("occurredAtEpochMs", item.occurredAtEpochMs)
                    if (item.latitude != null) put("latitude", item.latitude)
                    if (item.longitude != null) put("longitude", item.longitude)
                    if (item.evidenceId != null) put("evidenceId", item.evidenceId)
                    put("evidenceRefs", JSONArray(item.evidenceRefs))
                    put("processingStatus", item.processingStatus.name)
                },
            )
        }
        prefs.edit().putString(KEY_INCIDENTS, arr.toString()).apply()
        return trimmed
    }

    fun appendIncident(incident: SecurityIncident): List<SecurityIncident> {
        return saveIncidents(listOf(incident) + getIncidents().filterNot { it.incidentId == incident.incidentId })
    }

    fun updateIncident(updated: SecurityIncident): List<SecurityIncident> {
        val existing = getIncidents()
        val replaced = existing.map { if (it.incidentId == updated.incidentId) updated else it }
        return saveIncidents(replaced)
    }

    fun getEvidence(): List<EvidenceRecord> {
        val raw = prefs.getString(KEY_EVIDENCE, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        EvidenceRecord(
                            evidenceId = obj.getString("evidenceId"),
                            deviceId = obj.getString("deviceId"),
                            incidentId = obj.optString("incidentId").takeIf { it.isNotBlank() },
                            localPath = obj.getString("localPath"),
                            storagePath = obj.getString("storagePath"),
                            mimeType = obj.getString("mimeType"),
                            capturedAtEpochMs = obj.getLong("capturedAtEpochMs"),
                            uploadedToCloud = obj.optBoolean("uploadedToCloud", false),
                            authorizationNote = obj.optString("authorizationNote", ""),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun appendEvidence(record: EvidenceRecord): List<EvidenceRecord> {
        val updated = (listOf(record) + getEvidence().filterNot { it.evidenceId == record.evidenceId })
            .take(MAX_EVIDENCE)
        return saveEvidenceList(updated)
    }

    fun purgeExpiredEvidence(retentionDays: Int, nowEpochMs: Long = System.currentTimeMillis()): List<EvidenceRecord> {
        val cutoff = nowEpochMs - retentionDays.toLong() * 86_400_000L
        val current = getEvidence()
        val (kept, expired) = current.partition { it.capturedAtEpochMs >= cutoff }
        expired.forEach { rec -> runCatching { File(rec.localPath).delete() } }
        return saveEvidenceList(kept)
    }

    private fun saveEvidenceList(list: List<EvidenceRecord>): List<EvidenceRecord> {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("evidenceId", item.evidenceId)
                    put("deviceId", item.deviceId)
                    if (item.incidentId != null) put("incidentId", item.incidentId)
                    put("localPath", item.localPath)
                    put("storagePath", item.storagePath)
                    put("mimeType", item.mimeType)
                    put("capturedAtEpochMs", item.capturedAtEpochMs)
                    put("uploadedToCloud", item.uploadedToCloud)
                    put("authorizationNote", item.authorizationNote)
                },
            )
        }
        prefs.edit().putString(KEY_EVIDENCE, arr.toString()).apply()
        return list
    }

    fun getAuditLogs(): List<AuditLogEntry> {
        val raw = prefs.getString(KEY_AUDIT_LOGS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        AuditLogEntry(
                            id = obj.getString("id"),
                            deviceId = obj.getString("deviceId"),
                            action = obj.getString("action"),
                            detail = obj.getString("detail"),
                            timestampEpochMs = obj.getLong("timestampEpochMs"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun appendAuditLog(entry: AuditLogEntry): List<AuditLogEntry> {
        val updated = (listOf(entry) + getAuditLogs()).take(MAX_AUDIT_LOGS)
        val arr = JSONArray()
        updated.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("deviceId", item.deviceId)
                    put("action", item.action)
                    put("detail", item.detail)
                    put("timestampEpochMs", item.timestampEpochMs)
                },
            )
        }
        prefs.edit().putString(KEY_AUDIT_LOGS, arr.toString()).apply()
        return updated
    }

    companion object {
        private const val PREFS_NAME = "droidshield_local_store"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_REG_NONCE = "registration_nonce"
        private const val KEY_OWNER_UID = "owner_uid"
        private const val KEY_OWNER_EMAIL = "owner_email"
        private const val KEY_ALARM_ACTIVE = "alarm_active"
        private const val KEY_FAILED_UNLOCKS = "failed_unlocks"
        private const val KEY_ARMED = "armed"
        private const val KEY_STOLEN = "stolen_mode"
        private const val KEY_LOCATION_TRACKING = "location_tracking_enabled"
        private const val KEY_AUTO_CAPTURE_REMOTE = "auto_capture_enabled"
        private const val KEY_MOTION_ENABLED = "motion_alert_enabled"
        private const val KEY_CHARGER_ENABLED = "charger_alert_enabled"
        private const val KEY_FAILED_THRESHOLD = "failed_unlock_threshold"
        private const val KEY_AUTO_CAPTURE = "auto_capture_on_threshold"
        private const val KEY_AUTO_BOOT = "auto_start_on_boot"
        private const val KEY_OWNER_PIN_HASH = "owner_pin_hash"
        private const val KEY_EMAIL_ALERTS = "email_alerts_enabled"
        private const val KEY_PUSH_ALERTS = "push_alerts_enabled"
        private const val KEY_EVIDENCE_RETENTION_DAYS = "evidence_retention_days"
        private const val KEY_STRIP_EXIF = "strip_exif_metadata"
        private const val KEY_TRUSTED_DEVICES = "trusted_devices"
        private const val KEY_SEEN_NONCES = "seen_nonces"
        private const val KEY_LOCATIONS = "locations_json"
        private const val KEY_INCIDENTS = "incidents_json"
        private const val KEY_EVIDENCE = "evidence_json"
        private const val KEY_AUDIT_LOGS = "audit_logs_json"

        private const val MAX_LOCATIONS = 200
        private const val MAX_INCIDENTS = 150
        private const val MAX_EVIDENCE = 50
        private const val MAX_AUDIT_LOGS = 200
        private const val MAX_NONCES = 200
    }
}
