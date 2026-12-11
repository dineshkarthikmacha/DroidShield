package com.droidshield.core.update

import org.json.JSONObject

data class CloudUpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val releaseNotes: String,
)

object CloudUpdateParser {
    fun parseManifestJson(rawJson: String): CloudUpdateManifest? {
        return runCatching {
            val obj = JSONObject(rawJson)
            val code = obj.getInt("versionCode")
            val name = obj.getString("versionName")
            val url = obj.getString("apkUrl")
            val sha = obj.optString("sha256", "")
            val notes = obj.optString("releaseNotes", "")
            if (code <= 0 || name.isBlank() || !url.startsWith("https://")) {
                null
            } else {
                CloudUpdateManifest(
                    versionCode = code,
                    versionName = name,
                    apkUrl = url,
                    sha256 = sha.lowercase(),
                    releaseNotes = notes,
                )
            }
        }.getOrNull()
    }

    fun isNewerAvailable(currentVersionCode: Int, manifest: CloudUpdateManifest): Boolean {
        return manifest.versionCode > currentVersionCode
    }
}
