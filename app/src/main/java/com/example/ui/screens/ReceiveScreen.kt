package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.SavedPeerEntity
import com.example.model.DeviceRadioStatus
import com.example.model.DiscoveredWifiPeer
import com.example.model.FileCategory
import com.example.model.LanHostDevice
import com.example.model.PairedBluetoothPeer
import com.example.model.RemoteBrowseEntry
import com.example.model.TransportProtocol
import com.example.model.formatByteSize
import com.example.ui.FolderBreadcrumb
import com.example.ui.ReceiverUiState
import com.example.ui.components.ActiveTransferCard
import com.example.ui.components.CategoryIcon
import com.example.ui.components.IllustratedEmptyCard
import com.example.ui.components.MessageBanner
import com.example.ui.components.ProtocolBadge
import com.example.ui.components.SectionHeader
import com.example.ui.theme.MonoFontFamily

@Composable
fun ReceiveScreen(
    state: ReceiverUiState,
    radioStatus: DeviceRadioStatus,
    availableStorageBytes: Long,
    discoveredWifiPeers: List<DiscoveredWifiPeer>,
    lanDevices: List<LanHostDevice>,
    isDiscoveringWifi: Boolean,
    pairedBluetoothPeers: List<PairedBluetoothPeer>,
    nearbyBluetoothPeers: List<PairedBluetoothPeer>,
    isDiscoveringBluetooth: Boolean,
    savedPeers: List<SavedPeerEntity>,
    onSetProtocol: (TransportProtocol) -> Unit,
    onUpdateHost: (String) -> Unit,
    onUpdatePort: (String) -> Unit,
    onUpdateTargetQuery: (String) -> Unit,
    onUpdatePin: (String) -> Unit,
    onStartWifiScan: () -> Unit,
    onStopWifiScan: () -> Unit,
    onStartBluetoothScan: () -> Unit,
    onStopBluetoothScan: () -> Unit,
    onPairBluetoothPeer: (PairedBluetoothPeer) -> Unit,
    onSelectWifiPeer: (DiscoveredWifiPeer) -> Unit,
    onSelectLanHost: (LanHostDevice) -> Unit,
    onSendInviteById: () -> Unit,
    onSelectSavedPeer: (SavedPeerEntity) -> Unit,
    onDeleteSavedPeer: (String) -> Unit,
    onConnectWifi: () -> Unit,
    onSendWifiInvite: () -> Unit,
    onSendBluetoothInvite: (PairedBluetoothPeer) -> Unit,
    onCancelInvite: () -> Unit,
    onConnectBluetooth: (PairedBluetoothPeer) -> Unit,
    onRefreshRadios: () -> Unit,
    onRefreshRemoteList: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenRemoteFolder: (RemoteBrowseEntry) -> Unit,
    onNavigateBrowseUp: () -> Unit,
    onNavigateBrowseCrumb: (Int) -> Unit,
    onSetCategoryFilter: (FileCategory?) -> Unit,
    onToggleFile: (String) -> Unit,
    onSelectAllVisible: () -> Unit,
    onDownloadSelected: () -> Unit,
    onDownloadAllZip: () -> Unit,
    onDownloadSelectedZip: () -> Unit,
    onCancelDownloads: () -> Unit,
    onRetryFailed: () -> Unit,
    onClearCompletedTransfers: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showPinFallback by rememberSaveable { mutableStateOf(false) }
    var showOtherBtDevices by rememberSaveable { mutableStateOf(false) }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefreshRadios() }

    val isConnected = state.remoteManifest != null && state.connectedProtocol != null
    LaunchedEffect(state.protocol, isConnected) {
        if (!isConnected && state.protocol == TransportProtocol.WIFI) {
            onStartWifiScan()
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                SectionHeader(
                    title = "Celular secundário",
                    subtitle = if (isConnected) {
                        if (availableStorageBytes > 0L) {
                            "Pastas exclusivas conectadas · Espaço livre aqui: ${formatByteSize(availableStorageBytes)}"
                        } else {
                            "Pastas exclusivas do aparelho secundário"
                        }
                    } else {
                        "Procure celulares no mesmo Wi-Fi ou pareie por Bluetooth. Após o aceite, as pastas exclusivas abrem aqui."
                    }
                )
            }

            if (state.errorMessage != null) {
                item { MessageBanner(text = state.errorMessage, isError = true) }
            } else if (state.infoMessage != null) {
                item { MessageBanner(text = state.infoMessage, isError = false) }
            }

            // Active transfers queue with Cancel & Retry controls
            if (state.activeTransfers.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Transferências",
                        subtitle = "${state.activeTransfers.size} item(ns) na fila",
                        trailing = {
                            Row {
                                if (state.isDownloading) {
                                    OutlinedButton(
                                        onClick = onCancelDownloads,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error
                                        ),
                                        modifier = Modifier.testTag("receive_cancel_downloads_button")
                                    ) {
                                        Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Parar")
                                    }
                                } else {
                                    if (state.hasFailedTransfers) {
                                        OutlinedButton(
                                            onClick = onRetryFailed,
                                            modifier = Modifier.testTag("receive_retry_failed_button")
                                        ) {
                                            Icon(Icons.Outlined.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Reenviar")
                                        }
                                    }
                                    IconButton(
                                        onClick = onClearCompletedTransfers,
                                        modifier = Modifier.testTag("receive_clear_transfers_button")
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Limpar concluídas")
                                    }
                                }
                            }
                        }
                    )
                }
                items(state.activeTransfers, key = { it.fileId }) { transfer ->
                    ActiveTransferCard(transfer = transfer)
                }
            }

            val manifest = state.remoteManifest
            if (manifest != null && state.connectedProtocol != null) {
                val remoteFolders = state.browseEntries.filter { it.isDirectory }
                val remoteFiles = state.browseEntries.filterNot { it.isDirectory }
                val breadcrumbs = state.browseBreadcrumbs.ifEmpty { listOf(FolderBreadcrumb("Início", "", "")) }

                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                ProtocolBadge(state.connectedProtocol)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Pastas exclusivas de ${manifest.deviceName}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${remoteFolders.size} pasta(s) · ${remoteFiles.size} arquivo(s) aqui",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = onRefreshRemoteList,
                                enabled = !state.isConnecting && !state.isBrowsingFolders,
                                modifier = Modifier.testTag("receive_refresh_remote_button")
                            ) {
                                if (state.isConnecting || state.isBrowsingFolders) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Atualizar pasta atual",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = onDisconnect,
                                modifier = Modifier.testTag("receive_disconnect_button")
                            ) {
                                Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sair")
                            }
                        }
                    }
                }

                // Breadcrumbs navigation bar
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (breadcrumbs.size > 1) {
                            IconButton(
                                onClick = onNavigateBrowseUp,
                                modifier = Modifier.testTag("receive_browse_up_button")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Voltar uma pasta"
                                )
                            }
                        }
                        LazyRow(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(breadcrumbs.size) { index ->
                                val crumb = breadcrumbs[index]
                                val isCurrent = index == breadcrumbs.lastIndex
                                FilterChip(
                                    selected = isCurrent,
                                    onClick = { if (!isCurrent) onNavigateBrowseCrumb(index) },
                                    label = { Text(crumb.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.testTag("breadcrumb_$index")
                                )
                                if (!isCurrent) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.isBrowsingFolders) {
                    item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                }

                // Remote Folders section
                if (remoteFolders.isNotEmpty()) {
                    items(remoteFolders, key = { it.id }) { folder ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_folder_${folder.id}")
                                .clickable(enabled = !state.isBrowsingFolders) { onOpenRemoteFolder(folder) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Folder,
                                    contentDescription = "Pasta",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Toque para abrir a pasta",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (remoteFolders.isEmpty() && breadcrumbs.size == 1) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Conectado! Falta liberar a pasta no outro celular",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "No celular secundário (ex.: M52), abra Compartilhar e toque em \"DCIM (Fotos)\" ou \"Download\", depois em \"USAR ESTA PASTA\" > \"Permitir\". Em seguida, toque em atualizar abaixo:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = onRefreshRemoteList,
                                    enabled = !state.isConnecting && !state.isBrowsingFolders,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("receive_refresh_empty_folders_button")
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Atualizar pastas do outro celular")
                                }
                            }
                        }
                    }
                }

                if (remoteFiles.isNotEmpty()) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = state.categoryFilter == null,
                                    onClick = { onSetCategoryFilter(null) },
                                    label = { Text("Todos (${remoteFiles.size})") },
                                    modifier = Modifier.testTag("filter_all_chip")
                                )
                            }
                            items(FileCategory.entries) { cat ->
                                val count = remoteFiles.count { it.category == cat }
                                if (count > 0) {
                                    FilterChip(
                                        selected = state.categoryFilter == cat,
                                        onClick = { onSetCategoryFilter(cat) },
                                        label = { Text("${cat.label} ($count)") },
                                        modifier = Modifier.testTag("filter_${cat.name.lowercase()}_chip")
                                    )
                                }
                            }
                        }
                    }
                }

                val filtered = remoteFiles.filter {
                    state.categoryFilter == null || it.category == state.categoryFilter
                }

                if (remoteFolders.isEmpty() && filtered.isEmpty()) {
                    item {
                        IllustratedEmptyCard(
                            drawableRes = R.drawable.img_empty_devices_1798337282435,
                            title = "Esta pasta está vazia",
                            description = "Toque em Atualizar ou volte para abrir outra pasta do aparelho secundário."
                        )
                    }
                } else if (filtered.isNotEmpty() || state.selectedFileIds.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = onSelectAllVisible,
                                    enabled = filtered.isNotEmpty(),
                                    modifier = Modifier.testTag("receive_select_all_button")
                                ) {
                                    Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Marcar visíveis")
                                }
                                Button(
                                    onClick = onDownloadSelected,
                                    enabled = state.selectedFileIds.isNotEmpty() && !state.isDownloading,
                                    modifier = Modifier.testTag("receive_download_selected_button")
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    val sizeLabel = if (state.selectedTotalBytes > 0L) {
                                        " (${formatByteSize(state.selectedTotalBytes)})"
                                    } else ""
                                    Text("Baixar ${state.selectedFileIds.size}$sizeLabel")
                                }
                            }
                            if (state.connectedProtocol == TransportProtocol.WIFI && remoteFiles.size >= 2) {
                                val zipSelected = state.selectedFileIds.size >= 2
                                OutlinedButton(
                                    onClick = if (zipSelected) onDownloadSelectedZip else onDownloadAllZip,
                                    enabled = !state.isDownloading,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("receive_download_zip_button")
                                ) {
                                    Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (zipSelected) "Compactar e baixar ${state.selectedFileIds.size} selecionados (.ZIP)"
                                        else "Baixar todos os ${remoteFiles.size} arquivos em um .ZIP"
                                    )
                                }
                            }
                            if (availableStorageBytes > 0L && state.selectedTotalBytes > availableStorageBytes) {
                                MessageBanner(
                                    text = "Atenção: os arquivos selecionados (${formatByteSize(state.selectedTotalBytes)}) excedem o espaço livre (${formatByteSize(availableStorageBytes)}).",
                                    isError = true
                                )
                            }
                        }
                    }

                    items(filtered, key = { it.id }) { file ->
                        val checked = file.id in state.selectedFileIds
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.surfaceContainer
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_file_${file.id}")
                                .clickable { onToggleFile(file.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleFile(file.id) }
                                )
                                Icon(
                                    imageVector = CategoryIcon(file.category),
                                    contentDescription = file.category.label,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sizeLabel = if (file.sizeBytes > 0L) formatByteSize(file.sizeBytes) else "Gerado ao baixar"
                                    Text(
                                        text = "${file.category.label} · $sizeLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = MonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Waiting for invite approval banner
                if (state.isAwaitingInviteApproval) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                            ),
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("receive_waiting_invite_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(30.dp),
                                    strokeWidth = 3.dp
                                )
                                Text(
                                    text = "Aguardando aceitação...",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Toque em \"Aceitar convite\" no celular secundário (${state.pendingInviteTarget.orEmpty()}). Expira em ${state.inviteCountdownSec}s.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = onCancelInvite,
                                    modifier = Modifier.testTag("receive_cancel_invite_button")
                                ) {
                                    Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Cancelar convite")
                                }
                            }
                        }
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = state.protocol == TransportProtocol.WIFI,
                            onClick = { onSetProtocol(TransportProtocol.WIFI) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            label = { Text("Wi-Fi LAN (rápido)") },
                            modifier = Modifier.testTag("receive_protocol_wifi_chip")
                        )
                        FilterChip(
                            selected = state.protocol == TransportProtocol.BLUETOOTH,
                            onClick = { onSetProtocol(TransportProtocol.BLUETOOTH) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Bluetooth, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            label = { Text("Bluetooth") },
                            modifier = Modifier.testTag("receive_protocol_bt_chip")
                        )
                    }
                }

                // Optional PIN fallback toggle
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Convidar pelo ID do celular",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (state.protocol == TransportProtocol.WIFI) {
                                    "Use o ID ou IP mostrado no OUTRO celular. Sem o app instalado lá, abra Compartilhar > Iniciar Wi-Fi aqui e acesse o link no Chrome de lá."
                                } else {
                                    "Não digite o ID deste celular. Se o outro aparelho já aparece em \"Celulares pareados\" abaixo (ex.: M52), basta tocar direto nele."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = state.targetQuery,
                                onValueChange = onUpdateTargetQuery,
                                label = {
                                    Text(
                                        if (state.protocol == TransportProtocol.WIFI) {
                                            "ID (ex.: NL-4821) ou IP local"
                                        } else {
                                            "ID (ex.: NL-4821) ou nome (ex.: M52)"
                                        }
                                    )
                                },
                                placeholder = {
                                    Text(
                                        if (state.protocol == TransportProtocol.WIFI) {
                                            "Ex.: NL-4821 ou 192.168.1.15"
                                        } else {
                                            "Ex.: NL-4821 ou M52"
                                        }
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("receive_target_id_input")
                            )
                            Button(
                                onClick = onSendInviteById,
                                enabled = !state.isConnecting && !state.isAwaitingInviteApproval && !state.isSearchingById,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("receive_invite_by_id_button")
                            ) {
                                if (state.isSearchingById) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Procurando ID...")
                                } else {
                                    Icon(Icons.Outlined.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (state.protocol == TransportProtocol.WIFI) {
                                            "Buscar e convidar via Wi-Fi"
                                        } else {
                                            "Buscar e convidar via BT"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { showPinFallback = !showPinFallback },
                            modifier = Modifier.testTag("receive_toggle_pin_fallback_button")
                        ) {
                            Text(
                                if (showPinFallback) "Ocultar conexão manual por PIN"
                                else "Prefere conectar com PIN de 4 dígitos?"
                            )
                        }
                        AnimatedVisibility(visible = showPinFallback) {
                            OutlinedTextField(
                                value = state.pin,
                                onValueChange = onUpdatePin,
                                label = { Text("PIN de pareamento (opcional)") },
                                placeholder = { Text("Ex.: 4821") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("receive_pin_input")
                            )
                        }
                    }
                }

                item {
                    AnimatedVisibility(visible = state.protocol == TransportProtocol.WIFI) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionHeader(
                                title = "Aparelhos na mesma rede",
                                subtitle = when {
                                    isDiscoveringWifi && discoveredWifiPeers.isEmpty() -> "Procurando celulares com NexoLocal no Wi-Fi..."
                                    discoveredWifiPeers.isNotEmpty() -> "${discoveredWifiPeers.size} aparelho(s) encontrado(s) · toque para convidar"
                                    else -> "Mesmo Wi-Fi ou Hotspot"
                                },
                                trailing = {
                                    OutlinedButton(
                                        onClick = if (isDiscoveringWifi) onStopWifiScan else onStartWifiScan,
                                        modifier = Modifier.testTag("receive_wifi_scan_button")
                                    ) {
                                        Icon(
                                            if (isDiscoveringWifi) Icons.Outlined.Stop else Icons.Outlined.Radar,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (isDiscoveringWifi) "Parar" else "Buscar")
                                    }
                                }
                            )

                            if (isDiscoveringWifi) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            if (!radioStatus.isWifiConnected) {
                                MessageBanner(
                                    text = "Conecte este celular ao mesmo Wi-Fi ou Hotspot do outro aparelho para encontrá-lo.",
                                    isError = true
                                )
                            } else if (!radioStatus.localWifiIp.isNullOrBlank()) {
                                Text(
                                    text = "Seu IP nesta rede: ${radioStatus.localWifiIp}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (discoveredWifiPeers.isEmpty()) {
                                IllustratedEmptyCard(
                                    drawableRes = R.drawable.img_empty_devices_1798337282435,
                                    title = if (isDiscoveringWifi) "Procurando na rede..." else "Nenhum celular com NexoLocal pronto",
                                    description = "No outro celular, abra o NexoLocal em Compartilhar > Iniciar Wi-Fi (no mesmo Wi-Fi ou Hotspot) e toque em Buscar."
                                )
                            } else {
                                discoveredWifiPeers.forEach { peer ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("wifi_peer_${peer.host}")
                                            .clickable { onSelectWifiPeer(peer) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(Icons.Outlined.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(peer.serviceName, style = MaterialTheme.typography.titleSmall)
                                                val idPrefix = if (peer.deviceId.isNotBlank()) "ID: ${peer.deviceId} · " else ""
                                                Text(
                                                    "$idPrefix${peer.host}:${peer.port}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = MonoFontFamily,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text("Convidar", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }

                            val otherLanHosts = lanDevices.filterNot { host ->
                                host.isNexoLocal || discoveredWifiPeers.any { it.host == host.ipAddress }
                            }
                            if (otherLanHosts.isNotEmpty()) {
                                SectionHeader(
                                    title = "Outros aparelhos ativos no Wi-Fi (${otherLanHosts.size})",
                                    subtitle = "IPs locais detectados na rede · toque para tentar convidar"
                                )
                                otherLanHosts.forEach { host ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("lan_host_${host.ipAddress}")
                                            .clickable { onSelectLanHost(host) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Smartphone,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = host.hostName.ifBlank { "Dispositivo na rede Wi-Fi" },
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = host.ipAddress,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = MonoFontFamily,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                "Testar IP",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                }
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Ou convidar pelo IP manual",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedTextField(
                                            value = state.manualHost,
                                            onValueChange = onUpdateHost,
                                            label = { Text("IP do outro celular") },
                                            placeholder = { Text("192.168.0.15") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1.8f)
                                                .testTag("receive_host_input")
                                        )
                                        OutlinedTextField(
                                            value = state.manualPort,
                                            onValueChange = onUpdatePort,
                                            label = { Text("Porta") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("receive_port_input")
                                        )
                                    }
                                    Button(
                                        onClick = onSendWifiInvite,
                                        enabled = !state.isConnecting && !state.isAwaitingInviteApproval,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("receive_send_wifi_invite_button")
                                    ) {
                                        Icon(Icons.Outlined.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Enviar convite via Wi-Fi")
                                    }
                                    if (showPinFallback) {
                                        OutlinedButton(
                                            onClick = onConnectWifi,
                                            enabled = !state.isConnecting && !state.isAwaitingInviteApproval,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("receive_connect_wifi_button")
                                        ) {
                                            Icon(Icons.Outlined.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Conectar usando PIN")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    AnimatedVisibility(visible = state.protocol == TransportProtocol.BLUETOOTH) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (!radioStatus.isBluetoothSupported) {
                                MessageBanner("Este aparelho não possui Bluetooth disponível.", isError = true)
                            } else if (!radioStatus.hasBluetoothConnectPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "Permissão de Dispositivos Próximos",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "Necessária apenas para listar e conectar ao celular secundário já pareado via Bluetooth.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            onClick = {
                                                btPermissionLauncher.launch(
                                                    arrayOf(
                                                        Manifest.permission.BLUETOOTH_CONNECT,
                                                        Manifest.permission.BLUETOOTH_SCAN
                                                    )
                                                )
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("receive_bt_permission_button")
                                        ) {
                                            Text("Permitir Bluetooth")
                                        }
                                    }
                                }
                            } else {
                                val phonePeers = pairedBluetoothPeers.filter { it.isPhone }
                                val otherPeers = pairedBluetoothPeers.filterNot { it.isPhone }

                                MessageBanner(
                                    text = "No outro celular, abra o NexoLocal em Compartilhar > Iniciar BT antes de tocar em Convidar.",
                                    isError = false
                                )

                                SectionHeader(
                                    title = "Celulares pareados",
                                    subtitle = if (radioStatus.isBluetoothEnabled) "Toque no celular destino para enviar o convite" else "Ative o Bluetooth do celular",
                                    trailing = {
                                        IconButton(
                                            onClick = onRefreshRadios,
                                            modifier = Modifier.testTag("receive_bt_refresh_button")
                                        ) {
                                            Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar Bluetooth")
                                        }
                                    }
                                )

                                val primaryBtList = if (phonePeers.isNotEmpty()) phonePeers else pairedBluetoothPeers
                                if (primaryBtList.isEmpty()) {
                                    IllustratedEmptyCard(
                                        drawableRes = R.drawable.img_empty_devices_1798337282435,
                                        title = "Nenhum aparelho Bluetooth pareado",
                                        description = "Pareie os dois celulares nas configurações do Android primeiro e depois toque em atualizar."
                                    )
                                } else {
                                    primaryBtList.forEach { peer ->
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("bt_peer_${peer.address}")
                                                .clickable(enabled = !state.isConnecting && !state.isAwaitingInviteApproval) {
                                                    if (showPinFallback && state.pin.length >= 4) {
                                                        onConnectBluetooth(peer)
                                                    } else {
                                                        onSendBluetoothInvite(peer)
                                                    }
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Icon(
                                                    if (peer.isPhone) Icons.Outlined.Smartphone else Icons.Outlined.Bluetooth,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.tertiary
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(peer.name, style = MaterialTheme.typography.titleSmall)
                                                    val idPrefix = if (peer.deviceId.isNotBlank()) "ID: ${peer.deviceId} · " else ""
                                                    Text(
                                                        "$idPrefix${peer.address}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontFamily = MonoFontFamily,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Text(
                                                    if (showPinFallback && state.pin.length >= 4) "PIN" else "Convidar",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                            }
                                        }
                                    }
                                }

                                if (phonePeers.isNotEmpty() && otherPeers.isNotEmpty()) {
                                    TextButton(
                                        onClick = { showOtherBtDevices = !showOtherBtDevices },
                                        modifier = Modifier.testTag("receive_bt_toggle_others_button")
                                    ) {
                                        Icon(
                                            if (showOtherBtDevices) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Outros pareados (${otherPeers.size}) — som, carro, fone")
                                    }
                                    AnimatedVisibility(visible = showOtherBtDevices) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            otherPeers.forEach { peer ->
                                                Card(
                                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("bt_peer_${peer.address}")
                                                        .clickable(enabled = !state.isConnecting && !state.isAwaitingInviteApproval) {
                                                            if (showPinFallback && state.pin.length >= 4) {
                                                                onConnectBluetooth(peer)
                                                            } else {
                                                                onSendBluetoothInvite(peer)
                                                            }
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(14.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Outlined.Headphones,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(peer.name, style = MaterialTheme.typography.titleSmall)
                                                            Text(
                                                                peer.address,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                fontFamily = MonoFontFamily,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        Text(
                                                            "Convidar",
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                SectionHeader(
                                    title = "Novos aparelhos Bluetooth próximos",
                                    subtitle = if (isDiscoveringBluetooth) {
                                        "Buscando celulares ao redor para parear..."
                                    } else {
                                        "Encontre e pareie outro celular sem sair do app"
                                    },
                                    trailing = {
                                        OutlinedButton(
                                            onClick = if (isDiscoveringBluetooth) onStopBluetoothScan else onStartBluetoothScan,
                                            modifier = Modifier.testTag("receive_bt_scan_button")
                                        ) {
                                            Icon(
                                                if (isDiscoveringBluetooth) Icons.Outlined.Stop else Icons.Outlined.Radar,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (isDiscoveringBluetooth) "Parar" else "Procurar")
                                        }
                                    }
                                )

                                if (isDiscoveringBluetooth) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }

                                if (nearbyBluetoothPeers.isNotEmpty()) {
                                    nearbyBluetoothPeers.forEach { peer ->
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("bt_nearby_${peer.address}")
                                                .clickable { onPairBluetoothPeer(peer) }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Icon(
                                                    if (peer.isPhone) Icons.Outlined.Smartphone else Icons.Outlined.Bluetooth,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.tertiary
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(peer.name, style = MaterialTheme.typography.titleSmall)
                                                    Text(
                                                        peer.address,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontFamily = MonoFontFamily,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Text(
                                                    "Parear",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (savedPeers.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "Conexões anteriores",
                            subtitle = "Toque para preencher o endereço rapidamente"
                        )
                    }
                    items(savedPeers, key = { it.addressKey }) { peer ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSavedPeer(peer) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${peer.protocol} · ${peer.addressKey}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = MonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSavedPeer(peer.addressKey) },
                                    modifier = Modifier.testTag("delete_saved_peer_${peer.addressKey}")
                                ) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remover conexão salva",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (availableStorageBytes > 0L) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Os arquivos serão salvos em Pictures, Movies ou Downloads > NexoLocal.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
