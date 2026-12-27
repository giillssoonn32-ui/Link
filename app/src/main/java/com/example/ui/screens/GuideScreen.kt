package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Mouse
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.model.GuideTriageState
import com.example.model.ProbeResult
import com.example.ui.components.MessageBanner
import com.example.ui.components.SectionHeader
import com.example.ui.theme.MonoFontFamily

private data class RescueRoute(
    val title: String,
    val badge: String,
    val icon: ImageVector,
    val steps: List<String>
)

@Composable
fun GuideScreen(
    triage: GuideTriageState,
    probeResult: ProbeResult?,
    isProbing: Boolean,
    onUpdateTriage: ((GuideTriageState) -> GuideTriageState) -> Unit,
    onResetTriage: () -> Unit,
    onRunProbe: (String, String) -> Unit,
    onOpenReceive: () -> Unit,
    modifier: Modifier = Modifier
) {
    var probeHost by rememberSaveable { mutableStateOf("") }
    var probePort by rememberSaveable { mutableStateOf("8473") }

    val recommendation = computeRecommendation(triage)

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
                    title = "Guia para tela danificada",
                    subtitle = "Responda ao cenário do celular secundário para ver o melhor caminho",
                    trailing = {
                        IconButton(
                            onClick = onResetTriage,
                            modifier = Modifier.testTag("guide_reset_triage_button")
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Reiniciar perguntas")
                        }
                    }
                )
            }

            // Interactive triage questionnaire
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        TriageQuestion(
                            question = "1. A tela ainda mostra imagem?",
                            value = triage.screenLightsUp,
                            onSelect = { v -> onUpdateTriage { it.copy(screenLightsUp = v) } },
                            tagPrefix = "triage_screen"
                        )
                        TriageQuestion(
                            question = "2. O toque ainda responde em parte?",
                            value = triage.touchPartiallyWorks,
                            onSelect = { v -> onUpdateTriage { it.copy(touchPartiallyWorks = v) } },
                            tagPrefix = "triage_touch"
                        )
                        TriageQuestion(
                            question = "3. O celular está no mesmo Wi-Fi?",
                            value = triage.wifiConnected,
                            onSelect = { v -> onUpdateTriage { it.copy(wifiConnected = v) } },
                            tagPrefix = "triage_wifi"
                        )
                        TriageQuestion(
                            question = "4. Já está pareado no Bluetooth com o principal?",
                            value = triage.bluetoothPaired,
                            onSelect = { v -> onUpdateTriage { it.copy(bluetoothPaired = v) } },
                            tagPrefix = "triage_bt"
                        )
                        TriageQuestion(
                            question = "5. Depuração por Wi-Fi já estava ativada?",
                            value = triage.wirelessDebugEnabled,
                            onSelect = { v -> onUpdateTriage { it.copy(wirelessDebugEnabled = v) } },
                            tagPrefix = "triage_adb"
                        )
                    }
                }
            }

            // Dynamic Recommended Route
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    recommendation.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Column {
                                Text(
                                    text = recommendation.badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = recommendation.title,
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }

                        recommendation.steps.forEachIndexed { idx, step ->
                            Text(
                                text = "${idx + 1}. $step",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (triage.wifiConnected == true || triage.bluetoothPaired == true) {
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = onOpenReceive,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("guide_open_receive_button")
                            ) {
                                Text("Ir para Resgatar agora")
                            }
                        }
                    }
                }
            }

            // Real TCP Reachability Probe
            item {
                SectionHeader(
                    title = "Teste real de conexão (TCP Ping)",
                    subtitle = "Confirme se o IP e a porta do celular secundário respondem neste Wi-Fi"
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = probeHost,
                                onValueChange = { probeHost = it },
                                label = { Text("IP do aparelho") },
                                placeholder = { Text("192.168.0.15") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1.8f)
                                    .testTag("guide_probe_host_input")
                            )
                            OutlinedTextField(
                                value = probePort,
                                onValueChange = { probePort = it.filter { c -> c.isDigit() }.take(5) },
                                label = { Text("Porta") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("guide_probe_port_input")
                            )
                        }
                        Button(
                            onClick = { onRunProbe(probeHost, probePort) },
                            enabled = !isProbing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("guide_probe_run_button")
                        ) {
                            if (isProbing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Testando...")
                            } else {
                                Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Testar porta")
                            }
                        }

                        if (probeResult != null) {
                            MessageBanner(
                                text = probeResult.message,
                                isError = !probeResult.reachable
                            )
                        }
                    }
                }
            }

            // Extra technical playbooks
            item {
                SectionHeader(
                    title = "Alternativas técnicas",
                    subtitle = "Entenda os limites reais de segurança do Android"
                )
            }

            item {
                StaticGuideCard(
                    icon = Icons.Outlined.Mouse,
                    title = "Mouse Bluetooth (sem cabo USB/OTG)",
                    body = "Como a porta USB está amassada, um mouse Bluetooth já pareado permite clicar na tela mesmo com o touch quebrado, instalar o ResgateLink e iniciar o compartilhamento."
                )
            }
            item {
                StaticGuideCard(
                    icon = Icons.Outlined.RecordVoiceOver,
                    title = "TalkBack + Assistente de voz",
                    body = "Se o touch ainda responde mas a tela está apagada, segure os dois botões de volume por 3 segundos para ativar o TalkBack e navegar ouvindo os elementos da tela."
                )
            }
            item {
                StaticGuideCard(
                    icon = Icons.Outlined.CloudDone,
                    title = "Recuperação sem tocar no celular antigo",
                    body = "Por segurança, o Android bloqueia acesso externo sem autorização no aparelho. Se não for possível desbloqueá-lo, entre com a mesma conta Google/Samsung/Xiaomi neste celular principal para restaurar fotos (Google Fotos), arquivos (Drive) e apps (Play Store > Gerenciar)."
                )
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun TriageQuestion(
    question: String,
    value: Boolean?,
    onSelect: (Boolean) -> Unit,
    tagPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = question, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = value == true,
                onClick = { onSelect(true) },
                label = { Text("Sim") },
                modifier = Modifier.testTag("${tagPrefix}_yes")
            )
            FilterChip(
                selected = value == false,
                onClick = { onSelect(false) },
                label = { Text("Não") },
                modifier = Modifier.testTag("${tagPrefix}_no")
            )
        }
    }
}

@Composable
private fun StaticGuideCard(icon: ImageVector, title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(22.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun computeRecommendation(t: GuideTriageState): RescueRoute {
    return when {
        t.screenLightsUp == false && t.touchPartiallyWorks == false -> RescueRoute(
            title = "Recuperação por Nuvem + Diagnóstico Técnico",
            badge = "TELA TOTALMENTE INACESSÍVEL",
            icon = Icons.Outlined.CloudDone,
            steps = listOf(
                "Nenhum app pode ler arquivos de um celular bloqueado sem autorização local — isso é proteção nativa do Android.",
                "No celular principal, abra Google Fotos, Google Drive e WhatsApp com a mesma conta para resgatar backups automáticos.",
                "Na Play Store, vá em Gerenciar apps e dispositivos > Gerenciar > Não instalados para baixar seus apps antigos.",
                "Para arquivos locais nunca enviados à nuvem, será necessário um reparo temporário de tela ou assistência técnica."
            )
        )
        t.wirelessDebugEnabled == true && t.wifiConnected == true -> RescueRoute(
            title = "Depuração por Wi-Fi + ResgateLink",
            badge = "ACESSO AVANÇADO DISPONÍVEL",
            icon = Icons.Outlined.Terminal,
            steps = listOf(
                "Com um computador no mesmo Wi-Fi, conecte via 'adb connect <IP>:<PORTA>' para controlar ou espelhar a tela (scrcpy).",
                "Pelo espelhamento, instale ou abra o ResgateLink no modo Compartilhar.",
                "No celular principal, use a aba Resgatar para baixar fotos, vídeos e a lista de aplicativos."
            )
        )
        t.screenLightsUp == true && t.touchPartiallyWorks == false && t.bluetoothPaired == true -> RescueRoute(
            title = "Controlar com Mouse Bluetooth",
            badge = "MELHOR ROTA SEM USB",
            icon = Icons.Outlined.Mouse,
            steps = listOf(
                "Conecte um mouse Bluetooth ao celular secundário (funciona sem usar a porta USB amassada).",
                "Com o cursor na tela, ative o Wi-Fi e abra o ResgateLink no modo Compartilhar.",
                "Selecione Fotos/Vídeos/Arquivos e gere a lista de apps.",
                "No celular principal, abra Resgatar e digite o IP/PIN exibido."
            )
        )
        t.wifiConnected == true -> RescueRoute(
            title = "Resgate Direto por Wi-Fi LAN",
            badge = "MAIS RÁPIDO",
            icon = Icons.Outlined.Wifi,
            steps = listOf(
                "No celular secundário, abra ResgateLink > Compartilhar e toque em Iniciar Wi-Fi.",
                "Escolha suas Fotos/Vídeos, Arquivos e gere a Lista de aplicativos.",
                "No celular principal, abra Resgatar, use a descoberta automática (ou IP:8473) e digite o PIN de 4 dígitos.",
                "Se preferir, também dá para abrir http://<IP>:8473 direto no navegador."
            )
        )
        else -> RescueRoute(
            title = "Resgate por Wi-Fi ou Bluetooth Pareado",
            badge = "PASSO INICIAL",
            icon = Icons.Outlined.Wifi,
            steps = listOf(
                "Responda às perguntas acima para receber o roteiro ideal para o estado real da tela.",
                "Sempre que possível, conecte os dois celulares na mesma rede Wi-Fi (é muito mais rápido que Bluetooth para vídeos).",
                "Use o Teste de Porta abaixo para confirmar comunicação real entre os aparelhos."
            )
        )
    }
}
