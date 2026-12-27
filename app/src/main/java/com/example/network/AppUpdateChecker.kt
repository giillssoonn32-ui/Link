package com.example.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class UpdateCheckStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    ERROR
}

data class UpdateCheckResult(
    val status: UpdateCheckStatus = UpdateCheckStatus.IDLE,
    val currentVersion: String = "1.0",
    val latestVersion: String? = null,
    val releaseNotes: String? = null,
    val releaseUrl: String? = null,
    val message: String = "",
    val checkedAtMillis: Long? = null
)

object AppUpdateChecker {
    const val DEFAULT_REPO_PATH = "giillssoonn32-ui/Link"
    const val DEFAULT_RELEASES_API_URL = "https://api.github.com/repos/$DEFAULT_REPO_PATH/releases/latest"
    const val DEFAULT_ACTIONS_URL = "https://github.com/$DEFAULT_REPO_PATH/actions"
    const val DEFAULT_RELEASES_PAGE_URL = "https://github.com/$DEFAULT_REPO_PATH/releases"

    internal fun compareVersions(candidate: String, current: String): Int {
        val left = parseVersionSegments(candidate)
        val right = parseVersionSegments(current)
        val maxLen = maxOf(left.size, right.size)
        for (i in 0 until maxLen) {
            val l = left.getOrElse(i) { 0 }
            val r = right.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    internal fun parseVersionSegments(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val numericPrefix = cleaned.substringBefore("-").substringBefore("+")
        val segments = numericPrefix.split(".").mapNotNull { it.trim().toIntOrNull() }
        return if (segments.isEmpty()) listOf(0) else segments
    }

    internal fun parseGitHubReleaseJson(
        rawJson: String,
        currentVersion: String,
        checkedAtMillis: Long = System.currentTimeMillis()
    ): UpdateCheckResult {
        val obj = JSONObject(rawJson)
        val tagName = obj.optString("tag_name", "").trim()
        val htmlUrl = obj.optString("html_url", "").trim().ifBlank { DEFAULT_RELEASES_PAGE_URL }
        val body = obj.optString("body", "").trim().take(500)

        if (tagName.isBlank()) {
            return UpdateCheckResult(
                status = UpdateCheckStatus.UP_TO_DATE,
                currentVersion = currentVersion,
                releaseUrl = htmlUrl,
                message = "Você está usando a versão v$currentVersion. Nenhuma versão mais nova foi publicada ainda.",
                checkedAtMillis = checkedAtMillis
            )
        }

        val cmp = compareVersions(tagName, currentVersion)
        return if (cmp > 0) {
            UpdateCheckResult(
                status = UpdateCheckStatus.UPDATE_AVAILABLE,
                currentVersion = currentVersion,
                latestVersion = tagName,
                releaseNotes = body.ifBlank { null },
                releaseUrl = htmlUrl,
                message = "Nova atualização disponível: $tagName (você está na v$currentVersion).",
                checkedAtMillis = checkedAtMillis
            )
        } else {
            UpdateCheckResult(
                status = UpdateCheckStatus.UP_TO_DATE,
                currentVersion = currentVersion,
                latestVersion = tagName,
                releaseNotes = body.ifBlank { null },
                releaseUrl = htmlUrl,
                message = "NexoLocal está atualizado (v$currentVersion).",
                checkedAtMillis = checkedAtMillis
            )
        }
    }

    internal fun resolveApiUrl(userUrl: String): String {
        val trimmed = userUrl.trim()
        if (trimmed.isEmpty()) return DEFAULT_RELEASES_API_URL
        if (trimmed.contains("api.github.com/")) return trimmed
        // Convert standard GitHub repo URL (https://github.com/owner/repo) to latest release API URL.
        val repoRegex = Regex("""github\.com/([^/]+/[^/]+)""")
        val match = repoRegex.find(trimmed)
        if (match != null) {
            val ownerRepo = match.groupValues[1].removeSuffix(".git").substringBefore("/") +
                "/" + match.groupValues[1].removeSuffix(".git").substringAfter("/")
            return "https://api.github.com/repos/$ownerRepo/releases/latest"
        }
        return trimmed
    }

    suspend fun checkForUpdates(
        currentVersion: String,
        sourceUrl: String = DEFAULT_RELEASES_API_URL
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val apiUrl = resolveApiUrl(sourceUrl)
        val now = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "NexoLocal-Android/$currentVersion")
            }

            when (conn.responseCode) {
                in 200..299 -> {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseGitHubReleaseJson(body, currentVersion, now)
                }

                404 -> {
                    UpdateCheckResult(
                        status = UpdateCheckStatus.UP_TO_DATE,
                        currentVersion = currentVersion,
                        releaseUrl = DEFAULT_ACTIONS_URL,
                        message = "Nenhuma release oficial publicada ainda para v$currentVersion. Use \"Abrir downloads (GitHub)\" para baixar o último NexoLocal-APK compilado.",
                        checkedAtMillis = now
                    )
                }

                else -> {
                    UpdateCheckResult(
                        status = UpdateCheckStatus.ERROR,
                        currentVersion = currentVersion,
                        releaseUrl = DEFAULT_ACTIONS_URL,
                        message = "Não foi possível consultar agora (HTTP ${conn.responseCode}). Verifique a internet ou abra o GitHub manualmente.",
                        checkedAtMillis = now
                    )
                }
            }
        } catch (_: Exception) {
            UpdateCheckResult(
                status = UpdateCheckStatus.ERROR,
                currentVersion = currentVersion,
                releaseUrl = DEFAULT_ACTIONS_URL,
                message = "Sem conexão para verificar atualizações. Conecte à internet ou abra a página do GitHub quando estiver online.",
                checkedAtMillis = now
            )
        } finally {
            conn?.disconnect()
        }
    }
}
