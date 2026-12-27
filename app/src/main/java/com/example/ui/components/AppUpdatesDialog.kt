package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.model.DeviceRadioStatus
import com.example.network.AppUpdateChecker
import com.example.network.UpdateCheckResult
import com.example.network.UpdateCheckStatus
import com.example.ui.theme.MonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppUpdatesDialog(
    updateState: UpdateCheckResult,
    sourceUrl: String,
    radioStatus: DeviceRadioStatus,
    requirePinEnabled: Boolean,
    onCheckUpdates: () -> Unit,
    onSaveSourceUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var showSourceEditor by rememberSaveable { mutableStateOf(false) }
    var draftUrl by rememberSaveable(sourceUrl) { mutableStateOf(sourceUrl) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .testTag("app_updates_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Atualizações e Android",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Versão instalada: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Current update check status card
                Surface(
                    color = when (updateState.status) {
                        UpdateCheckStatus.UPDATE_AVAILABLE -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        UpdateCheckStatus.ERROR -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val headline = when (updateState.status) {
                            UpdateCheckStatus.IDLE -> "Toque em \"Verificar atualizações\" para consultar a versão mais recente."
                            UpdateCheckStatus.CHECKING -> "Consultando atualizações..."
                            UpdateCheckStatus.UPDATE_AVAILABLE -> updateState.message
                            UpdateCheckStatus.UP_TO_DATE -> updateState.message
                            UpdateCheckStatus.ERROR -> updateState.message
                        }
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (updateState.status == UpdateCheckStatus.ERROR) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (!updateState.releaseNotes.isNullOrBlank()) {
                            Text(
                                text = updateState.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        updateState.checkedAtMillis?.let { ts ->
                            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ts))
                            Text(
                                text = "Última verificação: $fmt",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Action buttons
                Button(
                    onClick = onCheckUpdates,
                    enabled = updateState.status != UpdateCheckStatus.CHECKING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("updates_check_button")
                ) {
                    if (updateState.status == UpdateCheckStatus.CHECKING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Verificando...")
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Verificar atualizações")
                    }
                }

                val targetOpenUrl = if (updateState.status == UpdateCheckStatus.UPDATE_AVAILABLE && !updateState.releaseUrl.isNullOrBlank()) {
                    updateState.releaseUrl
                } else {
                    AppUpdateChecker.DEFAULT_ACTIONS_URL
                }
                OutlinedButton(
                    onClick = { openUrlInBrowser(context, targetOpenUrl) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("updates_open_browser_button")
                ) {
                    Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (updateState.status == UpdateCheckStatus.UPDATE_AVAILABLE) {
                            "Baixar ${updateState.latestVersion.orEmpty()} no navegador"
                        } else {
                            "Abrir downloads (GitHub)"
                        }
                    )
                }

                // Android compatibility summary
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Compatibilidade deste aparelho",
                            style = MaterialTheme.typography.titleSmall
                        )
                        CompatRow(
                            ok = true,
                            label = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MODEL}"
                        )
                        CompatRow(
                            ok = true,
                            label = "Pastas seguras (SAF): compatível sem permissões invasivas"
                        )
                        CompatRow(
                            ok = radioStatus.hasBluetoothConnectPermission || Build.VERSION.SDK_INT < Build.VERSION_CODES.S,
                            label = if (radioStatus.hasBluetoothConnectPermission || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                "Bluetooth próximo: permissão liberada"
                            } else {
                                "Bluetooth próximo: conceda permissão na aba Resgatar ou Compartilhar"
                            }
                        )
                        CompatRow(
                            ok = radioStatus.isWifiConnected,
                            label = if (radioStatus.isWifiConnected) {
                                "Wi-Fi LAN conectado (${radioStatus.localWifiIp.orEmpty()})"
                            } else {
                                "Wi-Fi desconectado (conecte para usar varredura rápida)"
                            }
                        )
                        CompatRow(
                            ok = requirePinEnabled,
                            label = if (requirePinEnabled) {
                                "Proteção extra: PIN pessoal exigido após o aceite"
                            } else {
                                "Proteção extra por PIN após o aceite está desativada"
                            }
                        )
                    }
                }

                TextButton(
                    onClick = { showSourceEditor = !showSourceEditor },
                    modifier = Modifier.testTag("updates_toggle_source_button")
                ) {
                    Text(if (showSourceEditor) "Ocultar origem das atualizações" else "Configurar endereço de atualização")
                }

                if (showSourceEditor) {
                    OutlinedTextField(
                        value = draftUrl,
                        onValueChange = { draftUrl = it },
                        label = { Text("URL do repositório / releases") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("updates_source_url_input")
                    )
                    OutlinedButton(
                        onClick = {
                            onSaveSourceUrl(draftUrl.trim())
                            showSourceEditor = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("updates_save_source_button")
                    ) {
                        Text("Salvar endereço")
                    }
                }

                Text(
                    text = "Por segurança do Android, a instalação da nova versão é sempre aberta no navegador oficial para você confirmar manualmente.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("updates_close_button")
                ) {
                    Text("Fechar")
                }
            }
        }
    }
}

@Composable
private fun CompatRow(ok: Boolean, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun openUrlInBrowser(context: Context, rawUrl: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl))
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "Não foi possível abrir o navegador.", Toast.LENGTH_SHORT).show()
    }
}
