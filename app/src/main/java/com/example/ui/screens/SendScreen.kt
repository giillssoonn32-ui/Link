package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AuthorizedFolder
import com.example.model.AuthorizedSession
import com.example.model.DeviceRadioStatus
import com.example.model.formatByteSize
import com.example.network.NetworkEndpointInfo
import com.example.ui.SenderUiState
import com.example.ui.components.CategoryIcon
import com.example.ui.components.EditCustomPinDialog
import com.example.ui.components.MessageBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoFontFamily

@Composable
fun SendScreen(
    state: SenderUiState,
    radioStatus: DeviceRadioStatus,
    localEndpoints: List<NetworkEndpointInfo>,
    authorizedSessions: List<AuthorizedSession>,
    authorizedFolders: List<AuthorizedFolder>,
    onRevokeSession: (String) -> Unit,
    onAddAuthorizedFolder: (android.net.Uri) -> Unit,
    onRemoveAuthorizedFolder: (String) -> Unit,
    onAddUris: (List<android.net.Uri>) -> Unit,
    onAddAppsManifest: () -> Unit,
    onRemoveFile: (String) -> Unit,
    onClearFiles: () -> Unit,
    onRegeneratePin: () -> Unit,
    onUpdateCustomPin: (String) -> Unit,
    onToggleRequirePin: (Boolean) -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onStartWifiServer: () -> Unit,
    onStopWifiServer: () -> Unit,
    onStartBtServer: () -> Unit,
    onStopBtServer: () -> Unit,
    onStartBothServers: () -> Unit,
    onRefreshRadios: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    var showEditPinDialog by remember { mutableStateOf(false) }
    val keepAwake = state.keepScreenOn && (state.isWifiServerRunning || state.isBluetoothServerRunning)

    DisposableEffect(view, keepAwake) {
        val previous = view.keepScreenOn
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = previous }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        if (uris.isNotEmpty()) onAddUris(uris)
    }

    val docsPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onAddUris(uris)
    }

    val folderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onAddAuthorizedFolder(uri)
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        onRefreshRadios()
        if (results[Manifest.permission.BLUETOOTH_CONNECT] == true) {
            onStartBtServer()
        }
    }

    if (showEditPinDialog) {
        EditCustomPinDialog(
            currentPin = state.pairingPin,
            onSave = { newPin ->
                onUpdateCustomPin(newPin)
                showEditPinDialog = false
            },
            onDismiss = { showEditPinDialog = false }
        )
    }

    val primaryIp = localEndpoints.firstOrNull()?.ipAddress ?: radioStatus.localWifiIp
    val portalUrl = primaryIp?.let { "http://$it:${state.serverPort}" }
    val pinSpoken = state.pairingPin.toCharArray().joinToString(" ")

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
                    title = "Compartilhar deste celular",
                    subtitle = "Use no aparelho secundário para enviar fotos, vídeos e lista de apps"
                )
            }

            if (state.errorMessage != null) {
                item { MessageBanner(text = state.errorMessage, isError = true) }
            } else if (state.infoMessage != null) {
                item { MessageBanner(text = state.infoMessage, isError = false) }
            }

            // Live outgoing progress banner while Phone A is downloading
            val outgoingName = state.activeOutgoingFile
            if (outgoingName != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Enviando agora: $outgoingName",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                progress = { state.outgoingProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50))
                            )
                            Text(
                                text = "${formatByteSize(state.outgoingSentBytes)} / ${formatByteSize(state.outgoingTotalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            // High-Contrast PIN & Connection Info Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.5.dp,
                        if (state.isWifiServerRunning || state.isBluetoothServerRunning) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Meu PIN de segurança (pessoal)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = state.pairingPin,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 38.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 6.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .semantics {
                                            contentDescription = "PIN de acesso: $pinSpoken"
                                        }
                                        .testTag("sender_pin_display")
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = { showEditPinDialog = true },
                                    modifier = Modifier.testTag("sender_edit_pin_button")
                                ) {
                                    Icon(
                                        Icons.Outlined.Edit,
                                        contentDescription = "Criar ou alterar meu PIN pessoal",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (portalUrl != null) {
                                    IconButton(
                                        onClick = { copyText(context, "ID: ${state.deviceId} | $portalUrl | PIN: ${state.pairingPin}") },
                                        modifier = Modifier.testTag("sender_copy_url_button")
                                    ) {
                                        Icon(
                                            Icons.Outlined.ContentCopy,
                                            contentDescription = "Copiar ID, endereço e PIN",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val directLink = "$portalUrl/?pin=${state.pairingPin}"
                                            val shareText = "NexoLocal — abra este link no Chrome (no mesmo Wi-Fi) para enviar arquivos direto para este celular:\n$directLink\n\nSe pedir PIN: ${state.pairingPin}\nID deste celular: ${state.deviceId}\n\nImportante: aceitar o arquivo .html no Bluetooth apenas salva o texto. Abra o link acima no navegador do outro celular."
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "Enviar link do portal (Chrome) e PIN"))
                                        },
                                        modifier = Modifier.testTag("sender_share_url_button")
                                    ) {
                                        Icon(
                                            Icons.Outlined.Share,
                                            contentDescription = "Enviar link do portal web e PIN",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = onRegeneratePin,
                                    modifier = Modifier.testTag("sender_regenerate_pin_button")
                                ) {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Gerar novo PIN aleatório",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (state.deviceId.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "ID deste celular (Wi-Fi e Bluetooth)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Text(
                                            text = state.deviceId,
                                            fontFamily = MonoFontFamily,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.testTag("sender_device_id_display")
                                        )
                                    }
                                    IconButton(
                                        onClick = { copyText(context, state.deviceId) },
                                        modifier = Modifier.testTag("sender_copy_device_id_button")
                                    ) {
                                        Icon(
                                            Icons.Outlined.ContentCopy,
                                            contentDescription = "Copiar ID do celular",
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        // Multi-interface endpoints (Wi-Fi + Hotspot)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Link do portal no navegador (enviar ou baixar arquivos com PIN)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (localEndpoints.isEmpty() && radioStatus.localWifiIp == null) {
                                    Text(
                                        text = "Conecte ao Wi-Fi ou ative o Roteador Wi-Fi (Hotspot)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                } else {
                                    val listToShow = if (localEndpoints.isNotEmpty()) {
                                        localEndpoints
                                    } else {
                                        listOf(NetworkEndpointInfo("Wi-Fi", radioStatus.localWifiIp.orEmpty()))
                                    }
                                    listToShow.forEach { ep ->
                                        Text(
                                            text = "${ep.label}: http://${ep.ipAddress}:${state.serverPort}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontFamily = MonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(
                                        text = "No outro celular (mesmo Wi-Fi), abra o link abaixo no Chrome para baixar e instalar o NexoLocal — aceitar o arquivo .html no Bluetooth não instala sozinho.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (portalUrl != null) {
                                        Spacer(Modifier.height(6.dp))
                                        FilledTonalButton(
                                            onClick = {
                                                if (!state.isWifiServerRunning) {
                                                    onStartWifiServer()
                                                }
                                                val directPortal = "$portalUrl/?pin=${state.pairingPin}"
                                                val directApk = "$portalUrl/api/app.apk?pin=${state.pairingPin}"
                                                val shareText = "Instale o NexoLocal no celular secundário (mesmo Wi-Fi):\n\n1. Abrir página de instalação:\n$directPortal\n\n2. Link direto do app (APK):\n$directApk\n\nPIN (se pedir): ${state.pairingPin}\n\nDepois de instalar e autorizar as pastas no secundário, faça a varredura pelo celular principal na aba Secundário."
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                                }
                                                context.startActivity(
                                                    Intent.createChooser(intent, "Enviar link de instalação para o secundário")
                                                )
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("sender_share_install_link_button")
                                        ) {
                                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Enviar link para instalar no secundário")
                                        }
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill(
                                label = if (state.isWifiServerRunning) "Wi-Fi ON" else "Wi-Fi OFF",
                                active = state.isWifiServerRunning,
                                icon = Icons.Outlined.Wifi,
                                activeColor = MaterialTheme.colorScheme.primary
                            )
                            StatusPill(
                                label = if (state.isBluetoothServerRunning) "BT ON" else "BT OFF",
                                active = state.isBluetoothServerRunning,
                                icon = Icons.Outlined.Bluetooth,
                                activeColor = MaterialTheme.colorScheme.tertiary
                            )
                        }

                        // Large accessible server toggle buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = if (state.isWifiServerRunning) onStopWifiServer else onStartWifiServer,
                                colors = if (state.isWifiServerRunning) {
                                    ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                } else ButtonDefaults.buttonColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                                    .testTag("sender_wifi_server_toggle_button")
                            ) {
                                Icon(
                                    if (state.isWifiServerRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.isWifiServerRunning) "Parar Wi-Fi" else "Iniciar Wi-Fi")
                            }

                            OutlinedButton(
                                onClick = {
                                    if (state.isBluetoothServerRunning) {
                                        onStopBtServer()
                                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !radioStatus.hasBluetoothConnectPermission) {
                                        btPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.BLUETOOTH_CONNECT,
                                                Manifest.permission.BLUETOOTH_SCAN
                                            )
                                        )
                                    } else {
                                        onStartBtServer()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                                    .testTag("sender_bt_server_toggle_button")
                            ) {
                                Icon(
                                    if (state.isBluetoothServerRunning) Icons.Outlined.Stop else Icons.Outlined.Bluetooth,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.isBluetoothServerRunning) "Parar BT" else "Iniciar BT")
                            }
                        }

                        if (!state.isWifiServerRunning || !state.isBluetoothServerRunning) {
                            FilledTonalButton(
                                onClick = {
                                    if (!state.isBluetoothServerRunning &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                        !radioStatus.hasBluetoothConnectPermission
                                    ) {
                                        onStartWifiServer()
                                        btPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.BLUETOOTH_CONNECT,
                                                Manifest.permission.BLUETOOTH_SCAN
                                            )
                                        )
                                    } else {
                                        onStartBothServers()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("sender_start_both_button")
                            ) {
                                Icon(Icons.Outlined.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Ligar Wi-Fi + BT juntos")
                            }
                        }

                        // Require personal PIN after invite accept
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Exigir meu PIN após o aceite (segurança extra)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.requirePinAfterAccept,
                                onCheckedChange = onToggleRequirePin,
                                modifier = Modifier.testTag("sender_require_pin_switch")
                            )
                        }

                        // Keep screen awake switch for long video transfers
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Outlined.ScreenLockPortrait,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Manter tela ligada enquanto transmite",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.keepScreenOn,
                                onCheckedChange = onToggleKeepScreenOn,
                                modifier = Modifier.testTag("sender_keep_screen_on_switch")
                            )
                        }
                    }
                }
            }

            // One-time persistent folder authorization (ideal for broken screens)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Acesso automático às pastas (tela quebrada)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "No celular que TEM os arquivos (ex.: M52), toque em um atalho abaixo — ele já abre direto dentro da pasta para você só tocar em \"USAR ESTA PASTA\" > \"Permitir\":",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf(
                                "DCIM" to "DCIM (Fotos)",
                                "Download" to "Download",
                                "Pictures" to "Pictures",
                                "Documents" to "Documents"
                            ).forEach { (dirPath, label) ->
                                OutlinedButton(
                                    onClick = {
                                        folderTreeLauncher.launch(buildInitialFolderUri(dirPath))
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("sender_quick_folder_${dirPath.lowercase()}")
                                ) {
                                    Icon(
                                        Icons.Outlined.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(label)
                                }
                            }
                        }
                        Button(
                            onClick = { folderTreeLauncher.launch(null) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("sender_authorize_folder_button")
                        ) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Escolher outra pasta (1 vez)")
                        }
                        if (authorizedFolders.isEmpty()) {
                            Text(
                                text = "Nenhuma pasta liberada neste celular ainda.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text(
                                text = "Pasta(s) liberada(s) para o celular principal (${authorizedFolders.size}):",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            authorizedFolders.forEach { folder ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = folder.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        IconButton(
                                            onClick = { onRemoveAuthorizedFolder(folder.id) },
                                            modifier = Modifier.testTag("sender_remove_folder_${folder.id}")
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "Remover pasta autorizada",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pickers (Play Policy compliant)
            item {
                SectionHeader(
                    title = "Ou adicionar arquivos avulsos",
                    subtitle = "Usa seletor nativo do Android sem permissões invasivas"
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                mediaPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("sender_pick_media_button")
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Fotos / Vídeos")
                        }
                        OutlinedButton(
                            onClick = { docsPickerLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("sender_pick_docs_button")
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Arquivos / APK")
                        }
                    }

                    OutlinedButton(
                        onClick = onAddAppsManifest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("sender_add_apps_list_button")
                    ) {
                        Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        val suffix = state.installedAppsCount?.let { " ($it apps)" } ?: ""
                        Text("Gerar lista de aplicativos$suffix")
                    }
                }
            }

            if (state.isPreparingFiles) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Calculando tamanho e integridade SHA-256...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Fila pronta (${state.sharedFiles.size})",
                    subtitle = "Total: ${formatByteSize(state.totalSharedBytes)}",
                    trailing = if (state.sharedFiles.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = onClearFiles,
                                modifier = Modifier.testTag("sender_clear_files_button")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Limpar fila")
                            }
                        }
                    } else null
                )
            }

            if (state.sharedFiles.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Nenhum arquivo selecionado ainda. Toque em \"Fotos / Vídeos\", \"Arquivos / APK\" ou gere a lista de apps acima.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(state.sharedFiles, key = { it.id }) { file ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = CategoryIcon(file.category),
                                    contentDescription = file.category.label,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${file.category.label} · ${formatByteSize(file.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onRemoveFile(file.id) },
                                modifier = Modifier.testTag("sender_remove_${file.id}")
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remover item",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (authorizedSessions.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Dispositivos autorizados (${authorizedSessions.size})",
                        subtitle = "Convites aceitos com acesso aos arquivos selecionados"
                    )
                }
                items(authorizedSessions, key = { it.token }) { session ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(session.deviceName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${session.protocol.label} · ${session.address}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = { onRevokeSession(session.token) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.testTag("revoke_session_${session.token}")
                            ) {
                                Text("Revogar")
                            }
                        }
                    }
                }
            }

            if (state.serverEvents.isNotEmpty()) {
                item { SectionHeader(title = "Atividade do servidor") }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.serverEvents.forEach { ev ->
                                Text(
                                    text = "• $ev",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("NexoLocal", text))
    Toast.makeText(context, "Link do portal e PIN copiados.", Toast.LENGTH_SHORT).show()
}

private fun buildInitialFolderUri(relativePath: String): Uri? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching {
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:$relativePath"
            )
        }.getOrNull()
    } else {
        null
    }
}
