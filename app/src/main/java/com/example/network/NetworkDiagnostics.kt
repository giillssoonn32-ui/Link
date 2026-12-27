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
import com.example.model.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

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
}
