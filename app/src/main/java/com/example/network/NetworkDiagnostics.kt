package com.example.network

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.example.model.DeviceRadioStatus
import com.example.model.DiscoveredWifiPeer
import com.example.model.LanHostDevice
import com.example.model.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL

data class NetworkEndpointInfo(
    val label: String,
    val ipAddress: String
)

object NetworkDiagnostics {

    fun inspectRadios(context: Context): DeviceRadioStatus {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val activeNetwork = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(activeNetwork)
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifiIp = findLocalIpv4Address()

        val btManager = context.getSystemService(BluetoothManager::class.java)
        val btAdapter = btManager?.adapter
        val hasBtPermission = hasBluetoothConnectPermission(context)
        val isBtEnabled = if (btAdapter == null) {
            false
        } else {
            runCatching { btAdapter.isEnabled }.getOrDefault(false)
        }

        return DeviceRadioStatus(
            localWifiIp = wifiIp,
            isWifiConnected = isWifi || wifiIp != null,
            isBluetoothSupported = btAdapter != null,
            isBluetoothEnabled = isBtEnabled,
            hasBluetoothConnectPermission = hasBtPermission,
            deviceLabel = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        )
    }

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun getAvailableStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    fun findAllLocalIpv4Addresses(): List<NetworkEndpointInfo> {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            val results = mutableListOf<NetworkEndpointInfo>()
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val name = intf.name.lowercase()
                val label = when {
                    name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> "Hotspot"
                    name.startsWith("wlan") -> "Wi-Fi"
                    name.startsWith("eth") -> "Cabo/Ethernet"
                    name.startsWith("p2p") -> "Wi-Fi Direct"
                    else -> continue
                }
                for (addr in intf.inetAddresses) {
                    if (addr.isLoopbackAddress || addr !is Inet4Address) continue
                    val host = addr.hostAddress ?: continue
                    results.add(NetworkEndpointInfo(label = label, ipAddress = host))
                }
            }
            results.distinctBy { it.ipAddress }
        }.getOrDefault(emptyList())
    }

    fun findLocalIpv4Address(): String? {
        val all = findAllLocalIpv4Addresses()
        all.firstOrNull { it.label == "Wi-Fi" }?.let { return it.ipAddress }
        all.firstOrNull()?.let { return it.ipAddress }
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr.isLoopbackAddress || addr !is Inet4Address) continue
                    return addr.hostAddress
                }
            }
            null
        }.getOrNull()
    }

    suspend fun probeTcpEndpoint(host: String, port: Int, timeoutMs: Int = 2500): ProbeResult =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim()
            if (cleanHost.isEmpty() || port !in 1..65535) {
                return@withContext ProbeResult(
                    host = cleanHost,
                    port = port,
                    reachable = false,
                    message = "Informe um endereço IP válido e porta entre 1 e 65535."
                )
            }
            val start = System.currentTimeMillis()
            return@withContext try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(cleanHost, port), timeoutMs)
                }
                val elapsed = System.currentTimeMillis() - start
                ProbeResult(
                    host = cleanHost,
                    port = port,
                    reachable = true,
                    latencyMs = elapsed,
                    message = "Porta acessível na rede local (${elapsed} ms)."
                )
            } catch (_: Exception) {
                ProbeResult(
                    host = cleanHost,
                    port = port,
                    reachable = false,
                    message = "Sem resposta em $cleanHost:$port. Verifique se ambos estão no mesmo Wi-Fi e se o servidor está ativo."
                )
            }
        }

    internal fun extractSubnetPrefixes(localIps: List<String>): List<String> {
        return localIps.mapNotNull { ip ->
            val parts = ip.trim().split(".")
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                "${parts[0]}.${parts[1]}.${parts[2]}."
            } else null
        }.distinct()
    }

    internal fun normalizeDeviceId(raw: String): String {
        val cleaned = raw.trim().uppercase()
            .replace(" ", "")
            .replace("_", "-")
        if (cleaned.isEmpty()) return ""
        val digitsOnly = cleaned.removePrefix("NL-").removePrefix("NL").filter { it.isDigit() }
        return if (digitsOnly.length in 3..6 && cleaned.replace("-", "").replace("NL", "").all { it.isDigit() }) {
            "NL-$digitsOnly"
        } else {
            cleaned
        }
    }

    internal fun isIpv4Address(raw: String): Boolean {
        val hostPart = raw.trim().substringBefore(":")
        val parts = hostPart.split(".")
        return parts.size == 4 && parts.all { it.isNotEmpty() && it.toIntOrNull() in 0..255 }
    }

    internal fun parsePingPeerJson(rawJson: String, host: String, port: Int): DiscoveredWifiPeer? {
        return runCatching {
            val obj = JSONObject(rawJson)
            val app = obj.optString("app", "")
            if (!app.equals("NexoLocal", ignoreCase = true) &&
                !app.equals("ResgateLink", ignoreCase = true)
            ) {
                return null
            }
            val deviceName = obj.optString("deviceName", "").trim().ifBlank { "Celular NexoLocal" }
            val deviceId = normalizeDeviceId(obj.optString("deviceId", ""))
            DiscoveredWifiPeer(
                serviceName = deviceName,
                host = host,
                port = port,
                deviceId = deviceId
            )
        }.getOrNull()
    }

    suspend fun scanAllWifiHosts(
        port: Int = TransferProtocolServer.DEFAULT_PORT,
        onNexoPeerFound: (DiscoveredWifiPeer) -> Unit,
        onLanHostFound: (LanHostDevice) -> Unit = {}
    ): List<DiscoveredWifiPeer> = withContext(Dispatchers.IO) {
        val localIps = findAllLocalIpv4Addresses().map { it.ipAddress }.toSet()
        val prefixes = extractSubnetPrefixes(localIps.toList())
        if (prefixes.isEmpty()) return@withContext emptyList()

        val candidates = buildList {
            for (prefix in prefixes) {
                // Prioritize gateway .1 first so Hotspot peers appear almost instantly.
                val gateway = "${prefix}1"
                if (gateway !in localIps) add(gateway)
                for (hostOctet in 2..254) {
                    val ip = "$prefix$hostOctet"
                    if (ip !in localIps) add(ip)
                }
            }
        }.distinct()

        val semaphore = Semaphore(32)
        val found = mutableListOf<DiscoveredWifiPeer>()

        coroutineScope {
            candidates.map { ip ->
                async {
                    semaphore.withPermit {
                        val peer = probeNexoLocalPing(ip, port)
                        if (peer != null) {
                            synchronized(found) { found.add(peer) }
                            onNexoPeerFound(peer)
                            onLanHostFound(
                                LanHostDevice(
                                    ipAddress = ip,
                                    hostName = peer.serviceName,
                                    isNexoLocal = true,
                                    nexoDeviceName = peer.serviceName,
                                    nexoDeviceId = peer.deviceId,
                                    port = port
                                )
                            )
                        } else if (isGenericLanHostReachable(ip)) {
                            val resolvedName = runCatching {
                                val host = InetAddress.getByName(ip).canonicalHostName.orEmpty()
                                if (host.isNotBlank() && host != ip) host else ""
                            }.getOrDefault("")
                            onLanHostFound(
                                LanHostDevice(
                                    ipAddress = ip,
                                    hostName = resolvedName,
                                    isNexoLocal = false,
                                    port = port
                                )
                            )
                        }
                    }
                }
            }.awaitAll()
        }

        found.distinctBy { "${it.host}:${it.port}" }
    }

    suspend fun scanLocalWifiPeers(
        port: Int = TransferProtocolServer.DEFAULT_PORT,
        onPeerFound: (DiscoveredWifiPeer) -> Unit
    ): List<DiscoveredWifiPeer> = scanAllWifiHosts(port = port, onNexoPeerFound = onPeerFound)

    private fun isGenericLanHostReachable(host: String): Boolean {
        val reachable = runCatching { InetAddress.getByName(host).isReachable(200) }.getOrDefault(false)
        if (reachable) return true
        // Fallback probe on common phone/router TCP ports when ICMP is blocked by Android/router.
        val commonPorts = intArrayOf(80, 443, 62078, 5555, 8080)
        for (p in commonPorts) {
            val ok = try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, p), 140)
                }
                true
            } catch (_: Exception) {
                false
            }
            if (ok) return true
        }
        return false
    }

    private fun probeNexoLocalPing(host: String, port: Int): DiscoveredWifiPeer? {
        val tcpOk = try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 300)
            }
            true
        } catch (_: Exception) {
            false
        }
        if (!tcpOk) return null

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("http://$host:$port/api/ping").openConnection() as HttpURLConnection).apply {
                connectTimeout = 600
                readTimeout = 900
                requestMethod = "GET"
                useCaches = false
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parsePingPeerJson(body, host, port)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
