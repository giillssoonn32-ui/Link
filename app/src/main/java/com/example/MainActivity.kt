package com.example

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.RecoveryViewModel
import com.example.ui.components.AppUpdatesDialog
import com.example.ui.components.IncomingInviteDialog
import com.example.ui.components.PinVerificationDialog
import com.example.ui.components.RecoveredAppsDialog
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ReceiveScreen
import com.example.ui.screens.SendScreen
import com.example.ui.theme.NexoLocalTheme

enum class AppDestination(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    RECEIVE(R.string.nav_receive, Icons.Filled.Download, Icons.Outlined.Download, "nav_receive"),
    SEND(R.string.nav_send, Icons.Filled.Upload, Icons.Outlined.Upload, "nav_send"),
    GUIDE(R.string.nav_guide, Icons.Filled.Build, Icons.Outlined.Build, "nav_guide"),
    HISTORY(R.string.nav_history, Icons.Filled.History, Icons.Outlined.History, "nav_history")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: RecoveryViewModel = viewModel()
            val highContrast by vm.highContrastEnabled.collectAsStateWithLifecycle()
            NexoLocalTheme(highContrast = highContrast) {
                NexoLocalApp(vm = vm, highContrastEnabled = highContrast)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexoLocalApp(
    vm: RecoveryViewModel = viewModel(),
    highContrastEnabled: Boolean = false
) {
    var currentTab by rememberSaveable { mutableStateOf(AppDestination.HOME) }

    val radioStatus by vm.radioStatus.collectAsStateWithLifecycle()
    val localEndpoints by vm.localEndpoints.collectAsStateWithLifecycle()
    val availableStorageBytes by vm.availableStorageBytes.collectAsStateWithLifecycle()
    val discoveredWifiPeers by vm.discoveredWifiPeers.collectAsStateWithLifecycle()
    val lanDevices by vm.lanDevices.collectAsStateWithLifecycle()
    val isDiscoveringWifi by vm.isDiscoveringWifi.collectAsStateWithLifecycle()
    val pairedBtPeers by vm.pairedBluetoothPeers.collectAsStateWithLifecycle()
    val nearbyBtPeers by vm.nearbyBluetoothPeers.collectAsStateWithLifecycle()
    val isDiscoveringBt by vm.isDiscoveringBluetooth.collectAsStateWithLifecycle()
    val savedPeers by vm.savedPeers.collectAsStateWithLifecycle()
    val receiverState by vm.receiverState.collectAsStateWithLifecycle()
    val senderState by vm.senderState.collectAsStateWithLifecycle()
    val triageState by vm.triageState.collectAsStateWithLifecycle()
    val probeResult by vm.probeResult.collectAsStateWithLifecycle()
    val isProbing by vm.isProbing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val history by vm.transferHistory.collectAsStateWithLifecycle()
    val recoveredAppsReport by vm.recoveredAppsReport.collectAsStateWithLifecycle()
    val appsReportError by vm.appsReportError.collectAsStateWithLifecycle()
    val pendingInvites by vm.pendingInvites.collectAsStateWithLifecycle()
    val authorizedSessions by vm.authorizedSessions.collectAsStateWithLifecycle()
    val authorizedFolders by vm.authorizedFolders.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val updateSourceUrl by vm.updateSourceUrl.collectAsStateWithLifecycle()
    var showUpdatesDialog by rememberSaveable { mutableStateOf(false) }

    val topInvite = pendingInvites.firstOrNull()
    LaunchedEffect(topInvite?.requestId) {
        if (topInvite != null) {
            vibrateBriefly(context)
        }
    }

    LaunchedEffect(receiverState.remoteManifest != null) {
        if (receiverState.remoteManifest != null) {
            currentTab = AppDestination.RECEIVE
        }
    }

    if (currentTab != AppDestination.HOME) {
        BackHandler { currentTab = AppDestination.HOME }
    }

    if (topInvite != null) {
        IncomingInviteDialog(
            invite = topInvite,
            onAccept = { vm.respondToIncomingInvite(topInvite.requestId, accept = true) },
            onDecline = { vm.respondToIncomingInvite(topInvite.requestId, accept = false) }
        )
    }

    receiverState.pinChallenge?.let { challenge ->
        PinVerificationDialog(
            targetName = challenge.deviceLabel,
            isVerifying = challenge.isVerifying,
            errorMessage = challenge.errorMessage,
            onConfirm = vm::confirmPinChallenge,
            onCancel = vm::dismissPinChallenge
        )
    }

    recoveredAppsReport?.let { report ->
        RecoveredAppsDialog(
            report = report,
            onDismiss = vm::closeAppsReport
        )
    }

    if (showUpdatesDialog) {
        AppUpdatesDialog(
            updateState = updateState,
            sourceUrl = updateSourceUrl,
            radioStatus = radioStatus,
            requirePinEnabled = senderState.requirePinAfterAccept,
            onCheckUpdates = vm::checkForAppUpdates,
            onSaveSourceUrl = vm::saveUpdateSourceUrl,
            onDismiss = { showUpdatesDialog = false }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.WifiTethering,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .size(24.dp)
                            )
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                vm.refreshDiagnostics()
                                showUpdatesDialog = true
                            },
                            modifier = Modifier.testTag("topbar_updates_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = "Verificar atualizações e compatibilidade Android",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = vm::toggleHighContrast,
                            modifier = Modifier.testTag("topbar_high_contrast_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Contrast,
                                contentDescription = if (highContrastEnabled) {
                                    "Desativar alto contraste"
                                } else {
                                    "Ativar alto contraste para tela danificada"
                                },
                                tint = if (highContrastEnabled) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        AppDestination.entries.forEach { dest ->
                            val selected = dest == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = dest },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(text = stringResource(dest.labelRes), maxLines = 1) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        AppDestination.entries.forEach { dest ->
                            val selected = dest == currentTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = dest },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    Crossfade(targetState = currentTab, label = "tab_crossfade") { tab ->
                        when (tab) {
                            AppDestination.HOME -> HomeScreen(
                                radioStatus = radioStatus,
                                recentTransfers = history,
                                isWifiServerRunning = senderState.isWifiServerRunning,
                                isBtServerRunning = senderState.isBluetoothServerRunning,
                                connectedDeviceName = receiverState.remoteManifest?.deviceName,
                                onNavigateReceive = { currentTab = AppDestination.RECEIVE },
                                onNavigateSend = { currentTab = AppDestination.SEND },
                                onNavigateGuide = { currentTab = AppDestination.GUIDE },
                                onNavigateHistory = { currentTab = AppDestination.HISTORY },
                                onOpenUpdates = {
                                    vm.refreshDiagnostics()
                                    showUpdatesDialog = true
                                },
                                onRefreshRadios = vm::refreshDiagnostics
                            )

                            AppDestination.RECEIVE -> ReceiveScreen(
                                state = receiverState,
                                radioStatus = radioStatus,
                                availableStorageBytes = availableStorageBytes,
                                discoveredWifiPeers = discoveredWifiPeers,
                                lanDevices = lanDevices,
                                isDiscoveringWifi = isDiscoveringWifi,
                                pairedBluetoothPeers = pairedBtPeers,
                                nearbyBluetoothPeers = nearbyBtPeers,
                                isDiscoveringBluetooth = isDiscoveringBt,
                                savedPeers = savedPeers,
                                onSetProtocol = vm::setReceiverProtocol,
                                onUpdateHost = vm::updateManualHost,
                                onUpdatePort = vm::updateManualPort,
                                onUpdateTargetQuery = vm::updateTargetQuery,
                                onUpdatePin = vm::updatePin,
                                onStartWifiScan = vm::startWifiDiscovery,
                                onStopWifiScan = vm::stopWifiDiscovery,
                                onStartBluetoothScan = vm::startBluetoothDiscovery,
                                onStopBluetoothScan = vm::stopBluetoothDiscovery,
                                onPairBluetoothPeer = vm::pairBluetoothPeer,
                                onSelectWifiPeer = vm::selectWifiPeer,
                                onSelectLanHost = vm::selectLanHost,
                                onSendInviteById = vm::sendInviteByIdOrAddress,
                                onSelectSavedPeer = vm::selectSavedPeer,
                                onDeleteSavedPeer = vm::deleteSavedPeer,
                                onConnectWifi = vm::connectWifi,
                                onSendWifiInvite = vm::sendWifiInvite,
                                onSendBluetoothInvite = vm::sendBluetoothInvite,
                                onCancelInvite = vm::cancelOutgoingInvite,
                                onConnectBluetooth = vm::connectBluetooth,
                                onRefreshRadios = vm::refreshDiagnostics,
                                onRefreshRemoteList = vm::refreshRemoteManifest,
                                onDisconnect = vm::disconnectPeer,
                                onOpenRemoteFolder = vm::openRemoteFolder,
                                onNavigateBrowseUp = vm::navigateBrowseUp,
                                onNavigateBrowseCrumb = vm::navigateBrowseToBreadcrumb,
                                onSetCategoryFilter = vm::setCategoryFilter,
                                onToggleFile = vm::toggleFileSelection,
                                onSelectAllVisible = vm::selectAllVisibleFiles,
                                onDownloadSelected = vm::downloadSelectedFiles,
                                onDownloadAllZip = vm::downloadAllAsZip,
                                onDownloadSelectedZip = vm::downloadSelectedAsZip,
                                onCancelDownloads = vm::cancelActiveDownloads,
                                onRetryFailed = vm::retryFailedDownloads,
                                onClearCompletedTransfers = vm::clearCompletedTransfers
                            )

                            AppDestination.SEND -> SendScreen(
                                state = senderState,
                                radioStatus = radioStatus,
                                localEndpoints = localEndpoints,
                                authorizedSessions = authorizedSessions,
                                authorizedFolders = authorizedFolders,
                                onRevokeSession = vm::revokeAuthorizedSession,
                                onAddAuthorizedFolder = vm::addAuthorizedFolder,
                                onRemoveAuthorizedFolder = vm::removeAuthorizedFolder,
                                onAddUris = { uris -> vm.addSharedUris(uris) },
                                onAddAppsManifest = vm::addInstalledAppsManifest,
                                onRemoveFile = vm::removeSharedFile,
                                onClearFiles = vm::clearSharedFiles,
                                onRegeneratePin = vm::regeneratePin,
                                onUpdateCustomPin = vm::updateCustomPin,
                                onToggleRequirePin = vm::toggleRequirePinAfterAccept,
                                onToggleKeepScreenOn = vm::toggleKeepScreenOn,
                                onStartWifiServer = vm::startWifiServer,
                                onStopWifiServer = vm::stopWifiServer,
                                onStartBtServer = vm::startBluetoothServer,
                                onStopBtServer = vm::stopBluetoothServer,
                                onStartBothServers = vm::startBothServers,
                                onRefreshRadios = vm::refreshDiagnostics
                            )

                            AppDestination.GUIDE -> GuideScreen(
                                triage = triageState,
                                probeResult = probeResult,
                                isProbing = isProbing,
                                onUpdateTriage = vm::updateTriage,
                                onResetTriage = vm::resetTriage,
                                onRunProbe = vm::runPortProbe,
                                onOpenReceive = { currentTab = AppDestination.RECEIVE }
                            )

                            AppDestination.HISTORY -> HistoryScreen(
                                records = history,
                                appsReportError = appsReportError,
                                onOpenAppsReport = vm::openAppsReportFromUri,
                                onDeleteRecord = vm::deleteHistoryRecord,
                                onClearAll = vm::clearHistory
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun vibrateBriefly(context: Context) {
    runCatching {
        val effect = VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(effect)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Vibrator::class.java)
            v?.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Vibrator::class.java)
            @Suppress("DEPRECATION")
            v?.vibrate(180L)
        }
    }
    runCatching {
        val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { tone.release() }
        }, 400L)
    }
}
