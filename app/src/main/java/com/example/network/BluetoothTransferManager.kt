package com.example.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.RecoveryRepository
import com.example.data.SaveResult
import com.example.model.InviteStatus
import com.example.model.LocalSharedFile
import com.example.model.PairedBluetoothPeer
import com.example.model.RemoteBrowseResult
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import com.example.model.TransportProtocol
import com.example.model.formatByteSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BluetoothTransferManager(
    private val context: Context,
    private val repository: RecoveryRepository,
    private val browseProvider: RemoteBrowseProvider,
    private val inviteCoordinator: InviteCoordinator,
    private val scope: CoroutineScope,
    private val onServerEvent: (String) -> Unit
) {
    companion object {
        const val SERVICE_NAME = "NexoLocalBT"
        val SERVICE_UUID: UUID = UUID.fromString("8e7b2e10-9f41-4c23-a3a7-52b0d891e104")
        val INSECURE_SERVICE_UUID: UUID = UUID.fromString("8e7b2e10-9f41-4c23-a3a7-52b0d891e105")

        internal fun friendlyBluetoothError(rawMessage: String?, deviceName: String): String {
            val msg = rawMessage.orEmpty().lowercase()
            return when {
                msg.contains("read failed") || msg.contains("socket might closed") || msg.contains("refused") || msg.contains("service discovery") ->
                    "Não foi possível conectar a $deviceName. Confira se o NexoLocal está aberto nesse celular em Compartilhar > Iniciar BT e se ambos estão próximos."
                msg.contains("permission") || msg.contains("denied") ->
                    "Permissão de Bluetooth necessária. Libere Dispositivos Próximos nas configurações."
                msg.contains("indisponível") || msg.contains("disabled") ->
                    "Ative o Bluetooth dos dois celulares e tente novamente."
                rawMessage.isNullOrBlank() ->
                    "Falha na conexão Bluetooth com $deviceName."
                else -> rawMessage
            }
        }
    }

    private val bluetoothAdapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private var secureServerSocket: BluetoothServerSocket? = null
    private var insecureServerSocket: BluetoothServerSocket? = null
    private var secureServerJob: Job? = null
    private var insecureServerJob: Job? = null
    private val sharedFiles = CopyOnWriteArrayList<LocalSharedFile>()

    @Volatile
    private var pairingPin: String = "0000"

    @Volatile
    private var localDeviceId: String = ""

    @Volatile
    var isServerRunning: Boolean = false
        private set

    private val _nearbyPeers = MutableStateFlow<List<PairedBluetoothPeer>>(emptyList())
    val nearbyPeers: StateFlow<List<PairedBluetoothPeer>> = _nearbyPeers.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private var discoveryReceiver: BroadcastReceiver? = null
    private var onBondChangedCallback: (() -> Unit)? = null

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

    @SuppressLint("MissingPermission")
    fun startNearbyDiscovery(onBondChanged: () -> Unit = {}): Result<Unit> = runCatching {
        if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
            error("Permissão de Dispositivos Próximos necessária.")
        }
        val adapter = bluetoothAdapter ?: error("Bluetooth indisponível neste aparelho.")
        if (!adapter.isEnabled) error("Ative o Bluetooth antes de procurar aparelhos.")

        stopNearbyDiscovery()
        onBondChangedCallback = onBondChanged
        _nearbyPeers.value = emptyList()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        } ?: return
                        val addr = runCatching { device.address }.getOrNull() ?: return
                        val bondState = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
                        if (bondState == BluetoothDevice.BOND_BONDED) return
                        val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
                        val isPhone = runCatching {
                            device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.PHONE
                        }.getOrDefault(false)
                        val peer = PairedBluetoothPeer(name = name, address = addr, isPhone = isPhone)
                        _nearbyPeers.update { current ->
                            (current.filterNot { it.address == addr } + peer)
                                .sortedWith(compareByDescending<PairedBluetoothPeer> { it.isPhone }.thenBy { it.name.lowercase() })
                        }
                    }

                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        _isDiscovering.value = false
                    }

                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        onBondChangedCallback?.invoke()
                        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        if (device != null && runCatching { device.bondState }.getOrDefault(0) == BluetoothDevice.BOND_BONDED) {
                            val addr = runCatching { device.address }.getOrNull()
                            if (addr != null) {
                                _nearbyPeers.update { list -> list.filterNot { it.address == addr } }
                            }
                        }
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        discoveryReceiver = receiver
        val started = runCatching { adapter.startDiscovery() }.getOrDefault(false)
        _isDiscovering.value = started
        if (!started) {
            stopNearbyDiscovery()
            error("Não foi possível iniciar a busca Bluetooth. Libere a permissão e tente novamente.")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopNearbyDiscovery() {
        _isDiscovering.value = false
        runCatching { bluetoothAdapter?.cancelDiscovery() }
        discoveryReceiver?.let { r ->
            runCatching { context.unregisterReceiver(r) }
        }
        discoveryReceiver = null
    }

    @SuppressLint("MissingPermission")
    fun pairDevice(address: String): Result<Boolean> = runCatching {
        if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
            error("Permissão de Bluetooth necessária para parear.")
        }
        val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
        runCatching { adapter.cancelDiscovery() }
        val device = adapter.getRemoteDevice(address)
        device.createBond()
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<PairedBluetoothPeer> {
        if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) return emptyList()
        val adapter = bluetoothAdapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching {
            adapter.bondedDevices.map { device ->
                val isPhone = runCatching {
                    device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.PHONE
                }.getOrDefault(false)
                PairedBluetoothPeer(
                    name = device.name ?: "Dispositivo Bluetooth",
                    address = device.address,
                    isPhone = isPhone
                )
            }.sortedWith(compareByDescending<PairedBluetoothPeer> { it.isPhone }.thenBy { it.name.lowercase() })
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun startServer(pin: String): Result<Unit> {
        stopServer()
        if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
            return Result.failure(IllegalStateException("Permissão de Bluetooth não concedida."))
        }
        val adapter = bluetoothAdapter ?: return Result.failure(
            IllegalStateException("Bluetooth indisponível neste dispositivo.")
        )
        if (!adapter.isEnabled) {
            return Result.failure(IllegalStateException("Ative o Bluetooth para aceitar conexões."))
        }

        pairingPin = pin
        val secureRes = runCatching {
            adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
        }
        val insecureRes = runCatching {
            adapter.listenUsingInsecureRfcommWithServiceRecord("${SERVICE_NAME}Open", INSECURE_SERVICE_UUID)
        }

        val secureSocket = secureRes.getOrNull()
        val insecureSocket = insecureRes.getOrNull()
        if (secureSocket == null && insecureSocket == null) {
            val err = secureRes.exceptionOrNull() ?: insecureRes.exceptionOrNull()
            return Result.failure(err ?: IllegalStateException("Não foi possível iniciar o servidor Bluetooth."))
        }

        secureServerSocket = secureSocket
        insecureServerSocket = insecureSocket
        isServerRunning = true
        onServerEvent("Servidor Bluetooth RFCOMM aguardando convites.")

        if (secureSocket != null) {
            secureServerJob = scope.launch(Dispatchers.IO) {
                acceptLoop(secureSocket)
            }
        }
        if (insecureSocket != null) {
            insecureServerJob = scope.launch(Dispatchers.IO) {
                acceptLoop(insecureSocket)
            }
        }
        return Result.success(Unit)
    }

    private suspend fun acceptLoop(ss: BluetoothServerSocket) {
        while (isServerRunning) {
            val socket = try {
                ss.accept()
            } catch (_: Exception) {
                break
            }
            scope.launch(Dispatchers.IO) {
                handleServerClient(socket)
            }
        }
    }

    fun stopServer() {
        isServerRunning = false
        secureServerJob?.cancel()
        insecureServerJob?.cancel()
        secureServerJob = null
        insecureServerJob = null
        runCatching { secureServerSocket?.close() }
        runCatching { insecureServerSocket?.close() }
        secureServerSocket = null
        insecureServerSocket = null
    }

    private fun isCredentialValid(credential: String): Boolean {
        return (credential.isNotBlank() && credential == pairingPin) ||
            inviteCoordinator.isTokenValid(credential)
    }

    private suspend fun handleServerClient(socket: BluetoothSocket) {
        socket.use { s ->
            val input = DataInputStream(s.inputStream)
            val output = DataOutputStream(s.outputStream)
            val command = runCatching { input.readUTF() }.getOrNull() ?: return
            val parts = command.split(":", limit = 3)

            when (parts.firstOrNull()) {
                "PING" -> {
                    val payload = JSONObject().apply {
                        put("app", "NexoLocal")
                        put("deviceId", localDeviceId)
                        put("deviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
                        put("supportsInvite", true)
                    }.toString()
                    output.writeUTF("OK")
                    output.writeUTF(payload)
                    output.flush()
                    delay(100L)
                }

                "INVITE" -> {
                    val reqId = parts.getOrNull(1).orEmpty()
                    val deviceName = parts.getOrNull(2).orEmpty().ifBlank {
                        runCatching { s.remoteDevice?.name }.getOrNull() ?: "Dispositivo Bluetooth"
                    }
                    val remoteAddr = runCatching { s.remoteDevice?.address }.getOrNull() ?: "Bluetooth"
                    inviteCoordinator.createOrGetInvite(
                        requestId = reqId,
                        requesterName = deviceName,
                        requesterAddress = remoteAddr,
                        protocol = TransportProtocol.BLUETOOTH
                    )
                    onServerEvent("Convite Bluetooth recebido de $deviceName. Aguardando decisão.")
                    val decision = inviteCoordinator.awaitDecision(reqId)
                    runCatching {
                        when {
                            decision.status == InviteStatus.ACCEPTED && decision.pinRequired -> {
                                output.writeUTF("ACCEPTED_PIN_REQUIRED")
                            }
                            decision.status == InviteStatus.ACCEPTED && decision.sessionToken != null -> {
                                output.writeUTF("ACCEPTED:${decision.sessionToken}")
                            }
                            else -> {
                                output.writeUTF(decision.status.name)
                            }
                        }
                        output.flush()
                        delay(150L)
                    }
                }

                "LIST" -> {
                    val cred = parts.getOrNull(1).orEmpty()
                    if (!isCredentialValid(cred)) {
                        output.writeUTF("ERR")
                        output.writeUTF("Convite não aceito ou PIN inválido.")
                        output.flush()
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
                    output.writeUTF("OK")
                    output.writeUTF(manifest.toJson().toString())
                    output.flush()
                    delay(150L)
                    onServerEvent("Lista enviada via Bluetooth (${sharedFiles.size} item(ns)).")
                }

                "BROWSE" -> {
                    val cred = parts.getOrNull(1).orEmpty()
                    val tail = parts.getOrNull(2).orEmpty()
                    if (!isCredentialValid(cred)) {
                        output.writeUTF("ERR")
                        output.writeUTF("Convite não aceito ou PIN inválido.")
                        output.flush()
                        return
                    }
                    val folderId = tail.substringBefore("|")
                    val docId = tail.substringAfter("|", "")
                    val result = browseProvider.buildBrowseResult(
                        folderId = folderId,
                        documentId = docId,
                        sharedFiles = sharedFiles.toList()
                    )
                    output.writeUTF("OK")
                    writeUtf8Frame(output, result.toJson().toString())
                    output.flush()
                    delay(120L)
                    onServerEvent("Pasta aberta via BT: ${result.currentTitle} (${result.entries.size} item(ns)).")
                }

                "GET" -> {
                    val cred = parts.getOrNull(1).orEmpty()
                    val fileId = parts.getOrNull(2).orEmpty()
                    if (!isCredentialValid(cred)) {
                        output.writeUTF("ERR")
                        output.writeUTF("Acesso não autorizado.")
                        output.flush()
                        return
                    }
                    val resolved = browseProvider.openRemoteFile(fileId, sharedFiles.toList())
                    if (resolved == null) {
                        output.writeUTF("ERR")
                        output.writeUTF("Arquivo não encontrado ou sem permissão.")
                        output.flush()
                        return
                    }
                    resolved.stream.use { fileIn ->
                        output.writeUTF("OK")
                        output.writeLong(resolved.sizeBytes)
                        output.writeUTF(resolved.mimeType)
                        output.writeUTF(resolved.sha256)
                        val buf = ByteArray(16 * 1024)
                        var sent = 0L
                        while (true) {
                            val r = fileIn.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            sent += r
                        }
                        output.flush()
                        onServerEvent("Enviado via BT: ${resolved.displayName} (${formatByteSize(sent)})")
                    }
                }
            }
        }
    }

    private fun writeUtf8Frame(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readUtf8Frame(input: DataInputStream): String {
        val length = input.readInt()
        require(length in 0..(20 * 1024 * 1024)) { "Resposta de pasta inválida." }
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectRfcommSocket(adapter: BluetoothAdapter, device: BluetoothDevice): BluetoothSocket {
        runCatching { adapter.cancelDiscovery() }
        val strategies: List<() -> BluetoothSocket> = listOf(
            { device.createRfcommSocketToServiceRecord(SERVICE_UUID) },
            { device.createInsecureRfcommSocketToServiceRecord(INSECURE_SERVICE_UUID) },
            { device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID) }
        )
        var lastError: Exception? = null
        for ((idx, createSocket) in strategies.withIndex()) {
            val socket = try {
                createSocket()
            } catch (e: Exception) {
                lastError = e
                continue
            }
            try {
                socket.connect()
                return socket
            } catch (e: Exception) {
                lastError = e
                runCatching { socket.close() }
                if (idx < strategies.lastIndex) {
                    delay(250L)
                    runCatching { adapter.cancelDiscovery() }
                }
            }
        }
        val label = runCatching { device.name }.getOrNull().orEmpty().ifBlank { "este aparelho" }
        throw IllegalStateException(friendlyBluetoothError(lastError?.message, label), lastError)
    }

    @SuppressLint("MissingPermission")
    suspend fun pingDevice(deviceAddress: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
                error("Permissão de Bluetooth necessária.")
            }
            val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
            if (!adapter.isEnabled) error("Bluetooth desativado.")
            val device = adapter.getRemoteDevice(deviceAddress)
            val socket = connectRfcommSocket(adapter, device)
            socket.use { s ->
                val output = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                output.writeUTF("PING")
                output.flush()
                val status = input.readUTF()
                if (status != "OK") error("Resposta inválida.")
                val obj = JSONObject(input.readUTF())
                val id = NetworkDiagnostics.normalizeDeviceId(obj.optString("deviceId", ""))
                val name = obj.optString("deviceName", "").ifBlank {
                    runCatching { device.name }.getOrNull().orEmpty().ifBlank { "Celular Bluetooth" }
                }
                id to name
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun sendInviteAndAwaitDecision(
        deviceAddress: String,
        requestId: String,
        deviceName: String
    ): Result<InviteStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
                error("Permissão de Bluetooth necessária.")
            }
            val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
            if (!adapter.isEnabled) error("Ative o Bluetooth dos dois celulares e tente novamente.")
            val device = adapter.getRemoteDevice(deviceAddress)
            val socket = connectRfcommSocket(adapter, device)
            socket.use { s ->
                val output = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                val safeName = deviceName.replace(":", " ")
                output.writeUTF("INVITE:$requestId:$safeName")
                output.flush()
                val reply = input.readUTF()
                when {
                    reply == "ACCEPTED_PIN_REQUIRED" -> InviteStatusResponse(
                        status = InviteStatus.ACCEPTED,
                        token = null,
                        pinRequired = true
                    )
                    reply.startsWith("ACCEPTED:") -> InviteStatusResponse(
                        status = InviteStatus.ACCEPTED,
                        token = reply.removePrefix("ACCEPTED:"),
                        pinRequired = false
                    )
                    reply == InviteStatus.DECLINED.name -> InviteStatusResponse(InviteStatus.DECLINED)
                    reply == InviteStatus.CANCELLED.name -> InviteStatusResponse(InviteStatus.CANCELLED)
                    else -> InviteStatusResponse(InviteStatus.EXPIRED)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchManifest(deviceAddress: String, credential: String): Result<RemoteManifest> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
                    error("Permissão de Bluetooth necessária.")
                }
                val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
                if (!adapter.isEnabled) error("Ative o Bluetooth dos dois celulares e tente novamente.")
                val device = adapter.getRemoteDevice(deviceAddress)
                val socket = connectRfcommSocket(adapter, device)
                socket.use { s ->
                    val output = DataOutputStream(s.outputStream)
                    val input = DataInputStream(s.inputStream)
                    output.writeUTF("LIST:${credential.trim()}")
                    output.flush()
                    val status = input.readUTF()
                    if (status != "OK") {
                        error(runCatching { input.readUTF() }.getOrDefault("Falha na autenticação Bluetooth."))
                    }
                    RemoteManifest.fromJson(input.readUTF())
                }
            }
        }

    @SuppressLint("MissingPermission")
    suspend fun browseRemote(
        deviceAddress: String,
        credential: String,
        folderId: String = "",
        documentId: String = ""
    ): Result<RemoteBrowseResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
                error("Permissão de Bluetooth necessária.")
            }
            val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
            if (!adapter.isEnabled) error("Ative o Bluetooth dos dois celulares e tente novamente.")
            val device = adapter.getRemoteDevice(deviceAddress)
            val socket = connectRfcommSocket(adapter, device)
            socket.use { s ->
                val output = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                output.writeUTF("BROWSE:${credential.trim()}:$folderId|$documentId")
                output.flush()
                val status = input.readUTF()
                if (status != "OK") {
                    error(runCatching { input.readUTF() }.getOrDefault("Falha ao abrir pasta via Bluetooth."))
                }
                RemoteBrowseResult.fromJson(readUtf8Frame(input))
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun downloadFile(
        deviceAddress: String,
        credential: String,
        item: RemoteFileItem,
        onProgress: (bytesRead: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ): Result<Pair<SaveResult, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) {
                error("Permissão de Bluetooth necessária.")
            }
            val adapter = bluetoothAdapter ?: error("Bluetooth indisponível.")
            if (!adapter.isEnabled) error("Ative o Bluetooth dos dois celulares e tente novamente.")
            val device = adapter.getRemoteDevice(deviceAddress)
            val startTime = System.currentTimeMillis()
            val socket = connectRfcommSocket(adapter, device)
            socket.use { s ->
                val output = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                output.writeUTF("GET:${credential.trim()}:${item.id}")
                output.flush()
                val status = input.readUTF()
                if (status != "OK") {
                    error(runCatching { input.readUTF() }.getOrDefault("Falha ao solicitar arquivo por Bluetooth."))
                }
                val totalBytes = input.readLong()
                val mimeType = input.readUTF()
                val expectedHash = input.readUTF()
                val boundedStream = if (totalBytes > 0L) BoundedInputStream(input, totalBytes) else input

                val saved = repository.saveStreamToStorage(
                    fileName = item.displayName,
                    mimeType = mimeType,
                    category = item.category,
                    inputStream = boundedStream,
                    expectedBytes = totalBytes,
                    onProgress = { written ->
                        val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                        val speed = (written / elapsedSec).toLong()
                        onProgress(written, totalBytes, speed)
                    }
                )
                val verified = expectedHash.isBlank() || expectedHash.equals(saved.sha256Hex, ignoreCase = true)
                saved to verified
            }
        }
    }

    private class BoundedInputStream(
        source: InputStream,
        private var remaining: Long
    ) : FilterInputStream(source) {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = super.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val read = super.read(b, off, toRead)
            if (read > 0) remaining -= read
            return read
        }
    }
}
