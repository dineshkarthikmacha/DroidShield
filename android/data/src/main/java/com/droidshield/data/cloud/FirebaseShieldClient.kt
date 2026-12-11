package com.droidshield.data.cloud

import android.content.Context
import android.net.Uri
import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.CommandStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.DeviceRecord
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.models.SecurityIncident
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.tasks.await
import java.io.File

sealed class CloudSyncResult<out T> {
    data class Success<T>(val value: T) : CloudSyncResult<T>()
    data object NotConfigured : CloudSyncResult<Nothing>()
    data object Unauthenticated : CloudSyncResult<Nothing>()
    data class Failure(val message: String) : CloudSyncResult<Nothing>()
}

class FirebaseShieldClient(private val context: Context) {

    fun isFirebaseConfigured(): Boolean {
        return runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                true
            } else {
                FirebaseApp.initializeApp(context) != null
            }
        }.getOrDefault(false)
    }

    fun currentUserUid(): String? {
        if (!isFirebaseConfigured()) return null
        return FirebaseAuth.getInstance().currentUser?.uid
    }

    fun currentUserEmail(): String? {
        if (!isFirebaseConfigured()) return null
        return FirebaseAuth.getInstance().currentUser?.email
    }

    suspend fun signIn(email: String, password: String): CloudSyncResult<Pair<String, String?>> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        return runCatching {
            val result = FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: error("Sign-in succeeded without user record.")
            CloudSyncResult.Success(user.uid to user.email)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Authentication failed.") }
    }

    suspend fun register(email: String, password: String): CloudSyncResult<Pair<String, String?>> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        return runCatching {
            val result = FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: error("Registration succeeded without user record.")
            user.sendEmailVerification()
            FirebaseFirestore.getInstance().collection("owners").document(user.uid).set(
                mapOf(
                    "uid" to user.uid,
                    "email" to (user.email ?: email.trim()),
                    "alertEmail" to (user.email ?: email.trim()),
                    "emailAlertsEnabled" to false,
                    "pushAlertsEnabled" to true,
                    "updatedAtEpochMs" to System.currentTimeMillis(),
                ),
            ).await()
            CloudSyncResult.Success(user.uid to user.email)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Registration failed.") }
    }

    fun signOut() {
        if (isFirebaseConfigured()) {
            FirebaseAuth.getInstance().signOut()
        }
    }

    suspend fun fetchFcmToken(): CloudSyncResult<String> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        return runCatching {
            val token = FirebaseMessaging.getInstance().token.await()
            CloudSyncResult.Success(token)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Unable to fetch FCM token.") }
    }

    suspend fun upsertDevice(device: DeviceRecord, registrationNonce: String): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        return runCatching {
            val capsMap = device.capabilities.associate { it.id to it.status.name }
            val payload = hashMapOf<String, Any?>(
                "deviceId" to device.deviceId,
                "ownerUid" to uid,
                "ownerEmail" to currentUserEmail(),
                "deviceName" to device.deviceName,
                "manufacturer" to device.manufacturer,
                "model" to device.model,
                "osVersion" to device.osVersion,
                "funtouchVersion" to device.funtouchVersion,
                "armed" to device.armed,
                "stolenMode" to device.stolenMode,
                "alarmActive" to device.alarmActive,
                "deviceAdminEnabled" to device.deviceAdminEnabled,
                "batteryUnrestricted" to device.batteryUnrestricted,
                "failedUnlockCount" to device.failedUnlockCount,
                "fcmToken" to device.fcmToken,
                "registrationNonce" to registrationNonce,
                "capabilities" to capsMap,
                "lastSeenEpochMs" to device.lastSeenEpochMs,
            )
            device.lastKnownLocation?.let { loc ->
                payload["lastKnownLocation"] = mapOf(
                    "locationId" to loc.locationId,
                    "latitude" to loc.latitude,
                    "longitude" to loc.longitude,
                    "accuracyMeters" to loc.accuracyMeters,
                    "provider" to loc.provider,
                    "recordedAtEpochMs" to loc.recordedAtEpochMs,
                )
            }
            FirebaseFirestore.getInstance()
                .collection("devices")
                .document(device.deviceId)
                .set(payload)
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Device registration failed.") }
    }

    suspend fun pushLocation(sample: LocationSample): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        return runCatching {
            val db = FirebaseFirestore.getInstance()
            val payload = mapOf(
                "locationId" to sample.locationId,
                "deviceId" to sample.deviceId,
                "ownerUid" to uid,
                "latitude" to sample.latitude,
                "longitude" to sample.longitude,
                "accuracyMeters" to sample.accuracyMeters,
                "provider" to sample.provider,
                "recordedAtEpochMs" to sample.recordedAtEpochMs,
            )
            db.collection("devices")
                .document(sample.deviceId)
                .collection("locations")
                .document(sample.locationId)
                .set(payload)
                .await()

            db.collection("devices")
                .document(sample.deviceId)
                .update(
                    mapOf(
                        "lastKnownLocation" to payload,
                        "lastSeenEpochMs" to sample.recordedAtEpochMs,
                    ),
                )
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Location upload failed.") }
    }

    suspend fun pushIncident(incident: SecurityIncident): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        return runCatching {
            val payload = hashMapOf<String, Any?>(
                "incidentId" to incident.incidentId,
                "deviceId" to incident.deviceId,
                "ownerUid" to uid,
                "type" to incident.type.name,
                "severity" to incident.severity.name,
                "summary" to incident.summary,
                "occurredAtEpochMs" to incident.occurredAtEpochMs,
                "latitude" to incident.latitude,
                "longitude" to incident.longitude,
                "evidenceId" to incident.evidenceId,
                "evidenceRefs" to incident.evidenceRefs,
                "processingStatus" to incident.processingStatus.name,
            )
            FirebaseFirestore.getInstance()
                .collection("incidents")
                .document(incident.incidentId)
                .set(payload)
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Incident upload failed.") }
    }

    suspend fun uploadEvidence(record: EvidenceRecord): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        val file = File(record.localPath)
        if (!file.exists()) return CloudSyncResult.Failure("Local evidence file not found.")

        return runCatching {
            val storagePath = "evidence/$uid/${record.deviceId}/${file.name}"
            val storageRef = FirebaseStorage.getInstance().reference.child(storagePath)
            storageRef.putFile(Uri.fromFile(file)).await()

            FirebaseFirestore.getInstance()
                .collection("evidence")
                .document(record.evidenceId)
                .set(
                    mapOf(
                        "evidenceId" to record.evidenceId,
                        "deviceId" to record.deviceId,
                        "ownerUid" to uid,
                        "incidentId" to record.incidentId,
                        "storagePath" to storagePath,
                        "mimeType" to record.mimeType,
                        "capturedAtEpochMs" to record.capturedAtEpochMs,
                        "authorizationNote" to record.authorizationNote,
                    ),
                )
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Evidence upload failed.") }
    }

    suspend fun pushAuditLog(entry: AuditLogEntry): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        return runCatching {
            FirebaseFirestore.getInstance()
                .collection("auditLogs")
                .document(entry.id)
                .set(
                    mapOf(
                        "ownerUid" to uid,
                        "deviceId" to entry.deviceId,
                        "action" to entry.action,
                        "detail" to entry.detail,
                        "timestampEpochMs" to entry.timestampEpochMs,
                    ),
                )
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Audit log upload failed.") }
    }

    suspend fun acknowledgeCommand(command: RemoteCommand): CloudSyncResult<Boolean> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserUid() ?: return CloudSyncResult.Unauthenticated
        return runCatching {
            val db = FirebaseFirestore.getInstance()
            val commandRef = db.collection("commands").document(command.commandId)
            val now = System.currentTimeMillis()
            val claimed = db.runTransaction { transaction ->
                val snapshot = transaction.get(commandRef)
                val data = snapshot.data
                if (!snapshot.exists() ||
                    data?.get("ownerUid") != uid ||
                    data["deviceId"] != command.deviceId ||
                    data["nonce"] != command.nonce ||
                    data["status"] !in listOf("PENDING", "DELIVERED")
                ) {
                    false
                } else {
                    val expiresAt = (data["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
                    if (expiresAt <= now) {
                        transaction.update(
                            commandRef,
                            mapOf(
                                "status" to "FAILED",
                                "resultMessage" to "Command expired before device acknowledgement.",
                                "failedAtEpochMs" to now,
                            ),
                        )
                        false
                    } else {
                        transaction.update(
                            commandRef,
                            mapOf(
                                "status" to "ACKNOWLEDGED",
                                "acknowledgedAtEpochMs" to now,
                            ),
                        )
                        true
                    }
                }
            }.await()
            CloudSyncResult.Success(claimed)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Unable to acknowledge remote command.") }
    }

    suspend fun updateCommandStatus(
        commandId: String,
        status: CommandStatus,
        resultMessage: String,
    ): CloudSyncResult<Unit> {
        if (!isFirebaseConfigured()) return CloudSyncResult.NotConfigured
        if (currentUserUid() == null) return CloudSyncResult.Unauthenticated
        return runCatching {
            FirebaseFirestore.getInstance()
                .collection("commands")
                .document(commandId)
                .update(
                    buildMap<String, Any> {
                        val now = System.currentTimeMillis()
                        put("status", status.name)
                        put("resultMessage", resultMessage)
                        when (status) {
                            CommandStatus.EXECUTED -> put("executedAtEpochMs", now)
                            CommandStatus.FAILED -> put("failedAtEpochMs", now)
                            CommandStatus.REJECTED -> put("rejectedAtEpochMs", now)
                            CommandStatus.DELIVERED -> put("deliveredAtEpochMs", now)
                            CommandStatus.PENDING, CommandStatus.ACKNOWLEDGED -> Unit
                        }
                    },
                )
                .await()
            CloudSyncResult.Success(Unit)
        }.getOrElse { CloudSyncResult.Failure(it.message ?: "Command status update failed.") }
    }

    fun observePendingCommands(
        deviceId: String,
        onCommand: (RemoteCommand) -> Unit,
    ): ListenerRegistration? {
        if (!isFirebaseConfigured()) return null
        // Firestore rules are authorization checks, not result filters. Include ownerUid
        // so the query can prove every returned command belongs to the signed-in owner.
        val ownerUid = currentUserUid() ?: return null
        return FirebaseFirestore.getInstance()
            .collection("commands")
            .whereEqualTo("ownerUid", ownerUid)
            .whereEqualTo("deviceId", deviceId)
            .whereIn("status", listOf("PENDING", "DELIVERED"))
            .addSnapshotListener { snapshots, _ ->
                snapshots?.documents?.forEach { doc ->
                    val typeName = doc.getString("commandType") ?: return@forEach
                    val type = runCatching { CommandType.valueOf(typeName) }.getOrNull() ?: return@forEach
                    val nonce = doc.getString("nonce") ?: return@forEach
                    val issuedAt = doc.getLong("issuedAtEpochMs") ?: 0L
                    val expiresAt = doc.getLong("expiresAtEpochMs") ?: 0L
                    onCommand(
                        RemoteCommand(
                            commandId = doc.id,
                            deviceId = deviceId,
                            commandType = type,
                            nonce = nonce,
                            issuedAtEpochMs = issuedAt,
                            expiresAtEpochMs = expiresAt,
                            status = CommandStatus.PENDING,
                        ),
                    )
                }
            }
    }
}
