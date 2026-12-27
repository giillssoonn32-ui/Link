package com.example.network

import android.os.Build
import com.example.data.RecoveryRepository
import com.example.model.InviteStatus
import com.example.model.LocalSharedFile
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import com.example.model.TransportProtocol
import com.example.model.formatByteSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TransferProtocolServer(
    private val repository: RecoveryRepository,
    private val browseProvider: RemoteBrowseProvider,
    private val inviteCoordinator: InviteCoordinator,
    private val scope: CoroutineScope,
    private val onEvent: (String) -> Unit,
    private val onOutgoingProgress: (fileName: String?, sentBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
) {
    companion object {
        const val DEFAULT_PORT = 8473
    }

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val sharedFiles = CopyOnWriteArrayList<LocalSharedFile>()

    @Volatile
    var activePort: Int = DEFAULT_PORT
        private set

    @Volatile
    var pairingPin: String = "0000"
        private set

    @Volatile
    var localDeviceId: String = ""
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    fun updateSharedFiles(files: List<LocalSharedFile>) {
        sharedFiles.clear()
        sharedFiles.addAll(files)
    }

    fun updatePin(pin: String) {
        pairingPin = pin
    }

    fun updateDeviceId(id: String) {
        localDeviceId = id
    }

    fun start(pin: String): Result<Int> {
        stop()
        pairingPin = pin
        val socket = bindAvailablePort() ?: return Result.failure(
            IllegalStateException("Não foi possível abrir uma porta local no Wi-Fi.")
        )
        serverSocket = socket
        activePort = socket.localPort
        isRunning = true

        acceptJob = scope.launch(Dispatchers.IO) {
            onEvent("Servidor Wi-Fi ativo na porta $activePort.")
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                launch(Dispatchers.IO) {
                    handleClient(client)
                }
            }
        }
        return Result.success(activePort)
    }

    fun stop() {
        isRunning = false
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun bindAvailablePort(): ServerSocket? {
        for (port in DEFAULT_PORT..(DEFAULT_PORT + 12)) {
            try {
                return ServerSocket(port).apply { reuseAddress = true }
            } catch (_: Exception) {
                continue
            }
        }
        return runCatching { ServerSocket(0) }.getOrNull()
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val out = BufferedOutputStream(s.getOutputStream())

            val requestLine = reader.readLine() ?: return
            // Drain HTTP headers
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }

            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                sendText(out, 400, "Bad Request", "text/plain", "Requisição inválida.")
                return
            }

            val method = parts[0]
            if (method != "GET" && method != "HEAD") {
                sendText(out, 405, "Method Not Allowed", "text/plain", "Método não suportado.")
                return
            }

            val rawTarget = parts[1]
            val path = rawTarget.substringBefore("?")
            val query = parseQuery(rawTarget.substringAfter("?", ""))
            val providedPin = query["pin"].orEmpty()
            val providedToken = query["token"].orEmpty()
            val isAuthorized = (providedPin.isNotBlank() && providedPin == pairingPin) ||
                inviteCoordinator.isTokenValid(providedToken)

            when {
                path == "/api/ping" -> {
                    val payload = JSONObject().apply {
                        put("app", "NexoLocal")
                        put("deviceId", localDeviceId)
                        put("deviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
                        put("fileCount", sharedFiles.size)
                        put("supportsInvite", true)
                        put("requiresPin", true)
                    }.toString()
                    sendText(out, 200, "OK", "application/json; charset=utf-8", payload)
                }

                path == "/api/invite" -> {
                    val reqId = query["id"].orEmpty().trim()
                    val deviceName = query["device"].orEmpty().ifBlank { "Dispositivo Android" }
                    if (reqId.length < 6) {
                        sendText(out, 400, "Bad Request", "application/json; charset=utf-8", """{"error":"ID inválido"}""")
                        return
                    }
                    val remoteIp = s.inetAddress?.hostAddress ?: "Wi-Fi"
                    val invite = inviteCoordinator.createOrGetInvite(
                        requestId = reqId,
                        requesterName = deviceName,
                        requesterAddress = remoteIp,
                        protocol = TransportProtocol.WIFI
                    )
                    onEvent("Convite recebido de ${invite.requesterName} ($remoteIp). Aguardando sua decisão.")
                    val payload = JSONObject().apply {
                        put("requestId", invite.requestId)
                        put("status", invite.status.name)
                        put("pinRequired", invite.pinRequired)
                        if (invite.status == InviteStatus.ACCEPTED && invite.sessionToken != null) {
                            put("token", invite.sessionToken)
                        }
                    }.toString()
                    sendText(out, 200, "OK", "application/json; charset=utf-8", payload)
                }

                path == "/api/invite/status" -> {
                    val reqId = query["id"].orEmpty().trim()
                    val invite = inviteCoordinator.getInvite(reqId)
                    if (invite == null) {
                        sendText(out, 404, "Not Found", "application/json; charset=utf-8", """{"status":"EXPIRED"}""")
                        return
                    }
                    val payload = JSONObject().apply {
                        put("requestId", invite.requestId)
                        put("status", invite.status.name)
                        put("pinRequired", invite.pinRequired)
                        if (invite.status == InviteStatus.ACCEPTED && invite.sessionToken != null) {
                            put("token", invite.sessionToken)
                        }
                    }.toString()
                    sendText(out, 200, "OK", "application/json; charset=utf-8", payload)
                }

                path == "/api/invite/cancel" -> {
                    val reqId = query["id"].orEmpty().trim()
                    if (reqId.isNotBlank()) {
                        inviteCoordinator.cancelInvite(reqId)
                        onEvent("Convite cancelado pelo celular solicitante.")
                    }
                    sendText(out, 200, "OK", "application/json; charset=utf-8", """{"status":"CANCELLED"}""")
                }

                path == "/api/manifest" -> {
                    if (!isAuthorized) {
                        onEvent("Tentativa de acesso não autorizada.")
                        sendText(out, 403, "Forbidden", "application/json; charset=utf-8", """{"error":"Convite não aceito ou PIN inválido"}""")
                        return
                    }
                    val manifest = RemoteManifest(
                        deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
                        deviceModel = Build.MODEL,
                        androidVersion = Build.VERSION.RELEASE,
                        items = sharedFiles.map {
                            RemoteFileItem(
                                id = it.id,
                                displayName = it.displayName,
                                mimeType = it.mimeType,
                                sizeBytes = it.sizeBytes,
                                category = it.category,
                                sha256 = it.sha256
                            )
                        }
                    )
                    onEvent("Dispositivo autorizado consultou ${sharedFiles.size} arquivo(s).")
                    sendText(out, 200, "OK", "application/json; charset=utf-8", manifest.toJson().toString())
                }

                path == "/api/browse" -> {
                    if (!isAuthorized) {
                        sendText(out, 403, "Forbidden", "application/json; charset=utf-8", """{"error":"Convite não aceito ou PIN inválido"}""")
                        return
                    }
                    val folderId = query["folderId"].orEmpty()
                    val docId = query["docId"].orEmpty()
                    val result = browseProvider.buildBrowseResult(
                        folderId = folderId,
                        documentId = docId,
                        sharedFiles = sharedFiles.toList()
                    )
                    onEvent("Pasta consultada via Wi-Fi: ${result.currentTitle} (${result.entries.size} item(ns)).")
                    sendText(out, 200, "OK", "application/json; charset=utf-8", result.toJson().toString())
                }

                path.startsWith("/api/file/") -> {
                    if (!isAuthorized) {
                        sendText(out, 403, "Forbidden", "text/plain; charset=utf-8", "Acesso não autorizado")
                        return
                    }
                    val fileId = URLDecoder.decode(path.removePrefix("/api/file/"), "UTF-8")
                    val resolved = browseProvider.openRemoteFile(fileId, sharedFiles.toList())
                    if (resolved == null) {
                        sendText(out, 404, "Not Found", "text/plain; charset=utf-8", "Arquivo não encontrado")
                        return
                    }
                    streamResolvedFile(out, resolved, method == "HEAD")
                }

                path == "/api/archive.zip" -> {
                    if (!isAuthorized) {
                        sendText(out, 403, "Forbidden", "text/plain; charset=utf-8", "Acesso não autorizado")
                        return
                    }
                    val requestedIds = query["ids"]
                        ?.split(",")
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        .orEmpty()
                    val filesToZip = if (requestedIds.isNotEmpty()) {
                        sharedFiles.filter { it.id in requestedIds }
                    } else {
                        sharedFiles.toList()
                    }
                    if (filesToZip.isEmpty()) {
                        sendText(out, 404, "Not Found", "text/plain; charset=utf-8", "Nenhum arquivo disponível.")
                        return
                    }
                    streamArchiveZip(out, filesToZip, method == "HEAD")
                }

                path == "/" || path == "/index.html" -> {
                    sendText(out, 200, "OK", "text/html; charset=utf-8", buildPortalHtml(providedPin))
                }

                else -> {
                    sendText(out, 404, "Not Found", "text/plain; charset=utf-8", "Rota não encontrada.")
                }
            }
        }
    }

    private fun streamArchiveZip(
        out: BufferedOutputStream,
        filesToZip: List<LocalSharedFile>,
        headOnly: Boolean
    ) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val zipName = "NexoLocal_$stamp.zip"
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/zip\r\n")
            append("Content-Disposition: attachment; filename=\"$zipName\"\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.UTF_8))
        if (headOnly) {
            out.flush()
            return
        }

        val usedNames = mutableSetOf<String>()
        val totalSize = filesToZip.sumOf { it.sizeBytes }
        var totalSent = 0L
        var lastReport = 0L
        try {
            ZipOutputStream(out).use { zos ->
                val buf = ByteArray(32 * 1024)
                for (file in filesToZip) {
                    val stream = repository.openSharedFileStream(file) ?: continue
                    val entryName = ArchiveEntryNamer.uniqueName(file.displayName, usedNames)
                    zos.putNextEntry(ZipEntry(entryName))
                    stream.use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                            totalSent += r
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 140L) {
                                lastReport = now
                                onOutgoingProgress(zipName, totalSent, totalSize)
                            }
                        }
                    }
                    zos.closeEntry()
                }
                zos.finish()
            }
            onEvent("Pacote ZIP enviado: $zipName (${filesToZip.size} arquivo(s))")
        } finally {
            onOutgoingProgress(null, 0L, 0L)
        }
    }

    private fun streamResolvedFile(
        out: BufferedOutputStream,
        file: com.example.data.AuthorizedDocumentStream,
        headOnly: Boolean
    ) {
        file.stream.use { input ->
            val encodedName = URLEncoder.encode(file.displayName, "UTF-8").replace("+", "%20")
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${file.mimeType}\r\n")
                append("Content-Disposition: attachment; filename*=UTF-8''$encodedName\r\n")
                if (file.sizeBytes > 0L) {
                    append("Content-Length: ${file.sizeBytes}\r\n")
                }
                if (file.sha256.isNotBlank()) {
                    append("X-SHA256: ${file.sha256}\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.UTF_8))
            if (!headOnly) {
                val buf = ByteArray(32 * 1024)
                var sent = 0L
                var lastReport = 0L
                try {
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L) {
                            lastReport = now
                            onOutgoingProgress(file.displayName, sent, file.sizeBytes)
                        }
                    }
                    onOutgoingProgress(file.displayName, sent, maxOf(file.sizeBytes, sent))
                    onEvent("Enviado: ${file.displayName} (${formatByteSize(sent)})")
                } finally {
                    onOutgoingProgress(null, 0L, 0L)
                }
            }
            out.flush()
        }
    }

    private fun sendText(
        out: BufferedOutputStream,
        code: Int,
        status: String,
        contentType: String,
        body: String
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
            val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            k to v
        }.toMap()
    }

    private fun buildPortalHtml(providedPin: String): String {
        val unlocked = providedPin == pairingPin
        val itemsHtml = if (!unlocked) {
            """
            <form method="get" action="/" style="margin-top:20px;display:flex;gap:10px;flex-wrap:wrap;">
              <input name="pin" type="password" inputmode="numeric" maxlength="6" placeholder="Digite o PIN" required
                style="flex:1;min-width:140px;padding:14px;border-radius:12px;border:1px solid #38464B;background:#161E22;color:#DEE6E9;font-size:18px;letter-spacing:4px;text-align:center;" />
              <button type="submit"
                style="padding:14px 24px;border-radius:12px;border:none;background:#4CDADD;color:#00373A;font-weight:700;font-size:16px;cursor:pointer;">
                Acessar arquivos
              </button>
            </form>
            """.trimIndent()
        } else if (sharedFiles.isEmpty()) {
            """<p style="color:#B8C6CA;margin-top:20px;">Nenhum arquivo selecionado ainda neste celular.</p>"""
        } else {
            val encodedPin = URLEncoder.encode(pairingPin, "UTF-8")
            val zipBanner = if (sharedFiles.size >= 2) {
                """
                <a href="/api/archive.zip?pin=$encodedPin"
                   style="display:block;text-align:center;text-decoration:none;margin-top:18px;padding:14px 18px;border-radius:14px;background:#4CDADD;color:#00373A;font-weight:700;font-size:15px;">
                  Baixar todos os ${sharedFiles.size} arquivos (.ZIP)
                </a>
                """.trimIndent()
            } else ""
            val rows = sharedFiles.joinToString("\n") { f ->
                val escapedName = f.displayName.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                """
                <div style="display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px;margin-top:10px;background:#161E22;border:1px solid #2A363D;border-radius:14px;">
                  <div style="min-width:0;">
                    <div style="font-weight:600;color:#DEE6E9;word-break:break-word;">$escapedName</div>
                    <div style="font-size:12px;color:#B8C6CA;margin-top:2px;">${f.category.label} · ${formatByteSize(f.sizeBytes)}</div>
                  </div>
                  <a href="/api/file/${f.id}?pin=$encodedPin"
                     style="white-space:nowrap;text-decoration:none;padding:10px 16px;border-radius:10px;background:#1F2A30;border:1px solid #4CDADD;color:#4CDADD;font-weight:700;font-size:13px;">
                    Baixar
                  </a>
                </div>
                """.trimIndent()
            }
            zipBanner + "\n" + rows
        }

        return """
            <!doctype html>
            <html lang="pt-BR">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>NexoLocal · Portal Local</title>
            </head>
            <body style="margin:0;padding:24px;font-family:system-ui,-apple-system,sans-serif;background:#0D1316;color:#DEE6E9;">
              <div style="max-width:640px;margin:0 auto;">
                <div style="font-size:12px;letter-spacing:1.4px;color:#4CDADD;font-weight:700;">NEXOLOCAL · REDE LOCAL</div>
                <h1 style="margin:6px 0 4px 0;font-size:26px;">${Build.MANUFACTURER} ${Build.MODEL}</h1>
                <p style="margin:0;color:#B8C6CA;font-size:14px;">Conexão direta pelo Wi-Fi local. Nenhum dado sai para a internet.</p>
                $itemsHtml
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
