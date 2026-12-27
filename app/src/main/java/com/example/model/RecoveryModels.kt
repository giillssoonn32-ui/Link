package com.example.model

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

enum class TransportProtocol(val label: String) {
    WIFI("Wi-Fi LAN"),
    BLUETOOTH("Bluetooth")
}

enum class FileCategory(val label: String) {
    PHOTO("Foto"),
    VIDEO("Vídeo"),
    DOCUMENT("Documento"),
    APP_LIST("Lista de Apps"),
    APK("APK")
}

enum class TransferStatus(val label: String) {
    QUEUED("Na fila"),
    IN_PROGRESS("Transferindo"),
    COMPLETED("Concluído"),
    FAILED("Falhou"),
    CANCELLED("Cancelado")
}

data class LocalSharedFile(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory,
    val uri: Uri? = null,
    val rawBytes: ByteArray? = null,
    val sha256: String = ""
)

data class RemoteFileItem(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory,
    val sha256: String = ""
)

data class RemoteManifest(
    val deviceName: String,
    val deviceModel: String,
    val androidVersion: String,
    val protocolVersion: Int = 1,
    val items: List<RemoteFileItem>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceName", deviceName)
        put("deviceModel", deviceModel)
        put("androidVersion", androidVersion)
        put("protocolVersion", protocolVersion)
        put("items", JSONArray().apply {
            items.forEach { item ->
                put(JSONObject().apply {
                    put("id", item.id)
                    put("displayName", item.displayName)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("category", item.category.name)
                    put("sha256", item.sha256)
                })
            }
        })
    }

    companion object {
        fun fromJson(json: String): RemoteManifest {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val categoryName = o.optString("category", FileCategory.DOCUMENT.name)
                    val category = FileCategory.entries.firstOrNull { it.name == categoryName }
                        ?: FileCategory.DOCUMENT
                    add(
                        RemoteFileItem(
                            id = o.getString("id"),
                            displayName = o.getString("displayName"),
                            mimeType = o.optString("mimeType", "application/octet-stream"),
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            category = category,
                            sha256 = o.optString("sha256", "")
                        )
                    )
                }
            }
            return RemoteManifest(
                deviceName = obj.optString("deviceName", "Dispositivo Android"),
                deviceModel = obj.optString("deviceModel", ""),
                androidVersion = obj.optString("androidVersion", ""),
                protocolVersion = obj.optInt("protocolVersion", 1),
                items = list
            )
        }
    }
}

data class AuthorizedFolder(
    val id: String,
    val displayName: String,
    val treeUri: String
)

data class RemoteBrowseEntry(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory,
    val folderId: String = "",
    val documentId: String = "",
    val sha256: String = ""
) {
    fun toRemoteFileItem(): RemoteFileItem = RemoteFileItem(
        id = id,
        displayName = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        category = category,
        sha256 = sha256
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("isDirectory", isDirectory)
        put("mimeType", mimeType)
        put("sizeBytes", sizeBytes)
        put("category", category.name)
        put("folderId", folderId)
        put("documentId", documentId)
        put("sha256", sha256)
    }

    companion object {
        fun fromJson(obj: JSONObject): RemoteBrowseEntry {
            val categoryName = obj.optString("category", FileCategory.DOCUMENT.name)
            val category = FileCategory.entries.firstOrNull { it.name == categoryName }
                ?: FileCategory.DOCUMENT
            return RemoteBrowseEntry(
                id = obj.optString("id", ""),
                name = obj.optString("name", "Arquivo"),
                isDirectory = obj.optBoolean("isDirectory", false),
                mimeType = obj.optString("mimeType", "application/octet-stream"),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                category = category,
                folderId = obj.optString("folderId", ""),
                documentId = obj.optString("documentId", ""),
                sha256 = obj.optString("sha256", "")
            )
        }
    }
}

data class RemoteBrowseResult(
    val deviceName: String,
    val androidVersion: String,
    val folderId: String,
    val documentId: String,
    val currentTitle: String,
    val entries: List<RemoteBrowseEntry>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceName", deviceName)
        put("androidVersion", androidVersion)
        put("folderId", folderId)
        put("documentId", documentId)
        put("currentTitle", currentTitle)
        put("entries", JSONArray().apply {
            entries.forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(raw: String): RemoteBrowseResult {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("entries") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    add(RemoteBrowseEntry.fromJson(arr.getJSONObject(i)))
                }
            }
            return RemoteBrowseResult(
                deviceName = obj.optString("deviceName", "Dispositivo Android"),
                androidVersion = obj.optString("androidVersion", ""),
                folderId = obj.optString("folderId", ""),
                documentId = obj.optString("documentId", ""),
                currentTitle = obj.optString("currentTitle", "Início"),
                entries = list
            )
        }
    }
}

data class InstalledAppEntry(
    val appName: String,
    val packageName: String,
    val versionName: String
)

data class DiscoveredWifiPeer(
    val serviceName: String,
    val host: String,
    val port: Int,
    val deviceId: String = ""
)

data class LanHostDevice(
    val ipAddress: String,
    val hostName: String = "",
    val isNexoLocal: Boolean = false,
    val nexoDeviceName: String = "",
    val nexoDeviceId: String = "",
    val port: Int = 8473
)

data class PairedBluetoothPeer(
    val name: String,
    val address: String,
    val isPhone: Boolean = false,
    val deviceId: String = ""
)

data class ActiveTransfer(
    val fileId: String,
    val fileName: String,
    val category: FileCategory,
    val protocol: TransportProtocol,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val status: TransferStatus,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class DeviceRadioStatus(
    val localWifiIp: String? = null,
    val isWifiConnected: Boolean = false,
    val isBluetoothSupported: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val hasBluetoothConnectPermission: Boolean = false,
    val deviceLabel: String = ""
)

data class ProbeResult(
    val host: String,
    val port: Int,
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val message: String
)

enum class InviteStatus(val label: String) {
    PENDING("Aguardando resposta"),
    ACCEPTED("Aceito"),
    DECLINED("Recusado"),
    EXPIRED("Expirado"),
    CANCELLED("Cancelado")
}

data class ConnectionInvite(
    val requestId: String,
    val requesterName: String,
    val requesterAddress: String,
    val protocol: TransportProtocol,
    val status: InviteStatus = InviteStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    val sessionToken: String? = null,
    val pinRequired: Boolean = false
)

data class AuthorizedSession(
    val token: String,
    val deviceName: String,
    val address: String,
    val protocol: TransportProtocol,
    val authorizedAt: Long = System.currentTimeMillis()
)

data class GuideTriageState(
    val screenLightsUp: Boolean? = null,
    val touchPartiallyWorks: Boolean? = null,
    val wifiConnected: Boolean? = null,
    val bluetoothPaired: Boolean? = null,
    val wirelessDebugEnabled: Boolean? = null
)

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "${value.toLong()} ${units[unitIndex]}"
    } else {
        String.format("%.1f %s", value, units[unitIndex])
    }
}
