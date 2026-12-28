package com.example.network

import android.os.Build
import com.example.data.RecoveryRepository
import com.example.model.FileCategory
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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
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
    private val onOutgoingProgress: (fileName: String?, sentBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    private val onIncomingUploadSaved: (fileName: String, sizeBytes: Long, category: FileCategory, savedUri: String, peerAddress: String) -> Unit = { _, _, _, _, _ -> },
    private val apkFileProvider: () -> File? = { null }
) {
    companion object {
        const val DEFAULT_PORT = 8473
        const val MAX_UPLOAD_BYTES = 2L * 1024L * 1024L * 1024L

        internal fun sanitizeUploadFileName(raw: String): String {
            val cleaned = raw.trim()
                .replace(Regex("""[/\\:*?"<>|\r\n]"""), "_")
                .trimStart('.')
                .take(120)
            return cleaned.ifBlank { "arquivo_${System.currentTimeMillis()}" }
        }

        internal fun classifyUploadCategory(mimeType: String, fileName: String): FileCategory = when {
            mimeType.startsWith("image/", ignoreCase = true) -> FileCategory.PHOTO
            mimeType.startsWith("video/", ignoreCase = true) -> FileCategory.VIDEO
            fileName.endsWith(".apk", ignoreCase = true) -> FileCategory.APK
            else -> FileCategory.DOCUMENT
        }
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

    private fun readHttpLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var anyRead = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (anyRead) baos.toString(Charsets.ISO_8859_1.name()) else null
            }
            anyRead = true
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                baos.write(b)
                if (baos.size() > 8192) break
            }
        }
        return baos.toString(Charsets.ISO_8859_1.name())
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 60_000
            val input = BufferedInputStream(s.getInputStream())
            val out = BufferedOutputStream(s.getOutputStream())

            val requestLine = readHttpLine(input) ?: return
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val sep = line.indexOf(':')
                if (sep > 0) {
                    headers[line.substring(0, sep).trim().lowercase(Locale.ROOT)] =
                        line.substring(sep + 1).trim()
                }
            }

            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                sendText(out, 400, "Bad Request", "text/plain", "Requisição inválida.")
                return
            }

            val method = parts[0]
            if (method != "GET" && method != "HEAD" && method != "POST") {
                sendText(out, 405, "Method Not Allowed", "text/plain", "Método não suportado.")
                return
            }

            val rawTarget = parts[1]
            val path = rawTarget.substringBefore("?")
            val query = parseQuery(rawTarget.substringAfter("?", ""))
            val providedPin = query["pin"].orEmpty().ifBlank { headers["x-pin"].orEmpty() }
            val providedToken = query["token"].orEmpty().ifBlank { headers["x-token"].orEmpty() }
            val isAuthorized = (providedPin.isNotBlank() && providedPin == pairingPin) ||
                inviteCoordinator.isTokenValid(providedToken)

            when {
                method == "POST" && path == "/api/upload" -> {
                    if (!isAuthorized) {
                        sendText(out, 403, "Forbidden", "application/json; charset=utf-8", """{"error":"PIN inválido ou sessão não autorizada"}""")
                        return
                    }
                    val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                    if (contentLength <= 0L) {
                        sendText(out, 400, "Bad Request", "application/json; charset=utf-8", """{"error":"Arquivo vazio ou sem tamanho informado"}""")
                        return
                    }
                    if (contentLength > MAX_UPLOAD_BYTES) {
                        sendText(out, 413, "Payload Too Large", "application/json; charset=utf-8", """{"error":"Arquivo maior que o limite de 2 GB"}""")
                        return
                    }
                    val rawName = headers["x-file-name"]
                        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                        .orEmpty()
                        .ifBlank { query["name"].orEmpty() }
                    val safeName = sanitizeUploadFileName(rawName)
                    val mimeType = headers["content-type"]?.substringBefore(";")?.trim()
                        ?.takeIf { it.isNotBlank() && !it.equals("application/x-www-form-urlencoded", ignoreCase = true) }
                        ?: "application/octet-stream"
                    val category = classifyUploadCategory(mimeType, safeName)
                    val remoteIp = s.inetAddress?.hostAddress ?: "Wi-Fi"

                    val boundedStream = object : InputStream() {
                        private var remaining = contentLength
                        override fun read(): Int {
                            if (remaining <= 0L) return -1
                            val b = input.read()
                            if (b >= 0) remaining--
                            return b
                        }

                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (remaining <= 0L) return -1
                            val toRead = minOf(len.toLong(), remaining).toInt()
                            val n = input.read(b, off, toRead)
                            if (n > 0) remaining -= n.toLong()
                            return n
                        }
                    }

                    try {
                        val saved = repository.saveStreamToStorage(
                            fileName = safeName,
                            mimeType = mimeType,
                            category = category,
                            inputStream = boundedStream,
                            expectedBytes = contentLength,
                            onProgress = { written ->
                                onOutgoingProgress("Recebendo: $safeName", written, contentLength)
                            }
                        )
                        onOutgoingProgress(null, 0L, 0L)
                        onEvent("Recebido pelo link: $safeName (${formatByteSize(saved.bytesWritten)}) de $remoteIp")
                        onIncomingUploadSaved(safeName, saved.bytesWritten, category, saved.savedUri, remoteIp)
                        val reply = JSONObject().apply {
                            put("ok", true)
                            put("fileName", safeName)
                            put("sizeBytes", saved.bytesWritten)
                        }.toString()
                        sendText(out, 200, "OK", "application/json; charset=utf-8", reply)
                    } catch (e: Exception) {
                        onOutgoingProgress(null, 0L, 0L)
                        onEvent("Erro ao receber $safeName: ${e.message}")
                        sendText(out, 500, "Internal Server Error", "application/json; charset=utf-8", """{"error":"Falha ao salvar arquivo no celular principal"}""")
                    }
                    return
                }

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

                path == "/api/app.apk" -> {
                    if (!isAuthorized) {
                        sendText(out, 403, "Forbidden", "text/plain; charset=utf-8", "PIN inválido ou acesso não autorizado.")
                        return
                    }
                    val apkFile = apkFileProvider()?.takeIf { it.exists() && it.canRead() && it.length() > 0L }
                    if (apkFile == null) {
                        sendText(
                            out,
                            404,
                            "Not Found",
                            "text/plain; charset=utf-8",
                            "APK único não disponível neste aparelho. Baixe em ${AppUpdateChecker.DEFAULT_ACTIONS_URL}"
                        )
                        return
                    }
                    val remoteIp = s.inetAddress?.hostAddress ?: "Wi-Fi"
                    streamApkFile(out, apkFile, method == "HEAD", remoteIp)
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

    private fun streamApkFile(
        out: BufferedOutputStream,
        apkFile: File,
        headOnly: Boolean,
        remoteIp: String
    ) {
        val total = apkFile.length()
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/vnd.android.package-archive\r\n")
            append("Content-Disposition: attachment; filename=\"NexoLocal.apk\"\r\n")
            append("Content-Length: $total\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.UTF_8))
        if (!headOnly) {
            val buf = ByteArray(32 * 1024)
            var sent = 0L
            var lastReport = 0L
            try {
                apkFile.inputStream().use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        sent += r
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L) {
                            lastReport = now
                            onOutgoingProgress("Enviando app: NexoLocal.apk", sent, total)
                        }
                    }
                }
                onEvent("APK enviado pelo link para $remoteIp (${formatByteSize(sent)}).")
            } finally {
                onOutgoingProgress(null, 0L, 0L)
            }
        }
        out.flush()
    }

    private fun buildPortalHtml(providedPin: String): String {
        val unlocked = providedPin == pairingPin
        val deviceModel = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val escapedDevice = deviceModel
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        val bodyContent = if (!unlocked) {
            """
            <div style="margin-top:20px;padding:18px;border-radius:16px;background:#161E22;border:1px solid #2A363D;">
              <div style="font-weight:700;font-size:16px;color:#DEE6E9;">Digite o PIN exibido no $escapedDevice</div>
              <p style="margin:6px 0 14px 0;font-size:13px;color:#B8C6CA;">Depois de entrar, você poderá <b>baixar e instalar o NexoLocal</b> neste aparelho para que o $escapedDevice faça a varredura das suas pastas pelo Wi-Fi ou Bluetooth — sem cabo USB.</p>
              <form method="get" action="/" style="display:flex;gap:10px;flex-wrap:wrap;">
                <input name="pin" type="password" inputmode="numeric" maxlength="6" placeholder="PIN" required
                  style="flex:1;min-width:140px;padding:14px;border-radius:12px;border:1px solid #38464B;background:#0D1316;color:#DEE6E9;font-size:20px;letter-spacing:5px;text-align:center;" />
                <button type="submit"
                  style="padding:14px 24px;border-radius:12px;border:none;background:#4CDADD;color:#00373A;font-weight:700;font-size:16px;cursor:pointer;">
                  Entrar
                </button>
              </form>
            </div>
            """.trimIndent()
        } else {
            val encodedPin = URLEncoder.encode(pairingPin, "UTF-8")
            val jsPin = pairingPin.filter { it.isDigit() }
            val apkFile = apkFileProvider()?.takeIf { it.exists() && it.canRead() && it.length() > 0L }
            val apkSizeLabel = apkFile?.let { formatByteSize(it.length()) }
            val installActionHtml = if (apkFile != null) {
                """
                <a href="/api/app.apk?pin=$encodedPin"
                   style="display:block;text-align:center;text-decoration:none;margin-top:12px;padding:16px 18px;border-radius:14px;background:#4CDADD;color:#00373A;font-weight:800;font-size:16px;">
                  Baixar NexoLocal para instalar (${apkSizeLabel ?: "APK"})
                </a>
                <div style="margin-top:8px;font-size:12px;color:#B8C6CA;text-align:center;">
                  Ou, se preferir: <a href="${AppUpdateChecker.DEFAULT_ACTIONS_URL}" style="color:#9CF1F3;">abrir página do GitHub</a>
                </div>
                """.trimIndent()
            } else {
                """
                <a href="${AppUpdateChecker.DEFAULT_ACTIONS_URL}"
                   style="display:block;text-align:center;text-decoration:none;margin-top:12px;padding:16px 18px;border-radius:14px;background:#4CDADD;color:#00373A;font-weight:800;font-size:16px;">
                  Baixar NexoLocal no GitHub
                </a>
                """.trimIndent()
            }

            val installCard = """
            <div style="margin-top:20px;padding:18px;border-radius:16px;background:#122528;border:1.5px solid #4CDADD;">
              <div style="font-size:11px;letter-spacing:1.2px;color:#4CDADD;font-weight:700;">PASSO PRINCIPAL · VARREDURA PELO $escapedDevice</div>
              <h2 style="margin:6px 0 6px 0;font-size:20px;color:#F0F6F7;">Instalar NexoLocal neste celular</h2>
              <p style="margin:0 0 10px 0;font-size:13px;color:#DEE6E9;">
                1. Toque no botão abaixo e confirme <b>Instalar</b> no Android.<br/>
                2. Abra o NexoLocal aqui em <b>Compartilhar</b>, autorize as pastas (<b>DCIM</b>, <b>Download</b>) e ligue <b>Wi-Fi + BT juntos</b>.<br/>
                3. No $escapedDevice, abra a aba <b>Secundário</b> e faça a varredura para resgatar tudo sem cabo USB.
              </p>
              $installActionHtml
            </div>
            """.trimIndent()

            val uploadBox = """
            <div style="margin-top:18px;padding:18px;border-radius:16px;background:#161E22;border:1px solid #2A363D;">
              <div style="font-size:11px;letter-spacing:1.2px;color:#B8C6CA;font-weight:700;">OPCIONAL · SEM INSTALAR O APP</div>
              <h3 style="margin:6px 0 6px 0;font-size:16px;color:#F0F6F7;">Enviar arquivos direto pelo navegador</h3>
              <p style="margin:0 0 12px 0;font-size:13px;color:#B8C6CA;">Se conseguir selecionar arquivos neste aparelho, eles vão direto para <b>Pictures / Movies / Downloads &gt; NexoLocal</b> no $escapedDevice.</p>
              <input id="fileInput" type="file" multiple
                style="display:block;width:100%;box-sizing:border-box;padding:12px;border-radius:12px;border:1px dashed #38464B;background:#0D1316;color:#DEE6E9;font-size:14px;" />
              <button id="uploadBtn" type="button"
                style="margin-top:10px;width:100%;padding:12px;border-radius:12px;border:1px solid #4CDADD;background:#1F2A30;color:#4CDADD;font-weight:700;font-size:14px;cursor:pointer;">
                Enviar arquivos selecionados
              </button>
              <div id="uploadStatus" style="margin-top:10px;font-size:13px;color:#B8C6CA;word-break:break-word;"></div>
              <div id="uploadList" style="margin-top:8px;display:flex;flex-direction:column;gap:6px;"></div>
            </div>
            <script>
              (function() {
                var btn = document.getElementById('uploadBtn');
                var input = document.getElementById('fileInput');
                var status = document.getElementById('uploadStatus');
                var list = document.getElementById('uploadList');
                btn.addEventListener('click', function() {
                  var files = input.files;
                  if (!files || files.length === 0) {
                    status.textContent = 'Selecione ao menos um arquivo primeiro.';
                    return;
                  }
                  btn.disabled = true;
                  list.textContent = '';
                  var total = files.length;
                  var okCount = 0;
                  var idx = 0;
                  function sendNext() {
                    if (idx >= total) {
                      status.textContent = 'Concluído: ' + okCount + ' de ' + total + ' arquivo(s) enviado(s) para o celular principal.';
                      btn.disabled = false;
                      input.value = '';
                      return;
                    }
                    var f = files[idx];
                    idx += 1;
                    status.textContent = 'Enviando (' + idx + '/' + total + '): ' + f.name + '...';
                    var row = document.createElement('div');
                    row.style.fontSize = '12px';
                    row.style.color = '#DEE6E9';
                    row.textContent = 'Enviando: ' + f.name;
                    list.appendChild(row);
                    fetch('/api/upload?pin=$jsPin', {
                      method: 'POST',
                      headers: {
                        'X-File-Name': encodeURIComponent(f.name),
                        'Content-Type': f.type || 'application/octet-stream'
                      },
                      body: f
                    }).then(function(res) {
                      if (!res.ok) throw new Error('Falha HTTP ' + res.status);
                      okCount += 1;
                      row.style.color = '#4CDADD';
                      row.textContent = 'OK: ' + f.name;
                    }).catch(function(err) {
                      row.style.color = '#FFB4AB';
                      row.textContent = 'Erro em ' + f.name + ': ' + err.message;
                    }).finally(sendNext);
                  }
                  sendNext();
                });
              })();
            </script>
            """.trimIndent()

            val downloadSection = if (sharedFiles.isEmpty()) {
                ""
            } else {
                val zipBanner = if (sharedFiles.size >= 2) {
                    """
                    <a href="/api/archive.zip?pin=$encodedPin"
                       style="display:block;text-align:center;text-decoration:none;margin-top:12px;padding:13px 16px;border-radius:12px;background:#1F2A30;border:1px solid #4CDADD;color:#4CDADD;font-weight:700;font-size:14px;">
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
                """
                <div style="margin-top:24px;">
                  <div style="font-size:12px;letter-spacing:1.2px;color:#B8C6CA;font-weight:700;">BAIXAR DE $escapedDevice</div>
                  $zipBanner
                  $rows
                </div>
                """.trimIndent()
            }
            installCard + "\n" + uploadBox + "\n" + downloadSection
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
                <h1 style="margin:6px 0 4px 0;font-size:26px;">$escapedDevice</h1>
                <p style="margin:0;color:#B8C6CA;font-size:14px;">Envio e recebimento direto pelo Wi-Fi local. Nenhum dado sai para a internet.</p>
                $bodyContent
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
