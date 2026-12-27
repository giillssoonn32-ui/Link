package com.example.network

import com.example.data.RecoveryRepository
import com.example.data.SaveResult
import com.example.model.InviteStatus
import com.example.model.RemoteBrowseResult
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class InviteStatusResponse(
    val status: InviteStatus,
    val token: String? = null,
    val pinRequired: Boolean = false
)

class TransferProtocolClient(
    private val repository: RecoveryRepository
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun sendInvite(
        host: String,
        port: Int,
        requestId: String,
        deviceName: String
    ): Result<InviteStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(requestId, "UTF-8")
            val encDev = URLEncoder.encode(deviceName, "UTF-8")
            val url = "http://${host.trim()}:$port/api/invite?id=$encId&device=$encDev"
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Servidor respondeu com erro (${res.code}).")
                parseInviteStatus(res.body?.string().orEmpty())
            }
        }
    }

    suspend fun checkInviteStatus(
        host: String,
        port: Int,
        requestId: String
    ): Result<InviteStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(requestId, "UTF-8")
            val url = "http://${host.trim()}:$port/api/invite/status?id=$encId"
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { res ->
                if (res.code == 404) return@use InviteStatusResponse(InviteStatus.EXPIRED, null)
                if (!res.isSuccessful) error("Falha ao consultar status do convite (${res.code}).")
                parseInviteStatus(res.body?.string().orEmpty())
            }
        }
    }

    suspend fun cancelInvite(host: String, port: Int, requestId: String) =
        withContext(Dispatchers.IO) {
            runCatching {
                val encId = URLEncoder.encode(requestId, "UTF-8")
                val url = "http://${host.trim()}:$port/api/invite/cancel?id=$encId"
                client.newCall(Request.Builder().url(url).get().build()).execute().close()
            }
        }

    suspend fun fetchManifest(
        host: String,
        port: Int,
        pin: String = "",
        token: String? = null
    ): Result<RemoteManifest> = withContext(Dispatchers.IO) {
        runCatching {
            val authQuery = buildAuthQuery(pin, token)
            val url = "http://${host.trim()}:$port/api/manifest?$authQuery"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    403 -> error("Acesso negado. Envie um novo convite ou confira o PIN.")
                    !in 200..299 -> error("Servidor respondeu com erro (${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) error("Lista de arquivos vazia ou inválida.")
                RemoteManifest.fromJson(body)
            }
        }
    }

    suspend fun browseRemote(
        host: String,
        port: Int,
        pin: String = "",
        token: String? = null,
        folderId: String = "",
        documentId: String = ""
    ): Result<RemoteBrowseResult> = withContext(Dispatchers.IO) {
        runCatching {
            val authQuery = buildAuthQuery(pin, token)
            val encFolder = URLEncoder.encode(folderId, "UTF-8")
            val encDoc = URLEncoder.encode(documentId, "UTF-8")
            val url = "http://${host.trim()}:$port/api/browse?$authQuery&folderId=$encFolder&docId=$encDoc"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    403 -> error("Acesso negado. Envie um novo convite ou confira o PIN.")
                    !in 200..299 -> error("Servidor respondeu com erro (${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) error("Resposta de pasta vazia ou inválida.")
                RemoteBrowseResult.fromJson(body)
            }
        }
    }

    suspend fun downloadFile(
        host: String,
        port: Int,
        pin: String = "",
        token: String? = null,
        item: RemoteFileItem,
        onProgress: (bytesRead: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ): Result<Pair<SaveResult, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val authQuery = buildAuthQuery(pin, token)
            val encId = URLEncoder.encode(item.id, "UTF-8").replace("+", "%20")
            val url = "http://${host.trim()}:$port/api/file/$encId?$authQuery"
            val request = Request.Builder().url(url).get().build()
            val startTime = System.currentTimeMillis()
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    403 -> error("Acesso revogado ou não autorizado para baixar este arquivo.")
                    404 -> error("Arquivo não está mais disponível no celular de origem.")
                    !in 200..299 -> error("Falha no download (HTTP ${response.code}).")
                }
                val body = response.body ?: error("Resposta sem conteúdo.")
                val totalExpected = if (body.contentLength() > 0L) body.contentLength() else item.sizeBytes
                val expectedHash = response.header("X-SHA256") ?: item.sha256

                val saved = repository.saveStreamToStorage(
                    fileName = item.displayName,
                    mimeType = item.mimeType,
                    category = item.category,
                    inputStream = body.byteStream(),
                    expectedBytes = totalExpected,
                    onProgress = { written ->
                        val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                        val speed = (written / elapsedSec).toLong()
                        onProgress(written, totalExpected, speed)
                    }
                )
                val verified = expectedHash.isBlank() || expectedHash.equals(saved.sha256Hex, ignoreCase = true)
                saved to verified
            }
        }
    }

    suspend fun downloadArchiveZip(
        host: String,
        port: Int,
        pin: String = "",
        token: String? = null,
        selectedIds: Set<String> = emptySet(),
        archiveName: String,
        estimatedTotalBytes: Long,
        onProgress: (bytesRead: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ): Result<SaveResult> = withContext(Dispatchers.IO) {
        runCatching {
            val authQuery = buildAuthQuery(pin, token)
            val idsQuery = if (selectedIds.isNotEmpty()) {
                "&ids=${URLEncoder.encode(selectedIds.joinToString(","), "UTF-8")}"
            } else ""
            val url = "http://${host.trim()}:$port/api/archive.zip?$authQuery$idsQuery"
            val request = Request.Builder().url(url).get().build()
            val startTime = System.currentTimeMillis()
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    403 -> error("Acesso negado ou revogado para baixar o pacote ZIP.")
                    !in 200..299 -> error("Falha ao baixar ZIP (HTTP ${response.code}).")
                }
                val body = response.body ?: error("Resposta ZIP vazia.")
                repository.saveStreamToStorage(
                    fileName = archiveName,
                    mimeType = "application/zip",
                    category = com.example.model.FileCategory.DOCUMENT,
                    inputStream = body.byteStream(),
                    expectedBytes = estimatedTotalBytes,
                    onProgress = { written ->
                        val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                        val speed = (written / elapsedSec).toLong()
                        onProgress(written, estimatedTotalBytes, speed)
                    }
                )
            }
        }
    }

    private fun buildAuthQuery(pin: String, token: String?): String {
        return if (!token.isNullOrBlank()) {
            "token=${URLEncoder.encode(token, "UTF-8")}"
        } else {
            "pin=${URLEncoder.encode(pin.trim(), "UTF-8")}"
        }
    }

    private fun parseInviteStatus(raw: String): InviteStatusResponse {
        val obj = JSONObject(raw)
        val statusName = obj.optString("status", InviteStatus.PENDING.name)
        val status = InviteStatus.entries.firstOrNull { it.name == statusName } ?: InviteStatus.PENDING
        val token = obj.optString("token").takeIf { it.isNotBlank() }
        val pinRequired = obj.optBoolean("pinRequired", false)
        return InviteStatusResponse(status = status, token = token, pinRequired = pinRequired)
    }
}
