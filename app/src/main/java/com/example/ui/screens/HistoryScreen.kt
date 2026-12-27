package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.TransferRecord
import com.example.model.FileCategory
import com.example.model.TransferStatus
import com.example.model.formatByteSize
import com.example.ui.components.CategoryIcon
import com.example.ui.components.IllustratedEmptyCard
import com.example.ui.components.MessageBanner
import com.example.ui.components.SectionHeader
import com.example.ui.theme.MonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    records: List<TransferRecord>,
    appsReportError: String?,
    onOpenAppsReport: (String) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var filterCategory by remember { mutableStateOf<FileCategory?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    val importAppsJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onOpenAppsReport(uri.toString())
    }

    val completedCount = remember(records) {
        records.count { it.status == TransferStatus.COMPLETED.name }
    }
    val totalBytes = remember(records) {
        records.filter { it.status == TransferStatus.COMPLETED.name }.sumOf { it.sizeBytes }
    }
    val filtered = remember(records, filterCategory) {
        records.filter { rec ->
            filterCategory == null || rec.category == filterCategory?.name
        }
    }
    val formatter = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Limpar histórico local?") },
            text = { Text("Isso remove apenas o registro das transferências no app. Os arquivos já salvos em Fotos, Vídeos ou Downloads não serão apagados.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        showClearDialog = false
                    },
                    modifier = Modifier.testTag("history_confirm_clear_button")
                ) {
                    Text("Limpar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancelar") }
            }
        )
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
                    title = "Histórico de resgates",
                    subtitle = "Registros salvos localmente no aparelho",
                    trailing = if (records.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { showClearDialog = true },
                                modifier = Modifier.testTag("history_clear_all_button")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Limpar histórico")
                            }
                        }
                    } else null
                )
            }

            if (appsReportError != null) {
                item { MessageBanner(text = appsReportError, isError = true) }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatTile(
                        label = "Concluídos",
                        value = completedCount.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    StatTile(
                        label = "Recuperado",
                        value = formatByteSize(totalBytes),
                        modifier = Modifier.weight(1f)
                    )
                    StatTile(
                        label = "Registros",
                        value = records.size.toString(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                OutlinedButton(
                    onClick = { importAppsJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("history_import_apps_json_button")
                ) {
                    Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Abrir lista de apps recuperada (.json)")
                }
            }

            if (records.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = filterCategory == null,
                                onClick = { filterCategory = null },
                                label = { Text("Todos") }
                            )
                        }
                        items(FileCategory.entries) { cat ->
                            val count = records.count { it.category == cat.name }
                            if (count > 0) {
                                FilterChip(
                                    selected = filterCategory == cat,
                                    onClick = { filterCategory = cat },
                                    label = { Text("${cat.label} ($count)") }
                                )
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    IllustratedEmptyCard(
                        drawableRes = R.drawable.img_empty_devices_1798337282435,
                        title = "Nenhum resgate registrado ainda",
                        description = "Quando você baixar fotos, vídeos, documentos ou a lista de apps do celular secundário, tudo aparecerá aqui com verificação SHA-256."
                    )
                }
            } else {
                items(filtered, key = { it.id }) { rec ->
                    val ok = rec.status == TransferStatus.COMPLETED.name
                    val category = FileCategory.entries.firstOrNull { it.name == rec.category } ?: FileCategory.DOCUMENT
                    val canOpen = ok && rec.savedUri.isNotBlank()

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canOpen) {
                                if (category == FileCategory.APP_LIST) {
                                    onOpenAppsReport(rec.savedUri)
                                } else {
                                    openSavedUri(context, rec.savedUri, category)
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(
                                        if (ok) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                                        RoundedCornerShape(10.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = CategoryIcon(category),
                                    contentDescription = category.label,
                                    tint = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = rec.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (ok && rec.sha256Verified) {
                                        Icon(
                                            Icons.Outlined.Verified,
                                            contentDescription = "Integridade verificada",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${formatByteSize(rec.sizeBytes)} · ${if (rec.protocol == "WIFI") "Wi-Fi" else "BT"} · ${formatter.format(Date(rec.timestamp))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (ok) "Origem: ${rec.peerName}" else rec.errorMessage.ifBlank { "Falha na transferência" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (canOpen) {
                                IconButton(
                                    onClick = {
                                        if (category == FileCategory.APP_LIST) {
                                            onOpenAppsReport(rec.savedUri)
                                        } else {
                                            openSavedUri(context, rec.savedUri, category)
                                        }
                                    },
                                    modifier = Modifier.testTag("history_open_${rec.id}")
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.OpenInNew,
                                        contentDescription = if (category == FileCategory.APP_LIST) "Ver lista de apps" else "Abrir arquivo",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                    contentDescription = if (ok) "Concluído" else "Falhou",
                                    tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteRecord(rec.id) },
                                modifier = Modifier.testTag("history_delete_${rec.id}")
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Excluir registro",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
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

private fun openSavedUri(context: Context, uriString: String, category: FileCategory) {
    val mime = when (category) {
        FileCategory.PHOTO -> "image/*"
        FileCategory.VIDEO -> "video/*"
        FileCategory.APK -> "application/vnd.android.package-archive"
        else -> "*/*"
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(uriString), mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "Arquivo salvo em ResgateLink. Abra pelo Gerenciador de Arquivos.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
