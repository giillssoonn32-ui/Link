package com.example.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import com.example.BuildConfig
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AuthorizedFolderStore
import com.example.data.RecoveryRepository
import com.example.data.local.RecoveryDatabase
import com.example.data.local.SavedPeerEntity
import com.example.data.local.TransferRecord
import com.example.model.ActiveTransfer
import com.example.model.AuthorizedFolder
import com.example.model.AuthorizedSession
import com.example.model.ConnectionInvite
import com.example.model.DeviceRadioStatus
import com.example.model.DiscoveredWifiPeer
import com.example.model.FileCategory
import com.example.model.GuideTriageState
import com.example.model.InviteStatus
import com.example.model.LanHostDevice
import com.example.model.LocalSharedFile
import com.example.model.PairedBluetoothPeer
import com.example.model.ProbeResult
import com.example.model.RecoveredAppsReport
import com.example.model.RemoteBrowseEntry
import com.example.model.RemoteBrowseResult
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import com.example.model.TransferStatus
import com.example.model.TransportProtocol
import com.example.network.AppUpdateChecker
import com.example.network.BluetoothTransferManager
import com.example.network.InviteCoordinator
import com.example.network.NetworkDiagnostics
import com.example.network.NetworkEndpointInfo
import com.example.network.NsdHelper
import com.example.network.RemoteBrowseProvider
import com.example.network.TransferProtocolClient
import com.example.network.TransferProtocolServer
import com.example.network.UpdateCheckResult
import com.example.network.UpdateCheckStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

data class FolderBreadcrumb(
    val title: String,
    val folderId: String,
    val documentId: String
)

data class PinChallenge(
    val protocol: TransportProtocol,
    val host: String,
    val port: Int,
    val peerAddress: String,
    val deviceLabel: String,
    val isVerifying: Boolean = false,
    val errorMessage: String? = null
)

data class ReceiverUiState(
    val protocol: TransportProtocol = TransportProtocol.WIFI,
    val manualHost: String = "",
    val manualPort: String = TransferProtocolServer.DEFAULT_PORT.toString(),
    val targetQuery: String = "",
    val isSearchingById: Boolean = false,
    val pin: String = "",
    val sessionToken: String? = null,
    val isConnecting: Boolean = false,
    val isAwaitingInviteApproval: Boolean = false,
    val inviteCountdownSec: Int = 0,
    val pendingInviteTarget: String? = null,
    val activeInviteRequestId: String? = null,
    val pinChallenge: PinChallenge? = null,
    val connectedPeerLabel: String? = null,
    val connectedAddress: String? = null,
    val connectedProtocol: TransportProtocol? = null,
    val remoteManifest: RemoteManifest? = null,
    val browseBreadcrumbs: List<FolderBreadcrumb> = emptyList(),
    val browseEntries: List<RemoteBrowseEntry> = emptyList(),
    val isBrowsingFolders: Boolean = false,
    val selectedFileIds: Set<String> = emptySet(),
    val selectedFileItems: Map<String, RemoteFileItem> = emptyMap(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val categoryFilter: FileCategory? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    val isDownloading: Boolean
        get() = activeTransfers.any {
            it.status == TransferStatus.IN_PROGRESS || it.status == TransferStatus.QUEUED
        }
    val hasFailedTransfers: Boolean
        get() = activeTransfers.any {
            it.status == TransferStatus.FAILED || it.status == TransferStatus.CANCELLED
        }
    val selectedTotalBytes: Long
        get() = if (selectedFileItems.isNotEmpty()) {
            selectedFileItems.values.sumOf { it.sizeBytes }
        } else {
            remoteManifest?.items?.filter { it.id in selectedFileIds }?.sumOf { it.sizeBytes } ?: 0L
        }
}

data class SenderUiState(
    val sharedFiles: List<LocalSharedFile> = emptyList(),
    val isPreparingFiles: Boolean = false,
    val isWifiServerRunning: Boolean = false,
    val isBluetoothServerRunning: Boolean = false,
    val serverPort: Int = TransferProtocolServer.DEFAULT_PORT,
    val pairingPin: String = generatePin(),
    val deviceId: String = "",
    val requirePinAfterAccept: Boolean = true,
    val keepScreenOn: Boolean = true,
    val activeOutgoingFile: String? = null,
    val outgoingSentBytes: Long = 0L,
    val outgoingTotalBytes: Long = 0L,
    val installedAppsCount: Int? = null,
    val serverEvents: List<String> = emptyList(),
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    val totalSharedBytes: Long get() = sharedFiles.sumOf { it.sizeBytes }
    val outgoingProgress: Float
        get() = if (outgoingTotalBytes > 0L) {
            (outgoingSentBytes.toFloat() / outgoingTotalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

private fun generatePin(): String = Random.nextInt(1000, 9999).toString()

private fun generateDeviceId(): String = "NL-${Random.nextInt(1000, 9999)}"

class RecoveryViewModel(application: Application) : AndroidViewModel(application) {

    private val database = RecoveryDatabase.getInstance(application)
    private val repository = RecoveryRepository(application, database.recoveryDao())
    private val folderStore = AuthorizedFolderStore(application)
    private val browseProvider = RemoteBrowseProvider(repository, folderStore)
    private val wifiClient = TransferProtocolClient(repository)
    private val nsdHelper = NsdHelper(application)

    private val inviteCoordinator = InviteCoordinator()

    val authorizedFolders: StateFlow<List<AuthorizedFolder>> = folderStore.folders

    private val wifiServer = TransferProtocolServer(
        repository = repository,
        browseProvider = browseProvider,
        inviteCoordinator = inviteCoordinator,
        scope = viewModelScope,
        onEvent = ::appendServerEvent,
        onOutgoingProgress = { name, sent, total ->
            _senderState.update {
                it.copy(
                    activeOutgoingFile = name,
                    outgoingSentBytes = sent,
                    outgoingTotalBytes = total
                )
            }
        },
        onIncomingUploadSaved = { fileName, sizeBytes, category, savedUri, peerAddress ->
            _senderState.update {
                it.copy(
                    errorMessage = null,
                    infoMessage = "Arquivo recebido pelo link: $fileName"
                )
            }
            _availableStorageBytes.value = NetworkDiagnostics.getAvailableStorageBytes()
            viewModelScope.launch {
                repository.logTransfer(
                    TransferRecord(
                        fileName = fileName,
                        category = category.name,
                        protocol = TransportProtocol.WIFI.name,
                        direction = "RECEIVED",
                        sizeBytes = sizeBytes,
                        status = TransferStatus.COMPLETED.name,
                        peerName = "Portal web ($peerAddress)",
                        savedUri = savedUri,
                        sha256Verified = false
                    )
                )
            }
        },
        apkFileProvider = {
            val info = getApplication<Application>().applicationInfo
            if (info.splitSourceDirs.isNullOrEmpty() && !info.sourceDir.isNullOrBlank()) {
                java.io.File(info.sourceDir).takeIf { it.exists() && it.canRead() && it.length() > 0L }
            } else {
                null
            }
        }
    )

    private val bluetoothManager = BluetoothTransferManager(
        context = application,
        repository = repository,
        browseProvider = browseProvider,
        inviteCoordinator = inviteCoordinator,
        scope = viewModelScope,
        onServerEvent = ::appendServerEvent
    )

    private var downloadJob: Job? = null
    private var inviteJob: Job? = null
    private var lanScanJob: Job? = null

    val pendingInvites: StateFlow<List<ConnectionInvite>> = inviteCoordinator.pendingInvites
    val authorizedSessions: StateFlow<List<AuthorizedSession>> = inviteCoordinator.authorizedSessions

    private val _radioStatus = MutableStateFlow(NetworkDiagnostics.inspectRadios(application))
    val radioStatus: StateFlow<DeviceRadioStatus> = _radioStatus.asStateFlow()

    private val _lanScannedPeers = MutableStateFlow<List<DiscoveredWifiPeer>>(emptyList())
    private val _lanDevices = MutableStateFlow<List<LanHostDevice>>(emptyList())
    val lanDevices: StateFlow<List<LanHostDevice>> = _lanDevices.asStateFlow()
    private val _isLanScanning = MutableStateFlow(false)
    private val _btDeviceIds = MutableStateFlow<Map<String, String>>(emptyMap())

    val discoveredWifiPeers: StateFlow<List<DiscoveredWifiPeer>> = combine(
        nsdHelper.discoveredPeers,
        _lanScannedPeers
    ) { nsdPeers, lanPeers ->
        val merged = linkedMapOf<String, DiscoveredWifiPeer>()
        nsdPeers.forEach { merged["${it.host}:${it.port}"] = it }
        // Prefer friendly deviceName and deviceId returned directly by /api/ping when both find the same host:port.
        lanPeers.forEach { merged["${it.host}:${it.port}"] = it }
        merged.values.sortedBy { it.serviceName.lowercase() }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val isDiscoveringWifi: StateFlow<Boolean> = combine(
        nsdHelper.isDiscovering,
        _isLanScanning
    ) { nsdActive, lanActive ->
        nsdActive || lanActive
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    private val _pairedBluetoothPeers = MutableStateFlow<List<PairedBluetoothPeer>>(emptyList())
    val pairedBluetoothPeers: StateFlow<List<PairedBluetoothPeer>> = combine(
        _pairedBluetoothPeers,
        _btDeviceIds
    ) { peers, ids ->
        peers.map { peer ->
            val knownId = ids[peer.address].orEmpty()
            if (knownId.isNotBlank()) peer.copy(deviceId = knownId) else peer
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val nearbyBluetoothPeers: StateFlow<List<PairedBluetoothPeer>> = bluetoothManager.nearbyPeers
    val isDiscoveringBluetooth: StateFlow<Boolean> = bluetoothManager.isDiscovering

    val transferHistory: StateFlow<List<TransferRecord>> = repository.transferHistory.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val savedPeers: StateFlow<List<SavedPeerEntity>> = repository.savedPeers.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _receiverState = MutableStateFlow(ReceiverUiState())
    val receiverState: StateFlow<ReceiverUiState> = _receiverState.asStateFlow()

    private val _senderState = MutableStateFlow(SenderUiState())
    val senderState: StateFlow<SenderUiState> = _senderState.asStateFlow()

    private val _triageState = MutableStateFlow(GuideTriageState())
    val triageState: StateFlow<GuideTriageState> = _triageState.asStateFlow()

    private val _probeResult = MutableStateFlow<ProbeResult?>(null)
    val probeResult: StateFlow<ProbeResult?> = _probeResult.asStateFlow()

    private val _isProbing = MutableStateFlow(false)
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()

    private val prefs = application.getSharedPreferences("resgatelink_prefs", android.content.Context.MODE_PRIVATE)
    private val _highContrastEnabled = MutableStateFlow(prefs.getBoolean("high_contrast", false))
    val highContrastEnabled: StateFlow<Boolean> = _highContrastEnabled.asStateFlow()

    private val _updateSourceUrl = MutableStateFlow(
        prefs.getString("update_source_url", AppUpdateChecker.DEFAULT_RELEASES_API_URL)
            ?.takeIf { it.isNotBlank() }
            ?: AppUpdateChecker.DEFAULT_RELEASES_API_URL
    )
    val updateSourceUrl: StateFlow<String> = _updateSourceUrl.asStateFlow()

    private val _updateState = MutableStateFlow(
        UpdateCheckResult(
            status = UpdateCheckStatus.IDLE,
            currentVersion = BuildConfig.VERSION_NAME,
            checkedAtMillis = prefs.getLong("last_update_check_ms", 0L).takeIf { it > 0L }
        )
    )
    val updateState: StateFlow<UpdateCheckResult> = _updateState.asStateFlow()

    fun checkForAppUpdates() {
        val currentVersion = BuildConfig.VERSION_NAME
        val source = _updateSourceUrl.value
        viewModelScope.launch {
            _updateState.update {
                it.copy(
                    status = UpdateCheckStatus.CHECKING,
                    currentVersion = currentVersion,
                    message = "Consultando atualizações..."
                )
            }
            val result = AppUpdateChecker.checkForUpdates(currentVersion = currentVersion, sourceUrl = source)
            result.checkedAtMillis?.let { ts ->
                prefs.edit().putLong("last_update_check_ms", ts).apply()
            }
            _updateState.value = result
        }
    }

    fun saveUpdateSourceUrl(rawUrl: String) {
        val clean = rawUrl.trim().ifBlank { AppUpdateChecker.DEFAULT_RELEASES_API_URL }
        prefs.edit().putString("update_source_url", clean).apply()
        _updateSourceUrl.value = clean
    }

    fun toggleHighContrast() {
        val next = !_highContrastEnabled.value
        _highContrastEnabled.value = next
        prefs.edit().putBoolean("high_contrast", next).apply()
    }

    private val _localEndpoints = MutableStateFlow<List<NetworkEndpointInfo>>(emptyList())
    val localEndpoints: StateFlow<List<NetworkEndpointInfo>> = _localEndpoints.asStateFlow()

    private val _availableStorageBytes = MutableStateFlow(0L)
    val availableStorageBytes: StateFlow<Long> = _availableStorageBytes.asStateFlow()

    private val _recoveredAppsReport = MutableStateFlow<RecoveredAppsReport?>(null)
    val recoveredAppsReport: StateFlow<RecoveredAppsReport?> = _recoveredAppsReport.asStateFlow()

    private val _appsReportError = MutableStateFlow<String?>(null)
    val appsReportError: StateFlow<String?> = _appsReportError.asStateFlow()

    init {
        val savedPin = prefs.getString("custom_pin", null)?.takeIf { it.length in 4..6 }
        val initialPin = savedPin ?: generatePin().also {
            prefs.edit().putString("custom_pin", it).apply()
        }
        val savedDeviceId = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() }
        val initialDeviceId = savedDeviceId ?: generateDeviceId().also {
            prefs.edit().putString("device_id", it).apply()
        }
        wifiServer.updateDeviceId(initialDeviceId)
        bluetoothManager.updateDeviceId(initialDeviceId)
        val requirePin = prefs.getBoolean("require_pin_after_accept", true)
        inviteCoordinator.requirePinAfterAccept = requirePin
        _senderState.update {
            it.copy(
                pairingPin = initialPin,
                deviceId = initialDeviceId,
                requirePinAfterAccept = requirePin
            )
        }

        refreshDiagnostics()
        viewModelScope.launch {
            val count = repository.getInstalledLauncherApps().size
            _senderState.update { it.copy(installedAppsCount = count) }
        }
    }

    fun refreshDiagnostics() {
        val status = NetworkDiagnostics.inspectRadios(getApplication())
        _radioStatus.value = status
        _localEndpoints.value = NetworkDiagnostics.findAllLocalIpv4Addresses()
        _availableStorageBytes.value = NetworkDiagnostics.getAvailableStorageBytes()
        _pairedBluetoothPeers.value = bluetoothManager.getPairedDevices()
    }

    // --- Receiver Actions ---

    fun setReceiverProtocol(protocol: TransportProtocol) {
        _receiverState.update {
            it.copy(protocol = protocol, errorMessage = null, infoMessage = null)
        }
        if (protocol == TransportProtocol.BLUETOOTH) {
            refreshDiagnostics()
        }
    }

    fun updateManualHost(value: String) {
        _receiverState.update { it.copy(manualHost = value, errorMessage = null) }
    }

    fun updateManualPort(value: String) {
        val filtered = value.filter { it.isDigit() }.take(5)
        _receiverState.update { it.copy(manualPort = filtered, errorMessage = null) }
    }

    fun updateTargetQuery(value: String) {
        _receiverState.update { it.copy(targetQuery = value, errorMessage = null) }
    }

    fun updatePin(value: String) {
        val filtered = value.filter { it.isDigit() }.take(6)
        _receiverState.update { it.copy(pin = filtered, errorMessage = null) }
    }

    fun setCategoryFilter(category: FileCategory?) {
        _receiverState.update { it.copy(categoryFilter = category) }
    }

    fun startWifiDiscovery() {
        refreshDiagnostics()
        nsdHelper.startDiscovery()
        lanScanJob?.cancel()
        _lanScannedPeers.value = emptyList()
        _lanDevices.value = emptyList()
        _isLanScanning.value = true
        lanScanJob = viewModelScope.launch {
            try {
                NetworkDiagnostics.scanAllWifiHosts(
                    port = TransferProtocolServer.DEFAULT_PORT,
                    onNexoPeerFound = { peer ->
                        _lanScannedPeers.update { current ->
                            (current.filterNot { it.host == peer.host && it.port == peer.port } + peer)
                        }
                    },
                    onLanHostFound = { lanHost ->
                        _lanDevices.update { current ->
                            val updated = current.filterNot { it.ipAddress == lanHost.ipAddress } + lanHost
                            updated.sortedWith(
                                compareByDescending<LanHostDevice> { it.isNexoLocal }
                                    .thenBy { it.ipAddress.substringAfterLast(".").toIntOrNull() ?: 999 }
                            )
                        }
                    }
                )
            } finally {
                _isLanScanning.value = false
            }
        }
    }

    fun stopWifiDiscovery() {
        lanScanJob?.cancel()
        lanScanJob = null
        _isLanScanning.value = false
        nsdHelper.stopDiscovery()
    }

    fun startBluetoothDiscovery() {
        refreshDiagnostics()
        bluetoothManager.startNearbyDiscovery(onBondChanged = ::refreshDiagnostics)
            .onSuccess {
                _receiverState.update {
                    it.copy(
                        errorMessage = null,
                        infoMessage = "Procurando celulares Bluetooth próximos..."
                    )
                }
            }
            .onFailure { err ->
                _receiverState.update {
                    it.copy(errorMessage = err.message ?: "Não foi possível iniciar a busca Bluetooth.")
                }
            }
    }

    fun stopBluetoothDiscovery() {
        bluetoothManager.stopNearbyDiscovery()
    }

    fun pairBluetoothPeer(peer: PairedBluetoothPeer) {
        bluetoothManager.pairDevice(peer.address)
            .onSuccess { started ->
                _receiverState.update {
                    it.copy(
                        errorMessage = null,
                        infoMessage = if (started) {
                            "Pedido de pareamento enviado para ${peer.name}. Confirme nos dois celulares."
                        } else {
                            "Não foi possível iniciar o pareamento com ${peer.name}."
                        }
                    )
                }
            }
            .onFailure { err ->
                _receiverState.update {
                    it.copy(errorMessage = err.message ?: "Erro ao parear ${peer.name}.")
                }
            }
    }

    fun selectWifiPeer(peer: DiscoveredWifiPeer) {
        _receiverState.update {
            it.copy(
                protocol = TransportProtocol.WIFI,
                manualHost = peer.host,
                manualPort = peer.port.toString(),
                errorMessage = null
            )
        }
        sendWifiInvite()
    }

    fun selectLanHost(host: LanHostDevice) {
        _receiverState.update {
            it.copy(
                protocol = TransportProtocol.WIFI,
                manualHost = host.ipAddress,
                manualPort = host.port.toString(),
                errorMessage = null
            )
        }
        sendWifiInvite()
    }

    fun sendInviteByIdOrAddress() {
        val raw = _receiverState.value.targetQuery.trim()
        if (raw.isEmpty()) {
            _receiverState.update {
                it.copy(errorMessage = "Digite o ID do outro celular (ex.: NL-4821), o nome ou toque direto no aparelho abaixo.")
            }
            return
        }

        val myDeviceId = _senderState.value.deviceId.trim()
        val normalizedCheck = NetworkDiagnostics.normalizeDeviceId(raw)
        if (myDeviceId.isNotBlank() && normalizedCheck.equals(myDeviceId, ignoreCase = true)) {
            _receiverState.update {
                it.copy(
                    infoMessage = null,
                    errorMessage = "Você digitou o ID DESTE próprio celular ($myDeviceId). Não precisa digitar seu ID: toque direto no outro aparelho abaixo (ex.: M52) ou use o ID mostrado no outro celular."
                )
            }
            return
        }

        val protocol = _receiverState.value.protocol
        if (protocol == TransportProtocol.WIFI) {
            if (NetworkDiagnostics.isIpv4Address(raw)) {
                val hostPart = raw.substringBefore(":").trim()
                val myIps = buildSet {
                    _radioStatus.value.localWifiIp?.let { add(it.trim()) }
                    _localEndpoints.value.forEach { add(it.ipAddress.trim()) }
                }
                if (hostPart in myIps) {
                    _receiverState.update {
                        it.copy(
                            infoMessage = null,
                            errorMessage = "Você digitou o IP DESTE próprio celular ($hostPart). Esse endereço serve para abrir no navegador (Chrome) do outro celular."
                        )
                    }
                    return
                }
                val portPart = raw.substringAfter(":", "").toIntOrNull()
                    ?: _receiverState.value.manualPort.toIntOrNull()
                    ?: TransferProtocolServer.DEFAULT_PORT
                _receiverState.update {
                    it.copy(
                        manualHost = hostPart,
                        manualPort = portPart.toString(),
                        errorMessage = null
                    )
                }
                sendWifiInvite()
                return
            }

            val normalizedId = NetworkDiagnostics.normalizeDeviceId(raw)
            val cached = discoveredWifiPeers.value.firstOrNull { peer ->
                (peer.deviceId.isNotBlank() && peer.deviceId.equals(normalizedId, ignoreCase = true)) ||
                    peer.serviceName.contains(raw, ignoreCase = true)
            }
            if (cached != null) {
                selectWifiPeer(cached)
                return
            }

            viewModelScope.launch {
                _receiverState.update {
                    it.copy(
                        isSearchingById = true,
                        errorMessage = null,
                        infoMessage = "Procurando $normalizedId no Wi-Fi..."
                    )
                }
                val found = try {
                    val scanned = NetworkDiagnostics.scanAllWifiHosts(
                        port = TransferProtocolServer.DEFAULT_PORT,
                        onNexoPeerFound = { peer ->
                            _lanScannedPeers.update { current ->
                                (current.filterNot { it.host == peer.host && it.port == peer.port } + peer)
                            }
                        },
                        onLanHostFound = { lanHost ->
                            _lanDevices.update { current ->
                                val updated = current.filterNot { it.ipAddress == lanHost.ipAddress } + lanHost
                                updated.sortedWith(
                                    compareByDescending<LanHostDevice> { it.isNexoLocal }
                                        .thenBy { it.ipAddress.substringAfterLast(".").toIntOrNull() ?: 999 }
                                )
                            }
                        }
                    )
                    scanned.firstOrNull { peer ->
                        (peer.deviceId.isNotBlank() && peer.deviceId.equals(normalizedId, ignoreCase = true)) ||
                            peer.serviceName.contains(raw, ignoreCase = true)
                    }
                } finally {
                    _receiverState.update { it.copy(isSearchingById = false) }
                }

                if (found != null) {
                    selectWifiPeer(found)
                } else {
                    _receiverState.update {
                        it.copy(
                            infoMessage = null,
                            errorMessage = "Não encontrei $normalizedId no Wi-Fi. Confira se o outro celular está na mesma rede e em Compartilhar > Iniciar Wi-Fi."
                        )
                    }
                }
            }
        } else {
            // Bluetooth lookup by Device ID (NL-XXXX), paired name (ex.: M52), or MAC address
            val normalizedId = NetworkDiagnostics.normalizeDeviceId(raw)
            val currentPeers = pairedBluetoothPeers.value
            val directMatch = currentPeers.firstOrNull { peer ->
                (peer.deviceId.isNotBlank() && peer.deviceId.equals(normalizedId, ignoreCase = true)) ||
                    peer.address.equals(raw, ignoreCase = true) ||
                    peer.name.equals(raw, ignoreCase = true) ||
                    peer.name.contains(raw, ignoreCase = true)
            }
            if (directMatch != null) {
                sendBluetoothInvite(directMatch)
                return
            }

            val phonesToProbe = currentPeers.filter { it.isPhone }.ifEmpty { currentPeers }
            if (phonesToProbe.isEmpty()) {
                _receiverState.update {
                    it.copy(errorMessage = "Nenhum celular Bluetooth pareado. Pareie os aparelhos nas configurações do Android.")
                }
                return
            }

            viewModelScope.launch {
                _receiverState.update {
                    it.copy(
                        isSearchingById = true,
                        errorMessage = null,
                        infoMessage = "Procurando $normalizedId via Bluetooth..."
                    )
                }
                try {
                    var matchedPeer: PairedBluetoothPeer? = null
                    for (peer in phonesToProbe) {
                        val pingRes = bluetoothManager.pingDevice(peer.address).getOrNull() ?: continue
                        val (remoteId, _) = pingRes
                        if (remoteId.isNotBlank()) {
                            _btDeviceIds.update { it + (peer.address to remoteId) }
                            if (remoteId.equals(normalizedId, ignoreCase = true)) {
                                matchedPeer = peer.copy(deviceId = remoteId)
                                break
                            }
                        }
                    }
                    if (matchedPeer != null) {
                        sendBluetoothInvite(matchedPeer)
                    } else {
                        _receiverState.update {
                            it.copy(
                                infoMessage = null,
                                errorMessage = "Não encontrei $normalizedId nos celulares Bluetooth pareados. Abra Compartilhar > Iniciar BT no outro aparelho."
                            )
                        }
                    }
                } finally {
                    _receiverState.update { it.copy(isSearchingById = false) }
                }
            }
        }
    }

    fun selectSavedPeer(peer: SavedPeerEntity) {
        val protocol = if (peer.protocol == TransportProtocol.BLUETOOTH.name) {
            TransportProtocol.BLUETOOTH
        } else {
            TransportProtocol.WIFI
        }
        if (protocol == TransportProtocol.BLUETOOTH) {
            _receiverState.update { it.copy(protocol = protocol, errorMessage = null) }
            sendBluetoothInvite(PairedBluetoothPeer(name = peer.label, address = peer.host))
        } else {
            _receiverState.update {
                it.copy(
                    protocol = protocol,
                    manualHost = peer.host,
                    manualPort = peer.port.toString(),
                    errorMessage = null
                )
            }
            sendWifiInvite()
        }
    }

    fun deleteSavedPeer(addressKey: String) {
        viewModelScope.launch { repository.deletePeer(addressKey) }
    }

    fun sendWifiInvite() {
        val state = _receiverState.value
        val host = state.manualHost.trim()
        val port = state.manualPort.toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
        if (host.isEmpty()) {
            _receiverState.update { it.copy(errorMessage = "Informe o IP ou selecione um aparelho descoberto na rede.") }
            return
        }

        inviteJob?.cancel()
        val requestId = UUID.randomUUID().toString().replace("-", "").take(16)
        val myDevice = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

        inviteJob = viewModelScope.launch {
            _receiverState.update {
                it.copy(
                    isAwaitingInviteApproval = true,
                    inviteCountdownSec = 60,
                    pendingInviteTarget = "$host:$port",
                    activeInviteRequestId = requestId,
                    errorMessage = null,
                    infoMessage = "Convite enviado para $host:$port. Aceite no celular secundário."
                )
            }

            val initial = wifiClient.sendInvite(host, port, requestId, myDevice)
            if (initial.isFailure) {
                _receiverState.update {
                    it.copy(
                        isAwaitingInviteApproval = false,
                        activeInviteRequestId = null,
                        pendingInviteTarget = null,
                        errorMessage = initial.exceptionOrNull()?.message
                            ?: "Não foi possível enviar o convite. Confira se o servidor Wi-Fi está ativo."
                    )
                }
                return@launch
            }

            try {
                for (secLeft in 60 downTo 1) {
                    _receiverState.update { it.copy(inviteCountdownSec = secLeft) }
                    val statusRes = wifiClient.checkInviteStatus(host, port, requestId).getOrNull()
                    when (statusRes?.status) {
                        InviteStatus.ACCEPTED -> {
                            val token = statusRes.token
                            if (statusRes.pinRequired && token.isNullOrBlank()) {
                                _receiverState.update {
                                    it.copy(
                                        isAwaitingInviteApproval = false,
                                        activeInviteRequestId = null,
                                        pendingInviteTarget = null,
                                        pinChallenge = PinChallenge(
                                            protocol = TransportProtocol.WIFI,
                                            host = host,
                                            port = port,
                                            peerAddress = "$host:$port",
                                            deviceLabel = host
                                        ),
                                        infoMessage = "Convite aceito! Digite seu PIN pessoal para desbloquear as pastas."
                                    )
                                }
                            } else {
                                onConnectionAuthorized(
                                    protocol = TransportProtocol.WIFI,
                                    host = host,
                                    port = port,
                                    peerAddress = "$host:$port",
                                    fallbackLabel = host,
                                    pin = "",
                                    token = token,
                                    successMessagePrefix = "Convite aceito!"
                                )
                            }
                            return@launch
                        }

                        InviteStatus.DECLINED -> {
                            _receiverState.update {
                                it.copy(
                                    isAwaitingInviteApproval = false,
                                    activeInviteRequestId = null,
                                    pendingInviteTarget = null,
                                    errorMessage = "Convite recusado pelo celular secundário."
                                )
                            }
                            return@launch
                        }

                        InviteStatus.CANCELLED, InviteStatus.EXPIRED -> {
                            _receiverState.update {
                                it.copy(
                                    isAwaitingInviteApproval = false,
                                    activeInviteRequestId = null,
                                    pendingInviteTarget = null,
                                    errorMessage = "O convite expirou sem resposta. Tente novamente."
                                )
                            }
                            return@launch
                        }

                        else -> Unit
                    }
                    delay(1000L)
                }

                _receiverState.update {
                    it.copy(
                        isAwaitingInviteApproval = false,
                        activeInviteRequestId = null,
                        pendingInviteTarget = null,
                        errorMessage = "Tempo esgotado aguardando aceitação."
                    )
                }
            } catch (_: CancellationException) {
                wifiClient.cancelInvite(host, port, requestId)
                _receiverState.update {
                    it.copy(
                        isAwaitingInviteApproval = false,
                        activeInviteRequestId = null,
                        pendingInviteTarget = null,
                        infoMessage = "Convite cancelado."
                    )
                }
            }
        }
    }

    fun sendBluetoothInvite(peer: PairedBluetoothPeer) {
        inviteJob?.cancel()
        val requestId = UUID.randomUUID().toString().replace("-", "").take(16)
        val myDevice = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

        inviteJob = viewModelScope.launch {
            _receiverState.update {
                it.copy(
                    isAwaitingInviteApproval = true,
                    inviteCountdownSec = 60,
                    pendingInviteTarget = peer.name,
                    activeInviteRequestId = requestId,
                    errorMessage = null,
                    infoMessage = "Convite Bluetooth enviado para ${peer.name}. Aceite no outro celular."
                )
            }
            val result = bluetoothManager.sendInviteAndAwaitDecision(peer.address, requestId, myDevice)
            result.onSuccess { res ->
                when (res.status) {
                    InviteStatus.ACCEPTED -> {
                        val token = res.token
                        if (res.pinRequired && token.isNullOrBlank()) {
                            _receiverState.update {
                                it.copy(
                                    isAwaitingInviteApproval = false,
                                    activeInviteRequestId = null,
                                    pendingInviteTarget = null,
                                    pinChallenge = PinChallenge(
                                        protocol = TransportProtocol.BLUETOOTH,
                                        host = peer.address,
                                        port = 0,
                                        peerAddress = peer.address,
                                        deviceLabel = peer.name
                                    ),
                                    infoMessage = "Convite aceito por ${peer.name}! Digite seu PIN pessoal para desbloquear."
                                )
                            }
                        } else {
                            onConnectionAuthorized(
                                protocol = TransportProtocol.BLUETOOTH,
                                host = peer.address,
                                port = 0,
                                peerAddress = peer.address,
                                fallbackLabel = peer.name,
                                pin = "",
                                token = token,
                                successMessagePrefix = "Convite Bluetooth aceito!"
                            )
                        }
                    }

                    InviteStatus.DECLINED -> _receiverState.update {
                        it.copy(
                            isAwaitingInviteApproval = false,
                            activeInviteRequestId = null,
                            pendingInviteTarget = null,
                            errorMessage = "Convite Bluetooth recusado por ${peer.name}."
                        )
                    }

                    else -> _receiverState.update {
                        it.copy(
                            isAwaitingInviteApproval = false,
                            activeInviteRequestId = null,
                            pendingInviteTarget = null,
                            errorMessage = "Convite Bluetooth expirou ou foi cancelado."
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                _receiverState.update {
                    it.copy(
                        isAwaitingInviteApproval = false,
                        activeInviteRequestId = null,
                        pendingInviteTarget = null,
                        errorMessage = err.message ?: "Não foi possível enviar convite Bluetooth."
                    )
                }
            }
        }
    }

    fun cancelOutgoingInvite() {
        inviteJob?.cancel()
        inviteJob = null
        _receiverState.update {
            it.copy(
                isAwaitingInviteApproval = false,
                activeInviteRequestId = null,
                pendingInviteTarget = null
            )
        }
    }

    fun respondToIncomingInvite(requestId: String, accept: Boolean) {
        val updated = inviteCoordinator.respondToInvite(requestId, accept)
        if (updated != null) {
            appendServerEvent(
                if (accept) "Convite aceito para ${updated.requesterName}."
                else "Convite recusado para ${updated.requesterName}."
            )
        }
    }

    fun confirmPinChallenge(enteredPin: String) {
        val challenge = _receiverState.value.pinChallenge ?: return
        val cleanPin = enteredPin.filter { it.isDigit() }.trim()
        if (cleanPin.length < 4) {
            _receiverState.update {
                it.copy(pinChallenge = challenge.copy(errorMessage = "Digite de 4 a 6 dígitos."))
            }
            return
        }
        viewModelScope.launch {
            _receiverState.update {
                it.copy(pinChallenge = challenge.copy(isVerifying = true, errorMessage = null))
            }
            var verifyRes = if (challenge.protocol == TransportProtocol.WIFI) {
                wifiClient.browseRemote(challenge.host, challenge.port, pin = cleanPin, token = null, folderId = "", documentId = "")
            } else {
                bluetoothManager.browseRemote(challenge.peerAddress, cleanPin, folderId = "", documentId = "")
            }
            // Retry once on transient Bluetooth socket teardown right after invite accept.
            if (verifyRes.isFailure && challenge.protocol == TransportProtocol.BLUETOOTH) {
                val rawErr = verifyRes.exceptionOrNull()?.message.orEmpty()
                val isAuthError = rawErr.contains("negado", ignoreCase = true) ||
                    rawErr.contains("inválido", ignoreCase = true) ||
                    rawErr.contains("403")
                if (!isAuthError) {
                    delay(550L)
                    verifyRes = bluetoothManager.browseRemote(challenge.peerAddress, cleanPin, folderId = "", documentId = "")
                }
            }
            if (verifyRes.isSuccess) {
                val prefetched = verifyRes.getOrThrow()
                _receiverState.update { it.copy(pin = cleanPin, pinChallenge = null) }
                onConnectionAuthorized(
                    protocol = challenge.protocol,
                    host = challenge.host,
                    port = challenge.port,
                    peerAddress = challenge.peerAddress,
                    fallbackLabel = challenge.deviceLabel,
                    pin = cleanPin,
                    token = null,
                    successMessagePrefix = "PIN confirmado!",
                    prefetchedBrowseResult = prefetched
                )
            } else {
                val msg = verifyRes.exceptionOrNull()?.message.orEmpty()
                val friendly = if (msg.contains("negado", ignoreCase = true) ||
                    msg.contains("inválido", ignoreCase = true) ||
                    msg.contains("403")
                ) {
                    "PIN incorreto. Confira o PIN no outro celular."
                } else {
                    msg.ifBlank { "Não foi possível validar o PIN. Tente novamente." }
                }
                _receiverState.update {
                    it.copy(pinChallenge = challenge.copy(isVerifying = false, errorMessage = friendly))
                }
            }
        }
    }

    fun dismissPinChallenge() {
        _receiverState.update { it.copy(pinChallenge = null) }
    }

    fun revokeAuthorizedSession(token: String) {
        inviteCoordinator.revokeSession(token)
        appendServerEvent("Acesso de dispositivo autorizado revogado.")
    }

    private suspend fun onConnectionAuthorized(
        protocol: TransportProtocol,
        host: String,
        port: Int,
        peerAddress: String,
        fallbackLabel: String,
        pin: String,
        token: String?,
        successMessagePrefix: String,
        prefetchedBrowseResult: RemoteBrowseResult? = null
    ) {
        val browseRes = if (prefetchedBrowseResult != null) {
            Result.success(prefetchedBrowseResult)
        } else if (protocol == TransportProtocol.WIFI) {
            wifiClient.browseRemote(host, port, pin = pin, token = token, folderId = "", documentId = "")
        } else {
            // Give Android Bluetooth RFCOMM stack time to close the invite socket before opening BROWSE.
            delay(450L)
            val first = bluetoothManager.browseRemote(peerAddress, token ?: pin, folderId = "", documentId = "")
            if (first.isSuccess) {
                first
            } else {
                delay(700L)
                bluetoothManager.browseRemote(peerAddress, token ?: pin, folderId = "", documentId = "")
            }
        }

        if (browseRes.isSuccess) {
            val res = browseRes.getOrThrow()
            val label = res.deviceName.ifBlank { fallbackLabel }
            repository.savePeer(
                addressKey = peerAddress,
                label = label,
                protocol = protocol,
                host = host,
                port = port
            )
            val rootManifest = RemoteManifest(
                deviceName = label,
                deviceModel = "",
                androidVersion = res.androidVersion,
                items = res.entries.filterNot { it.isDirectory }.map { it.toRemoteFileItem() }
            )
            val folderCount = res.entries.count { it.isDirectory }
            val summary = if (folderCount > 0) {
                "$successMessagePrefix $folderCount pasta(s) aberta(s) automaticamente em $label."
            } else {
                "$successMessagePrefix Conectado a $label."
            }
            _receiverState.update {
                it.copy(
                    isConnecting = false,
                    isAwaitingInviteApproval = false,
                    activeInviteRequestId = null,
                    pendingInviteTarget = null,
                    sessionToken = token,
                    connectedPeerLabel = label,
                    connectedAddress = peerAddress,
                    connectedProtocol = protocol,
                    remoteManifest = rootManifest,
                    browseBreadcrumbs = listOf(FolderBreadcrumb("Início", "", "")),
                    browseEntries = res.entries,
                    isBrowsingFolders = false,
                    selectedFileIds = emptySet(),
                    selectedFileItems = emptyMap(),
                    infoMessage = summary
                )
            }
            return
        }

        // Backward compatibility fallback for older peers that only implement LIST / /api/manifest
        val manifestRes = if (protocol == TransportProtocol.WIFI) {
            wifiClient.fetchManifest(host, port, pin = pin, token = token)
        } else {
            delay(400L)
            bluetoothManager.fetchManifest(peerAddress, token ?: pin)
        }
        manifestRes.onSuccess { manifest ->
            val label = manifest.deviceName.ifBlank { fallbackLabel }
            repository.savePeer(
                addressKey = peerAddress,
                label = label,
                protocol = protocol,
                host = host,
                port = port
            )
            val legacyEntries = manifest.items.map { item ->
                RemoteBrowseEntry(
                    id = item.id,
                    name = item.displayName,
                    isDirectory = false,
                    mimeType = item.mimeType,
                    sizeBytes = item.sizeBytes,
                    category = item.category,
                    sha256 = item.sha256
                )
            }
            _receiverState.update {
                it.copy(
                    isConnecting = false,
                    isAwaitingInviteApproval = false,
                    activeInviteRequestId = null,
                    pendingInviteTarget = null,
                    sessionToken = token,
                    connectedPeerLabel = label,
                    connectedAddress = peerAddress,
                    connectedProtocol = protocol,
                    remoteManifest = manifest,
                    browseBreadcrumbs = listOf(FolderBreadcrumb("Início", "", "")),
                    browseEntries = legacyEntries,
                    isBrowsingFolders = false,
                    selectedFileIds = emptySet(),
                    selectedFileItems = emptyMap(),
                    infoMessage = "$successMessagePrefix Conectado a $label."
                )
            }
        }.onFailure { err ->
            _receiverState.update {
                it.copy(
                    isConnecting = false,
                    isAwaitingInviteApproval = false,
                    activeInviteRequestId = null,
                    pendingInviteTarget = null,
                    errorMessage = err.message ?: "Falha ao abrir pastas do outro celular."
                )
            }
        }
    }

    fun openRemoteFolder(entry: RemoteBrowseEntry) {
        if (!entry.isDirectory) return
        val state = _receiverState.value
        val protocol = state.connectedProtocol ?: return
        val address = state.connectedAddress ?: return
        val targetCrumb = FolderBreadcrumb(
            title = entry.name,
            folderId = entry.folderId,
            documentId = entry.documentId
        )
        loadBrowseLocation(
            protocol = protocol,
            address = address,
            pin = state.pin.trim(),
            token = state.sessionToken,
            folderId = targetCrumb.folderId,
            documentId = targetCrumb.documentId,
            nextBreadcrumbs = state.browseBreadcrumbs + targetCrumb
        )
    }

    fun navigateBrowseUp() {
        val state = _receiverState.value
        if (state.browseBreadcrumbs.size <= 1) return
        navigateBrowseToBreadcrumb(state.browseBreadcrumbs.lastIndex - 1)
    }

    fun navigateBrowseToBreadcrumb(index: Int) {
        val state = _receiverState.value
        val protocol = state.connectedProtocol ?: return
        val address = state.connectedAddress ?: return
        if (index !in state.browseBreadcrumbs.indices) return
        val nextCrumbs = state.browseBreadcrumbs.take(index + 1)
        val target = nextCrumbs.last()
        loadBrowseLocation(
            protocol = protocol,
            address = address,
            pin = state.pin.trim(),
            token = state.sessionToken,
            folderId = target.folderId,
            documentId = target.documentId,
            nextBreadcrumbs = nextCrumbs
        )
    }

    private fun loadBrowseLocation(
        protocol: TransportProtocol,
        address: String,
        pin: String,
        token: String?,
        folderId: String,
        documentId: String,
        nextBreadcrumbs: List<FolderBreadcrumb>
    ) {
        viewModelScope.launch {
            _receiverState.update { it.copy(isBrowsingFolders = true, errorMessage = null) }
            val result = if (protocol == TransportProtocol.WIFI) {
                val host = address.substringBefore(":")
                val port = address.substringAfter(":", TransferProtocolServer.DEFAULT_PORT.toString())
                    .toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
                wifiClient.browseRemote(host, port, pin = pin, token = token, folderId = folderId, documentId = documentId)
            } else {
                bluetoothManager.browseRemote(address, token ?: pin, folderId = folderId, documentId = documentId)
            }
            result.onSuccess { res ->
                val files = res.entries.filterNot { it.isDirectory }.map { it.toRemoteFileItem() }
                _receiverState.update {
                    it.copy(
                        isConnecting = false,
                        isBrowsingFolders = false,
                        browseBreadcrumbs = nextBreadcrumbs,
                        browseEntries = res.entries,
                        remoteManifest = it.remoteManifest?.copy(items = files) ?: RemoteManifest(
                            deviceName = res.deviceName,
                            deviceModel = "",
                            androidVersion = res.androidVersion,
                            items = files
                        )
                    )
                }
            }.onFailure { err ->
                _receiverState.update {
                    it.copy(
                        isConnecting = false,
                        isBrowsingFolders = false,
                        errorMessage = err.message ?: "Não foi possível abrir esta pasta."
                    )
                }
            }
        }
    }

    fun connectWifi() {
        val state = _receiverState.value
        val host = state.manualHost.trim()
        val port = state.manualPort.toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
        val pin = state.pin.trim()

        if (host.isEmpty()) {
            _receiverState.update { it.copy(errorMessage = "Informe o endereço IP do celular secundário.") }
            return
        }
        if (pin.length < 4) {
            _receiverState.update { it.copy(errorMessage = "Informe o PIN de 4 dígitos exibido no celular secundário.") }
            return
        }

        viewModelScope.launch {
            _receiverState.update { it.copy(isConnecting = true, errorMessage = null, infoMessage = null) }
            onConnectionAuthorized(
                protocol = TransportProtocol.WIFI,
                host = host,
                port = port,
                peerAddress = "$host:$port",
                fallbackLabel = host,
                pin = pin,
                token = null,
                successMessagePrefix = "Conectado via Wi-Fi!"
            )
        }
    }

    fun connectBluetooth(peer: PairedBluetoothPeer) {
        val pin = _receiverState.value.pin.trim()
        if (pin.length < 4) {
            _receiverState.update { it.copy(errorMessage = "Digite o PIN de 4 dígitos antes de conectar ao Bluetooth.") }
            return
        }
        viewModelScope.launch {
            _receiverState.update { it.copy(isConnecting = true, errorMessage = null, infoMessage = null) }
            onConnectionAuthorized(
                protocol = TransportProtocol.BLUETOOTH,
                host = peer.address,
                port = 0,
                peerAddress = peer.address,
                fallbackLabel = peer.name,
                pin = pin,
                token = null,
                successMessagePrefix = "Conectado via Bluetooth!"
            )
        }
    }

    fun refreshRemoteManifest() {
        val state = _receiverState.value
        val protocol = state.connectedProtocol ?: return
        val address = state.connectedAddress ?: return
        val crumbs = state.browseBreadcrumbs.ifEmpty { listOf(FolderBreadcrumb("Início", "", "")) }
        val current = crumbs.last()
        loadBrowseLocation(
            protocol = protocol,
            address = address,
            pin = state.pin.trim(),
            token = state.sessionToken,
            folderId = current.folderId,
            documentId = current.documentId,
            nextBreadcrumbs = crumbs
        )
    }

    fun disconnectPeer() {
        downloadJob?.cancel()
        downloadJob = null
        _receiverState.update {
            it.copy(
                sessionToken = null,
                connectedPeerLabel = null,
                connectedAddress = null,
                connectedProtocol = null,
                remoteManifest = null,
                browseBreadcrumbs = emptyList(),
                browseEntries = emptyList(),
                isBrowsingFolders = false,
                selectedFileIds = emptySet(),
                selectedFileItems = emptyMap(),
                errorMessage = null,
                infoMessage = null
            )
        }
    }

    fun toggleBrowseEntrySelection(entry: RemoteBrowseEntry) {
        if (entry.isDirectory) return
        _receiverState.update { state ->
            val nextIds = state.selectedFileIds.toMutableSet()
            val nextMap = state.selectedFileItems.toMutableMap()
            if (entry.id in nextIds) {
                nextIds.remove(entry.id)
                nextMap.remove(entry.id)
            } else {
                nextIds.add(entry.id)
                nextMap[entry.id] = entry.toRemoteFileItem()
            }
            state.copy(selectedFileIds = nextIds, selectedFileItems = nextMap)
        }
    }

    fun toggleFileSelection(fileId: String) {
        val entry = _receiverState.value.browseEntries.firstOrNull { it.id == fileId && !it.isDirectory }
        if (entry != null) {
            toggleBrowseEntrySelection(entry)
            return
        }
        _receiverState.update { state ->
            val item = state.remoteManifest?.items?.firstOrNull { it.id == fileId }
            val nextIds = state.selectedFileIds.toMutableSet()
            val nextMap = state.selectedFileItems.toMutableMap()
            if (fileId in nextIds) {
                nextIds.remove(fileId)
                nextMap.remove(fileId)
            } else {
                nextIds.add(fileId)
                if (item != null) nextMap[fileId] = item
            }
            state.copy(selectedFileIds = nextIds, selectedFileItems = nextMap)
        }
    }

    fun selectAllVisibleFiles() {
        val state = _receiverState.value
        val visibleFiles = state.browseEntries.filter {
            !it.isDirectory && (state.categoryFilter == null || it.category == state.categoryFilter)
        }
        val visibleIds = visibleFiles.map { it.id }.toSet()
        _receiverState.update {
            val nextIds = it.selectedFileIds.toMutableSet()
            val nextMap = it.selectedFileItems.toMutableMap()
            if (nextIds.containsAll(visibleIds) && visibleIds.isNotEmpty()) {
                nextIds.removeAll(visibleIds)
                visibleIds.forEach { id -> nextMap.remove(id) }
            } else {
                visibleFiles.forEach { entry ->
                    nextIds.add(entry.id)
                    nextMap[entry.id] = entry.toRemoteFileItem()
                }
            }
            it.copy(selectedFileIds = nextIds, selectedFileItems = nextMap)
        }
    }

    fun downloadSelectedFiles() {
        val state = _receiverState.value
        val protocol = state.connectedProtocol ?: return
        val address = state.connectedAddress ?: return
        val peerName = state.connectedPeerLabel ?: "Dispositivo remoto"
        val pin = state.pin.trim()

        val targets = if (state.selectedFileItems.isNotEmpty()) {
            state.selectedFileIds.mapNotNull { state.selectedFileItems[it] }
        } else {
            state.remoteManifest?.items?.filter { it.id in state.selectedFileIds }.orEmpty()
        }
        if (targets.isEmpty()) {
            _receiverState.update { it.copy(errorMessage = "Selecione ao menos um arquivo para recuperar.") }
            return
        }

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            val initialQueue = targets.map { item ->
                ActiveTransfer(
                    fileId = item.id,
                    fileName = item.displayName,
                    category = item.category,
                    protocol = protocol,
                    bytesTransferred = 0L,
                    totalBytes = item.sizeBytes,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.QUEUED
                )
            }
            _receiverState.update {
                it.copy(activeTransfers = initialQueue, errorMessage = null, infoMessage = null)
            }

            var successCount = 0
            try {
                for (item in targets) {
                    updateTransfer(item.id) { it.copy(status = TransferStatus.IN_PROGRESS) }
                    val result = if (protocol == TransportProtocol.WIFI) {
                        val host = address.substringBefore(":")
                        val port = address.substringAfter(":", TransferProtocolServer.DEFAULT_PORT.toString())
                            .toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
                        wifiClient.downloadFile(
                            host = host,
                            port = port,
                            pin = pin,
                            token = state.sessionToken,
                            item = item
                        ) { read, total, speed ->
                            updateTransfer(item.id) {
                                it.copy(
                                    bytesTransferred = read,
                                    totalBytes = if (total > 0L) total else it.totalBytes,
                                    speedBytesPerSec = speed,
                                    status = TransferStatus.IN_PROGRESS
                                )
                            }
                        }
                    } else {
                        bluetoothManager.downloadFile(
                            deviceAddress = address,
                            credential = state.sessionToken ?: pin,
                            item = item
                        ) { read, total, speed ->
                            updateTransfer(item.id) {
                                it.copy(
                                    bytesTransferred = read,
                                    totalBytes = if (total > 0L) total else it.totalBytes,
                                    speedBytesPerSec = speed,
                                    status = TransferStatus.IN_PROGRESS
                                )
                            }
                        }
                    }

                    result.onSuccess { (saveResult, hashVerified) ->
                        successCount++
                        updateTransfer(item.id) {
                            it.copy(
                                bytesTransferred = saveResult.bytesWritten,
                                totalBytes = maxOf(it.totalBytes, saveResult.bytesWritten),
                                status = TransferStatus.COMPLETED
                            )
                        }
                        repository.logTransfer(
                            TransferRecord(
                                fileName = item.displayName,
                                category = item.category.name,
                                protocol = protocol.name,
                                direction = "RECEIVED",
                                sizeBytes = saveResult.bytesWritten,
                                status = TransferStatus.COMPLETED.name,
                                peerName = peerName,
                                savedUri = saveResult.savedUri,
                                sha256Verified = hashVerified
                            )
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        updateTransfer(item.id) {
                            it.copy(
                                status = TransferStatus.FAILED,
                                errorMessage = err.message ?: "Erro na transferência"
                            )
                        }
                        repository.logTransfer(
                            TransferRecord(
                                fileName = item.displayName,
                                category = item.category.name,
                                protocol = protocol.name,
                                direction = "RECEIVED",
                                sizeBytes = item.sizeBytes,
                                status = TransferStatus.FAILED.name,
                                peerName = peerName,
                                errorMessage = err.message.orEmpty()
                            )
                        )
                    }
                }
                _availableStorageBytes.value = NetworkDiagnostics.getAvailableStorageBytes()
                _receiverState.update {
                    it.copy(
                        selectedFileIds = emptySet(),
                        selectedFileItems = emptyMap(),
                        infoMessage = "$successCount de ${targets.size} arquivo(s) salvo(s) em Fotos/Vídeos/Downloads > NexoLocal."
                    )
                }
            } catch (_: CancellationException) {
                _receiverState.update { state ->
                    state.copy(
                        activeTransfers = state.activeTransfers.map { t ->
                            if (t.status == TransferStatus.IN_PROGRESS || t.status == TransferStatus.QUEUED) {
                                t.copy(status = TransferStatus.CANCELLED, errorMessage = "Cancelado pelo usuário")
                            } else t
                        },
                        infoMessage = "Transferência cancelada ($successCount concluído(s))."
                    )
                }
            }
        }
    }

    fun downloadAllAsZip() {
        downloadZipArchive(useSelectedOnly = false)
    }

    fun downloadSelectedAsZip() {
        downloadZipArchive(useSelectedOnly = true)
    }

    private fun downloadZipArchive(useSelectedOnly: Boolean) {
        val state = _receiverState.value
        val manifest = state.remoteManifest ?: return
        if (state.connectedProtocol != TransportProtocol.WIFI) return
        val address = state.connectedAddress ?: return
        val targetItems = if (useSelectedOnly) {
            manifest.items.filter { it.id in state.selectedFileIds }
        } else {
            manifest.items
        }
        if (targetItems.isEmpty()) return

        val selectedIds = if (useSelectedOnly) targetItems.map { it.id }.toSet() else emptySet()
        val host = address.substringBefore(":")
        val port = address.substringAfter(":", TransferProtocolServer.DEFAULT_PORT.toString())
            .toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
        val peerName = state.connectedPeerLabel ?: "Dispositivo remoto"
        val estimatedTotal = targetItems.sumOf { it.sizeBytes }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
        val prefix = if (useSelectedOnly) "NexoLocal_selecao_" else "NexoLocal_"
        val zipName = "$prefix$stamp.zip"
        val zipId = "zip_${stamp}_${if (useSelectedOnly) "sel" else "all"}"

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _receiverState.update {
                it.copy(
                    activeTransfers = listOf(
                        ActiveTransfer(
                            fileId = zipId,
                            fileName = zipName,
                            category = FileCategory.DOCUMENT,
                            protocol = TransportProtocol.WIFI,
                            bytesTransferred = 0L,
                            totalBytes = estimatedTotal,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.IN_PROGRESS
                        )
                    ),
                    errorMessage = null,
                    infoMessage = null
                )
            }
            val result = wifiClient.downloadArchiveZip(
                host = host,
                port = port,
                pin = state.pin.trim(),
                token = state.sessionToken,
                selectedIds = selectedIds,
                archiveName = zipName,
                estimatedTotalBytes = estimatedTotal,
                onProgress = { read, total, speed ->
                    updateTransfer(zipId) {
                        it.copy(
                            bytesTransferred = read,
                            totalBytes = maxOf(total, read),
                            speedBytesPerSec = speed,
                            status = TransferStatus.IN_PROGRESS
                        )
                    }
                }
            )
            result.onSuccess { saved ->
                updateTransfer(zipId) {
                    it.copy(
                        bytesTransferred = saved.bytesWritten,
                        totalBytes = maxOf(it.totalBytes, saved.bytesWritten),
                        status = TransferStatus.COMPLETED
                    )
                }
                repository.logTransfer(
                    TransferRecord(
                        fileName = zipName,
                        category = FileCategory.DOCUMENT.name,
                        protocol = TransportProtocol.WIFI.name,
                        direction = "RECEIVED",
                        sizeBytes = saved.bytesWritten,
                        status = TransferStatus.COMPLETED.name,
                        peerName = peerName,
                        savedUri = saved.savedUri,
                        sha256Verified = false
                    )
                )
                _availableStorageBytes.value = NetworkDiagnostics.getAvailableStorageBytes()
                _receiverState.update {
                    it.copy(
                        selectedFileIds = if (useSelectedOnly) emptySet() else it.selectedFileIds,
                        infoMessage = "Pacote ZIP (${targetItems.size} item(ns)) salvo em Downloads > NexoLocal."
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) {
                    updateTransfer(zipId) {
                        it.copy(status = TransferStatus.CANCELLED, errorMessage = "Cancelado pelo usuário")
                    }
                    return@onFailure
                }
                updateTransfer(zipId) {
                    it.copy(status = TransferStatus.FAILED, errorMessage = err.message ?: "Erro ao baixar ZIP")
                }
            }
        }
    }

    fun cancelActiveDownloads() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun retryFailedDownloads() {
        val failedIds = _receiverState.value.activeTransfers
            .filter { it.status == TransferStatus.FAILED || it.status == TransferStatus.CANCELLED }
            .map { it.fileId }
            .toSet()
        if (failedIds.isEmpty()) return
        _receiverState.update { it.copy(selectedFileIds = failedIds) }
        downloadSelectedFiles()
    }

    private fun updateTransfer(fileId: String, transform: (ActiveTransfer) -> ActiveTransfer) {
        _receiverState.update { state ->
            state.copy(
                activeTransfers = state.activeTransfers.map { item ->
                    if (item.fileId == fileId) transform(item) else item
                }
            )
        }
    }

    fun clearCompletedTransfers() {
        _receiverState.update { state ->
            state.copy(
                activeTransfers = state.activeTransfers.filter {
                    it.status == TransferStatus.IN_PROGRESS || it.status == TransferStatus.QUEUED
                }
            )
        }
    }

    // --- Sender Actions ---

    fun addAuthorizedFolder(uri: Uri) {
        folderStore.addFolder(uri)
            .onSuccess { folder ->
                appendServerEvent("Pasta autorizada permanentemente: ${folder.displayName}")
                _senderState.update {
                    it.copy(
                        errorMessage = null,
                        infoMessage = "Pasta \"${folder.displayName}\" autorizada! Ao aceitar um convite, o celular principal já abre ela automaticamente."
                    )
                }
            }
            .onFailure { err ->
                _senderState.update {
                    it.copy(errorMessage = err.message ?: "Não foi possível autorizar essa pasta.")
                }
            }
    }

    fun removeAuthorizedFolder(folderId: String) {
        folderStore.removeFolder(folderId)
        appendServerEvent("Pasta removida das autorizadas.")
    }

    fun addSharedUris(uris: List<Uri>, forcedCategory: FileCategory? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _senderState.update { it.copy(isPreparingFiles = true, errorMessage = null) }
            val resolved = repository.resolveLocalSharedFiles(uris, forcedCategory)
            _senderState.update { state ->
                val existingUris = state.sharedFiles.mapNotNull { it.uri }.toSet()
                val uniqueNew = resolved.filter { it.uri == null || it.uri !in existingUris }
                val merged = state.sharedFiles + uniqueNew
                wifiServer.updateSharedFiles(merged)
                bluetoothManager.updateSharedFiles(merged)
                state.copy(
                    sharedFiles = merged,
                    isPreparingFiles = false,
                    infoMessage = "${uniqueNew.size} item(ns) adicionado(s) ao compartilhamento."
                )
            }
        }
    }

    fun addInstalledAppsManifest() {
        viewModelScope.launch {
            _senderState.update { it.copy(isPreparingFiles = true, errorMessage = null) }
            val manifestFile = repository.buildAppsManifestFile()
            _senderState.update { state ->
                val filtered = state.sharedFiles.filterNot { it.category == FileCategory.APP_LIST }
                val merged = filtered + manifestFile
                wifiServer.updateSharedFiles(merged)
                bluetoothManager.updateSharedFiles(merged)
                state.copy(
                    sharedFiles = merged,
                    isPreparingFiles = false,
                    infoMessage = "Lista de aplicativos gerada e pronta para envio."
                )
            }
        }
    }

    fun removeSharedFile(id: String) {
        _senderState.update { state ->
            val updated = state.sharedFiles.filterNot { it.id == id }
            wifiServer.updateSharedFiles(updated)
            bluetoothManager.updateSharedFiles(updated)
            state.copy(sharedFiles = updated)
        }
    }

    fun clearSharedFiles() {
        wifiServer.updateSharedFiles(emptyList())
        bluetoothManager.updateSharedFiles(emptyList())
        _senderState.update { it.copy(sharedFiles = emptyList(), infoMessage = "Lista limpa.") }
    }

    fun updateCustomPin(newPin: String) {
        val clean = newPin.filter { it.isDigit() }.take(6)
        if (clean.length !in 4..6) return
        prefs.edit().putString("custom_pin", clean).apply()
        wifiServer.updatePin(clean)
        bluetoothManager.updatePin(clean)
        _senderState.update {
            it.copy(
                pairingPin = clean,
                errorMessage = null,
                infoMessage = "Seu PIN pessoal foi salvo e já está ativo."
            )
        }
    }

    fun toggleRequirePinAfterAccept(enabled: Boolean) {
        prefs.edit().putBoolean("require_pin_after_accept", enabled).apply()
        inviteCoordinator.requirePinAfterAccept = enabled
        _senderState.update { it.copy(requirePinAfterAccept = enabled) }
    }

    fun startBothServers() {
        startWifiServer()
        if (NetworkDiagnostics.hasBluetoothConnectPermission(getApplication())) {
            startBluetoothServer()
        }
    }

    fun regeneratePin() {
        val newPin = generatePin()
        prefs.edit().putString("custom_pin", newPin).apply()
        wifiServer.updatePin(newPin)
        bluetoothManager.updatePin(newPin)
        _senderState.update { it.copy(pairingPin = newPin, infoMessage = "Novo PIN gerado e salvo: $newPin") }
    }

    fun startWifiServer() {
        refreshDiagnostics()
        val pin = _senderState.value.pairingPin
        wifiServer.updateSharedFiles(_senderState.value.sharedFiles)
        val result = wifiServer.start(pin)
        result.onSuccess { port ->
            nsdHelper.registerService(Build.MODEL, port) { ok, detail ->
                if (ok) appendServerEvent("Anunciado na rede Wi-Fi como $detail")
                else if (detail != null) appendServerEvent("Aviso NSD: $detail")
            }
            _senderState.update {
                it.copy(
                    isWifiServerRunning = true,
                    serverPort = port,
                    errorMessage = null,
                    infoMessage = "Servidor Wi-Fi ativo. Informe o IP, porta $port e PIN $pin no outro celular."
                )
            }
        }.onFailure { err ->
            _senderState.update {
                it.copy(isWifiServerRunning = false, errorMessage = err.message)
            }
        }
    }

    fun stopWifiServer() {
        nsdHelper.unregisterService()
        wifiServer.stop()
        _senderState.update { it.copy(isWifiServerRunning = false) }
        appendServerEvent("Servidor Wi-Fi encerrado.")
    }

    fun startBluetoothServer() {
        refreshDiagnostics()
        val pin = _senderState.value.pairingPin
        bluetoothManager.updateSharedFiles(_senderState.value.sharedFiles)
        val result = bluetoothManager.startServer(pin)
        result.onSuccess {
            _senderState.update {
                it.copy(
                    isBluetoothServerRunning = true,
                    errorMessage = null,
                    infoMessage = "Servidor Bluetooth RFCOMM ativo. Use o PIN $pin no celular principal."
                )
            }
        }.onFailure { err ->
            _senderState.update {
                it.copy(isBluetoothServerRunning = false, errorMessage = err.message)
            }
        }
    }

    fun stopBluetoothServer() {
        bluetoothManager.stopServer()
        _senderState.update { it.copy(isBluetoothServerRunning = false) }
        appendServerEvent("Servidor Bluetooth encerrado.")
    }

    private fun appendServerEvent(message: String) {
        _senderState.update { state ->
            state.copy(serverEvents = (listOf(message) + state.serverEvents).take(8))
        }
    }

    fun toggleKeepScreenOn(enabled: Boolean) {
        _senderState.update { it.copy(keepScreenOn = enabled) }
    }

    fun openAppsReportFromUri(uriString: String) {
        viewModelScope.launch {
            _appsReportError.value = null
            repository.readAppListFromUri(uriString)
                .onSuccess { report -> _recoveredAppsReport.value = report }
                .onFailure { err ->
                    _appsReportError.value = err.message ?: "Não foi possível ler a lista de aplicativos."
                }
        }
    }

    fun closeAppsReport() {
        _recoveredAppsReport.value = null
        _appsReportError.value = null
    }

    // --- Guide & Diagnostic Actions ---

    fun updateTriage(transform: (GuideTriageState) -> GuideTriageState) {
        _triageState.update(transform)
    }

    fun resetTriage() {
        _triageState.value = GuideTriageState()
    }

    fun runPortProbe(host: String, portText: String) {
        val port = portText.toIntOrNull() ?: TransferProtocolServer.DEFAULT_PORT
        viewModelScope.launch {
            _isProbing.value = true
            _probeResult.value = NetworkDiagnostics.probeTcpEndpoint(host, port)
            _isProbing.value = false
        }
    }

    // --- History Actions ---

    fun deleteHistoryRecord(id: Long) {
        viewModelScope.launch { repository.deleteTransfer(id) }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun dismissMessages() {
        _receiverState.update { it.copy(errorMessage = null, infoMessage = null) }
        _senderState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        downloadJob?.cancel()
        inviteJob?.cancel()
        lanScanJob?.cancel()
        inviteCoordinator.clearAll()
        nsdHelper.stopDiscovery()
        nsdHelper.unregisterService()
        wifiServer.stop()
        bluetoothManager.stopNearbyDiscovery()
        bluetoothManager.stopServer()
    }
}
