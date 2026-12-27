package com.example.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import com.example.data.RecoveryRepository
import com.example.data.SaveResult
import com.example.model.InviteStatus
import com.example.model.LocalSharedFile
import com.example.model.PairedBluetoothPeer
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import com.example.model.TransportProtocol
import com.example.model.formatByteSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BluetoothTransferManager(
    private val context: Context,
    private val repository: RecoveryRepository,
    private val inviteCoordinator: InviteCoordinator,
    private val scope: CoroutineScope,
    private val onServerEvent: (String) -> Unit
) {
    companion object {
        const val SERVICE_NAME = "ResgateLinkBT"
        val SERVICE_UUID: UUID = UUID.fromString("8e7b2e10-9f41-4c23-a3a7-52b0d891e104")
    }

    private val bluetoothAdapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private var serverSocket: BluetoothServerSocket? = null
    private var serverJob: Job? = null
    private val sharedFiles = CopyOnWriteArrayList<LocalSharedFile>()

    @Volatile
    private var pairingPin: String = "0000"

    @Volatile
    var isServerRunning: Boolean = false
        private set

    fun updateSharedFiles(files: List<LocalSharedFile>) {
        sharedFiles.clear()
        sharedFiles.addAll(files)
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<PairedBluetoothPeer> {
        if (!NetworkDiagnostics.hasBluetoothConnectPermission(context)) return emptyList()
        val adapter = bluetoothAdapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching {
            adapter.bondedDevices.map { device ->
                PairedBluetoothPeer(
                    name = device.name ?: "Dispositivo Bluetooth",
                    address = device.address
                )
            }.sortedBy { it.name.lowercase() }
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
        return runCatching {
            val ss = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
            serverSocket = ss
            isServerRunning = true
            serverJob = scope.launch(Dispatchers.IO) {
                onServerEvent("Servidor Bluetooth RFCOMM aguardando convites.")
                while (isActive) {
                    val socket = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        handleServerClient(socket)
                    }
                }
            }
        }
    }

    fun stopServer() {
        isServerRunning = false
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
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
                        if (decision.status == InviteStatus.ACCEPTED && decision.sessionToken != null) {
                            output.writeUTF("ACCEPTED:${decision.sessionToken}")
                        } else {
                            output.writeUTF(decision.status.name)
                        }
                        output.flush()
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
                    onServerEvent("Lista enviada via Bluetooth (${sharedFiles.size} item(ns)).")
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
                    val target = sharedFiles.firstOrNull { it.id == fileId }
                    if (target == null) {
                        output.writeUTF("ERR")
                        output.writeUTF("Arquivo não encontrado.")
                        output.flush()
                        return
                    }
                    val stream = repository.openSharedFileStream(target)
                    if (stream == null) {
                        output.writeUTF("ERR")
                        output.writeUTF("Falha ao abrir arquivo.")
                        output.flush()
                        return
                    }
                    stream.use { fileIn ->
                        output.writeUTF("OK")
                        output.writeLong(target.sizeBytes)
                        output.writeUTF(target.mimeType)
                        output.writeUTF(target.sha256)
                        val buf = ByteArray(16 * 1024)
                        var sent = 0L
                        while (true) {
                            val r = fileIn.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            sent += r
                        }
                        output.flush()
                        onServerEvent("Enviado via BT: ${target.displayName} (${formatByteSize(sent)})")
                    }
                }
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
            val device = adapter.getRemoteDevice(deviceAddress)
            adapter.cancelDiscovery()
            val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
            socket.use { s ->
                s.connect()
                val output = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                val safeName = deviceName.replace(":", " ")
                output.writeUTF("INVITE:$requestId:$safeName")
                output.flush()
                val reply = input.readUTF()
                when {
                    reply.startsWith("ACCEPTED:") -> InviteStatusResponse(
                        status = InviteStatus.ACCEPTED,
                        token = reply.removePrefix("ACCEPTED:")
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
                val device = adapter.getRemoteDevice(deviceAddress)
                adapter.cancelDiscovery()
                val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                socket.use { s ->
                    s.connect()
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
            val device = adapter.getRemoteDevice(deviceAddress)
            adapter.cancelDiscovery()
            val startTime = System.currentTimeMillis()
            val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
            socket.use { s ->
                s.connect()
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
