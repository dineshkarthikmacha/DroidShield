package com.droidshield.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.droidshield.core.update.CloudUpdateManifest
import com.droidshield.core.update.CloudUpdateParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed class CloudUpdateCheckResult {
    data class UpdateAvailable(val manifest: CloudUpdateManifest) : CloudUpdateCheckResult()
    data class UpToDate(val currentVersionName: String) : CloudUpdateCheckResult()
    data object NotConfigured : CloudUpdateCheckResult()
    data class Error(val message: String) : CloudUpdateCheckResult()
}

sealed class CloudApkInstallResult {
    data class ReadyToInstall(val installIntent: Intent) : CloudApkInstallResult()
    data class PermissionRequired(val settingsIntent: Intent) : CloudApkInstallResult()
    data class Error(val message: String) : CloudApkInstallResult()
}

class CloudAppUpdater(private val context: Context) {

    private val prefs = context.getSharedPreferences("droidshield_ota", Context.MODE_PRIVATE)

    fun getManifestUrl(): String = prefs.getString(KEY_MANIFEST_URL, "") ?: ""

    fun setManifestUrl(url: String) {
        prefs.edit().putString(KEY_MANIFEST_URL, url.trim()).apply()
    }

    suspend fun checkForUpdate(currentVersionCode: Int, currentVersionName: String): CloudUpdateCheckResult {
        val urlStr = getManifestUrl()
        if (urlStr.isBlank()) return CloudUpdateCheckResult.NotConfigured
        if (!urlStr.startsWith("https://")) {
            return CloudUpdateCheckResult.Error("Cloud update URL must use HTTPS.")
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@runCatching CloudUpdateCheckResult.Error("Update server returned HTTP $code.")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val manifest = CloudUpdateParser.parseManifestJson(body)
                    ?: return@runCatching CloudUpdateCheckResult.Error("Invalid update manifest JSON.")
                if (CloudUpdateParser.isNewerAvailable(currentVersionCode, manifest)) {
                    CloudUpdateCheckResult.UpdateAvailable(manifest)
                } else {
                    CloudUpdateCheckResult.UpToDate(currentVersionName)
                }
            }.getOrElse {
                CloudUpdateCheckResult.Error(it.message ?: "Failed to check cloud updates.")
            }
        }
    }

    suspend fun downloadAndPrepareInstall(manifest: CloudUpdateManifest): CloudApkInstallResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return CloudApkInstallResult.PermissionRequired(intent)
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "droidshield-${manifest.versionCode}.apk")
                val conn = (URL(manifest.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }
                if (conn.responseCode !in 200..299) {
                    return@runCatching CloudApkInstallResult.Error("APK download failed (HTTP ${conn.responseCode}).")
                }

                val digest = MessageDigest.getInstance("SHA-256")
                conn.inputStream.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                        }
                    }
                }

                if (manifest.sha256.isNotBlank()) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(manifest.sha256, ignoreCase = true)) {
                        apkFile.delete()
                        return@runCatching CloudApkInstallResult.Error("APK SHA-256 verification failed.")
                    }
                }

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile,
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                CloudApkInstallResult.ReadyToInstall(installIntent)
            }.getOrElse {
                CloudApkInstallResult.Error(it.message ?: "Cloud APK download failed.")
            }
        }
    }

    companion object {
        private const val KEY_MANIFEST_URL = "cloud_manifest_url"
    }
}
