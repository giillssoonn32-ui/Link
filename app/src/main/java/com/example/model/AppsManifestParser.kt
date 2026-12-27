package com.example.model

import org.json.JSONArray
import org.json.JSONObject

data class RecoveredAppItem(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val playStoreUrl: String
)

data class RecoveredAppsReport(
    val sourceDevice: String,
    val androidVersion: String,
    val apps: List<RecoveredAppItem>
)

object AppsManifestParser {
    fun parse(rawJson: String): Result<RecoveredAppsReport> = runCatching {
        val obj = JSONObject(rawJson)
        val device = obj.optString("dispositivo", "Dispositivo Android").ifBlank { "Dispositivo Android" }
        val androidVer = obj.optString("android", "")
        val arr = obj.optJSONArray("aplicativos") ?: JSONArray()
        val apps = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val pkg = item.optString("pacote").trim()
                if (pkg.isEmpty()) continue
                val name = item.optString("nome", pkg).ifBlank { pkg }
                val version = item.optString("versao", "")
                val url = item.optString("playStoreUrl")
                    .ifBlank { "https://play.google.com/store/apps/details?id=$pkg" }
                add(
                    RecoveredAppItem(
                        appName = name,
                        packageName = pkg,
                        versionName = version,
                        playStoreUrl = url
                    )
                )
            }
        }
        RecoveredAppsReport(
            sourceDevice = device,
            androidVersion = androidVer,
            apps = apps.sortedBy { it.appName.lowercase() }
        )
    }
}
