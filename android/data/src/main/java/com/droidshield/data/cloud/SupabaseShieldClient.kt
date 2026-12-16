package com.droidshield.data.cloud

import com.droidshield.core.models.AuditLogEntry
import com.droidshield.core.models.CommandStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.DeviceRecord
import com.droidshield.core.models.EvidenceRecord
import com.droidshield.core.models.LocationSample
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.models.SecurityIncident
import com.droidshield.core.security.CommandSigning
import com.droidshield.data.BuildConfig
import com.droidshield.data.security.DeviceKeyManager
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.FilterOperation
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.storage
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

sealed class CloudSyncResult<out T> {
    data class Success<T>(val value: T) : CloudSyncResult<T>()
    data object NotConfigured : CloudSyncResult<Nothing>()
    data object Unauthenticated : CloudSyncResult<Nothing>()
    data class Failure(val message: String) : CloudSyncResult<Nothing>()
}

class SupabaseShieldClient {

    private val configuredSupabaseUrl = BuildConfig.SUPABASE_URL.trim()
    private val configuredSupabasePublishableKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

    fun isConfigured(): Boolean =
        configuredSupabaseUrl.isNotBlank() &&
            configuredSupabasePublishableKey.isNotBlank()

    private val supabase: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = configuredSupabaseUrl,
            supabaseKey = configuredSupabasePublishableKey,
        ) {
            httpEngine = OkHttp.create()
            install(Auth) {
                autoLoadFromStorage = true
                autoSaveToStorage = true
                alwaysAutoRefresh = true
            }
            install(Postgrest)
            install(Realtime)
            install(Storage)
            install(Functions)
        }
    }

    private val keyManager by lazy { DeviceKeyManager() }

    fun currentUserId(): String? =
        if (isConfigured()) supabase.auth.currentSessionOrNull()?.user?.id else null

    fun currentUserEmail(): String? =
        if (isConfigured()) supabase.auth.currentSessionOrNull()?.user?.email else null

    fun currentAccessToken(): String? =
        if (isConfigured()) supabase.auth.currentSessionOrNull()?.accessToken else null

    suspend fun signIn(email: String, password: String): CloudSyncResult<Pair<String, String?>> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        return try {
            supabase.auth.signInWith(Email) {
                this.email = email.trim()
                this.password = password
            }
            val user = supabase.auth.currentSessionOrNull()?.user
                ?: error("Sign-in succeeded without a user session.")
            CloudSyncResult.Success(user.id to user.email)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Authentication failed.")
        }
    }

    suspend fun register(email: String, password: String): CloudSyncResult<Pair<String, String?>> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        return try {
            val createdUser = supabase.auth.signUpWith(Email) {
                this.email = email.trim()
                this.password = password
            }
            val user = supabase.auth.currentSessionOrNull()?.user ?: createdUser
                ?: error("Registration succeeded without a user record.")
            CloudSyncResult.Success(user.id to user.email)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Registration failed.")
        }
    }

    suspend fun signOut() {
        if (isConfigured()) {
            supabase.auth.signOut()
        }
    }

    suspend fun upsertDevice(device: DeviceRecord): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserId() ?: return CloudSyncResult.Unauthenticated
        return try {
            val location = device.lastKnownLocation
            supabase.from("devices").upsert(
                buildJsonObject {
                    put("id", device.deviceId)
                    put("owner_id", uid)
                    put("model", device.model)
                    put("os_version", device.osVersion)
                    put(
                        "battery",
                        device.batteryLevelPercent.takeIf { it >= 0 }?.let(::JsonPrimitive) ?: JsonNull,
                    )
                    put("latitude", location?.latitude?.let(::JsonPrimitive) ?: JsonNull)
                    put("longitude", location?.longitude?.let(::JsonPrimitive) ?: JsonNull)
                    put("service_status", device.serviceStatus)
                    put("last_seen", Instant.ofEpochMilli(device.lastSeenEpochMs).toString())
                    put("stolen_mode", device.stolenMode)
                    put("location_tracking_enabled", device.locationTrackingEnabled)
                    put("auto_capture_enabled", device.autoCaptureEnabled)
                    put("alarm_active", device.alarmActive)
                },
            ) {
                onConflict = "id"
            }
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Device sync failed.")
        }
    }

    suspend fun pushLocation(sample: LocationSample): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserId() ?: return CloudSyncResult.Unauthenticated
        return try {
            supabase.from("devices").update(
                buildJsonObject {
                    put("latitude", sample.latitude)
                    put("longitude", sample.longitude)
                    put("last_seen", Instant.ofEpochMilli(sample.recordedAtEpochMs).toString())
                },
            ) {
                filter {
                    eq("id", sample.deviceId)
                    eq("owner_id", uid)
                }
            }
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Location upload failed.")
        }
    }

    suspend fun pushIncident(incident: SecurityIncident): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserId() ?: return CloudSyncResult.Unauthenticated
        return try {
            supabase.from("incidents").insert(
                buildJsonObject {
                    put("owner_id", uid)
                    put("device_id", incident.deviceId)
                    put("event_type", incident.type.name.lowercase())
                    put("metadata", buildJsonObject {
                        put("severity", incident.severity.name)
                        put("summary", incident.summary)
                        put("latitude", incident.latitude?.let(::JsonPrimitive) ?: JsonNull)
                        put("longitude", incident.longitude?.let(::JsonPrimitive) ?: JsonNull)
                        put("incidentId", incident.incidentId)
                        put("evidenceId", incident.evidenceId?.let(::JsonPrimitive) ?: JsonNull)
                        put("evidenceRefs", JsonArray(incident.evidenceRefs.map(::JsonPrimitive)))
                    })
                },
            )
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Incident upload failed.")
        }
    }

    suspend fun uploadEvidence(record: EvidenceRecord): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserId() ?: return CloudSyncResult.Unauthenticated
        val file = File(record.localPath)
        if (!file.isFile) return CloudSyncResult.Failure("Local evidence file not found.")

        return try {
            val storagePath = "$uid/${record.deviceId}/${file.name}"
            supabase.storage.from(EVIDENCE_BUCKET).upload(storagePath, file.readBytes()) {
                upsert = true
                contentType = ContentType.Image.JPEG
            }
            supabase.from("incidents").insert(
                buildJsonObject {
                    put("owner_id", uid)
                    put("device_id", record.deviceId)
                    put("event_type", "evidence_capture")
                    put("evidence_path", storagePath)
                    put("metadata", buildJsonObject {
                        put("mimeType", record.mimeType)
                        put("authorizationNote", record.authorizationNote)
                        put("capturedAtEpochMs", record.capturedAtEpochMs)
                        put("incidentId", record.incidentId?.let(::JsonPrimitive) ?: JsonNull)
                        put("evidenceId", record.evidenceId)
                    })
                },
            )
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Evidence upload failed.")
        }
    }

    suspend fun pushAuditLog(entry: AuditLogEntry): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        val uid = currentUserId() ?: return CloudSyncResult.Unauthenticated
        return try {
            supabase.from("security_events").insert(
                buildJsonObject {
                    put("owner_id", uid)
                    put("device_id", entry.deviceId)
                    put("event_type", entry.action.lowercase())
                    put("details", buildJsonObject {
                        put("detail", entry.detail)
                        put("timestampEpochMs", entry.timestampEpochMs)
                    })
                },
            )
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Security event upload failed.")
        }
    }

    enum class ClaimOutcome { CLAIMED, ALREADY_CLAIMED, EXPIRED }

    suspend fun enrollDeviceKey(deviceId: String, registrationNonce: String): CloudSyncResult<Unit> {
        val uid = currentUserId() ?: return if (isConfigured()) {
            CloudSyncResult.Unauthenticated
        } else {
            CloudSyncResult.NotConfigured
        }
        return try {
            val signedAt = System.currentTimeMillis()
            invokeFunction(
                function = "enroll-device-key",
                body = buildJsonObject {
                    put("deviceId", deviceId)
                    put("publicKey", keyManager.publicKeySpkiBase64())
                    put("registrationNonce", registrationNonce)
                    put("signedAtEpochMs", signedAt)
                    put(
                        "signature",
                        keyManager.sign(
                            CommandSigning.enrollMessage(deviceId, uid, registrationNonce, signedAt),
                        ),
                    )
                },
            )
            when (val enrollment = isDeviceKeyEnrolled(deviceId, uid)) {
                is CloudSyncResult.Success ->
                    if (enrollment.value) {
                        CloudSyncResult.Success(Unit)
                    } else {
                        CloudSyncResult.Failure(
                            "Key enrollment returned success, but public.devices.public_key is still empty.",
                        )
                    }
                is CloudSyncResult.Failure -> enrollment
                CloudSyncResult.NotConfigured -> CloudSyncResult.NotConfigured
                CloudSyncResult.Unauthenticated -> CloudSyncResult.Unauthenticated
            }
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Device key enrollment failed.")
        }
    }

    private suspend fun isDeviceKeyEnrolled(deviceId: String, ownerId: String): CloudSyncResult<Boolean> {
        return try {
            val rows = supabase.from("devices").select {
                filter {
                    eq("id", deviceId)
                    eq("owner_id", ownerId)
                }
            }.decodeList<JsonObject>()
            val publicKey = rows.firstOrNull()?.get("public_key") as? JsonPrimitive
            CloudSyncResult.Success(publicKey?.isString == true && publicKey.content.isNotBlank())
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Could not verify device key enrollment.")
        }
    }

    suspend fun claimCommand(command: RemoteCommand): CloudSyncResult<ClaimOutcome> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        if (currentUserId() == null) return CloudSyncResult.Unauthenticated
        return try {
            val signedAt = System.currentTimeMillis()
            val response = invokeFunction(
                function = "claim-remote-command",
                body = buildJsonObject {
                    put("commandId", command.commandId)
                    put("deviceId", command.deviceId)
                    put("signedAtEpochMs", signedAt)
                    put(
                        "signature",
                        keyManager.sign(
                            CommandSigning.claimMessage(
                                command.commandId,
                                command.deviceId,
                                command.nonce,
                                signedAt,
                            ),
                        ),
                    )
                },
            ).body<JsonObject>()
            val outcome = response["outcome"]?.jsonPrimitive?.content
                ?: response["status"]?.jsonPrimitive?.content
                ?: error("Claim response omitted its outcome.")
            CloudSyncResult.Success(ClaimOutcome.valueOf(outcome))
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Unable to claim remote command.")
        }
    }

    suspend fun completeCommand(
        command: RemoteCommand,
        status: CommandStatus,
        resultMessage: String,
    ): CloudSyncResult<Unit> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        if (currentUserId() == null) return CloudSyncResult.Unauthenticated
        require(status == CommandStatus.EXECUTED || status == CommandStatus.FAILED || status == CommandStatus.REJECTED)
        return try {
            val signedAt = System.currentTimeMillis()
            val signature = keyManager.sign(
                CommandSigning.completeMessage(
                    command.commandId,
                    command.deviceId,
                    command.nonce,
                    status.name,
                    resultMessage,
                    signedAt,
                ),
            )
            invokeFunction(
                function = "complete-remote-command",
                body = buildJsonObject {
                    put("commandId", command.commandId)
                    put("deviceId", command.deviceId)
                    put("status", status.name)
                    put("resultMessage", resultMessage)
                    put("signedAtEpochMs", signedAt)
                    put("signature", signature)
                },
            )
            CloudSyncResult.Success(Unit)
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Command completion failed.")
        }
    }

    suspend fun fetchPendingCommands(deviceId: String): CloudSyncResult<List<RemoteCommand>> {
        if (!isConfigured()) return CloudSyncResult.NotConfigured
        if (currentUserId() == null) return CloudSyncResult.Unauthenticated
        return try {
            val rows = supabase.from("commands").select {
                filter {
                    eq("device_id", deviceId)
                    eq("status", "PENDING")
                }
            }.decodeList<JsonObject>()
            CloudSyncResult.Success(rows.map(::decodeCommand))
        } catch (error: Exception) {
            CloudSyncResult.Failure(error.message ?: "Pending command poll failed.")
        }
    }

    suspend fun observeCommandChanges(deviceId: String, onCommand: (RemoteCommand) -> Unit) {
        val channel = supabase.channel("commands:$deviceId")
        try {
            val inserts = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                table = "commands"
                filter(FilterOperation("device_id", FilterOperator.EQ, deviceId))
            }
            val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                table = "commands"
                filter(FilterOperation("device_id", FilterOperator.EQ, deviceId))
            }
            channel.subscribe(blockUntilSubscribed = true)
            coroutineScope {
                launch { inserts.collect { onCommand(decodeCommand(it.record)) } }
                launch { updates.collect { onCommand(decodeCommand(it.record)) } }
            }
        } finally {
            supabase.realtime.removeChannel(channel)
        }
    }

    private suspend fun invokeFunction(function: String, body: JsonObject) =
        supabase.functions.invoke(
            function = function,
            body = body,
            headers = Headers.build {
                val token = currentAccessToken() ?: error("An authenticated session is required.")
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            },
        )

    private fun decodeCommand(row: JsonObject): RemoteCommand {
        val type = when (row.requiredString("type")) {
            "remote_alarm" -> CommandType.ALARM_START
            "alarm_stop" -> CommandType.ALARM_STOP
            "remote_lock" -> CommandType.LOCK_DEVICE
            "remote_power_off" -> CommandType.REMOTE_POWER_OFF
            "capture_evidence" -> CommandType.CAPTURE_EVIDENCE
            "location_tracking_on" -> CommandType.LOCATION_TRACKING_ON
            "location_tracking_off" -> CommandType.LOCATION_TRACKING_OFF
            "auto_capture_on" -> CommandType.AUTO_CAPTURE_ON
            "auto_capture_off" -> CommandType.AUTO_CAPTURE_OFF
            "mark_stolen" -> CommandType.MARK_STOLEN
            "clear_stolen" -> CommandType.CLEAR_STOLEN
            "sync_location" -> CommandType.SYNC_LOCATION
            else -> error("Unsupported command type in Supabase row.")
        }
        val issuedAt = row.requiredString("created_at").toEpochMillis()
        val expiresAt = row["expires_at"]?.takeUnless { it is JsonNull }
            ?.jsonPrimitive?.content?.toEpochMillis()
            ?: issuedAt + DEFAULT_COMMAND_TTL_MS
        return RemoteCommand(
            commandId = row.requiredString("id"),
            deviceId = row.requiredString("device_id"),
            commandType = type,
            nonce = row.requiredString("nonce"),
            issuedAtEpochMs = issuedAt,
            expiresAtEpochMs = expiresAt,
            status = when (row.requiredString("status")) {
                "PENDING" -> CommandStatus.PENDING
                "CLAIMED" -> CommandStatus.ACKNOWLEDGED
                "EXECUTED" -> CommandStatus.EXECUTED
                "FAILED" -> CommandStatus.FAILED
                else -> error("Unsupported command status in Supabase row.")
            },
        )
    }

    private fun JsonObject.requiredString(name: String): String =
        this[name]?.jsonPrimitive?.content ?: error("Supabase row omitted $name.")

    private fun String.toEpochMillis(): Long {
        try {
            return Instant.parse(this).toEpochMilli()
        } catch (_: DateTimeParseException) {
            return OffsetDateTime.parse(this).toInstant().toEpochMilli()
        }
    }

    private companion object {
        const val EVIDENCE_BUCKET = "evidence"
        const val DEFAULT_COMMAND_TTL_MS = 300_000L
    }
}
