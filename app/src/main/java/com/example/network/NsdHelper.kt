package com.example.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.model.DiscoveredWifiPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap

class NsdHelper(context: Context) {

    companion object {
        const val SERVICE_TYPE = "_resgatelink._tcp."
    }

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null

    private val peersMap = ConcurrentHashMap<String, DiscoveredWifiPeer>()
    private val _discoveredPeers = MutableStateFlow<List<DiscoveredWifiPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredWifiPeer>> = _discoveredPeers.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    fun registerService(deviceName: String, port: Int, onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        val manager = nsdManager ?: run {
            onResult(false, "NSD indisponível neste dispositivo.")
            return
        }
        unregisterService()

        val cleanName = "ResgateLink-${deviceName.replace(Regex("[^A-Za-z0-9]"), "").take(16)}"
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = cleanName
            serviceType = SERVICE_TYPE
            setPort(port)
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
                onResult(true, info.serviceName)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                onResult(false, "Falha ao anunciar na rede (código $errorCode).")
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            onResult(false, it.message)
        }
    }

    fun unregisterService() {
        val manager = nsdManager ?: return
        registrationListener?.let { listener ->
            runCatching { manager.unregisterService(listener) }
        }
        registrationListener = null
        registeredServiceName = null
    }

    fun startDiscovery() {
        val manager = nsdManager ?: return
        stopDiscovery()
        peersMap.clear()
        _discoveredPeers.value = emptyList()

        runCatching {
            val lock = wifiManager?.createMulticastLock("ResgateLinkNsdLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isDiscovering.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_resgatelink")) return
                if (registeredServiceName != null && service.serviceName == registeredServiceName) return
                resolvePeer(manager, service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                peersMap.remove(service.serviceName)
                _discoveredPeers.value = peersMap.values.sortedBy { it.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isDiscovering.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
            }
        }
        discoveryListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            _isDiscovering.value = false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePeer(manager: NsdManager, service: NsdServiceInfo) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

            override fun onServiceResolved(info: NsdServiceInfo) {
                val hostAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    info.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                        ?: info.hostAddresses.firstOrNull()?.hostAddress
                } else {
                    info.host?.hostAddress
                } ?: return

                peersMap[info.serviceName] = DiscoveredWifiPeer(
                    serviceName = info.serviceName,
                    host = hostAddr,
                    port = info.port
                )
                _discoveredPeers.value = peersMap.values.sortedBy { it.serviceName }
            }
        }
        runCatching { manager.resolveService(service, resolveListener) }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        discoveryListener?.let { listener ->
            if (manager != null) {
                runCatching { manager.stopServiceDiscovery(listener) }
            }
        }
        discoveryListener = null
        _isDiscovering.value = false
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }
}
