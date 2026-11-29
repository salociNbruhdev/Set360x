package app.x360pocket.presentation.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.x360pocket.domain.model.FeatureStatus
import app.x360pocket.domain.model.OperationStatus
import app.x360pocket.domain.model.OperationType
import app.x360pocket.presentation.components.EmptyState
import app.x360pocket.presentation.components.FeatureCard
import app.x360pocket.presentation.components.ScreenList
import app.x360pocket.presentation.navigation.Destination
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(onOpen: (Destination) -> Unit, vm: HistoryViewModel = viewModel()) {
    val ops by vm.operations.collectAsStateWithLifecycle()
    ScreenList("Set360x") {
        item { Text("Acesso rápido", style = MaterialTheme.typography.titleMedium) }
        item {
            FeatureCard(
                "Conversor", "Analisa a ISO e extrai os arquivos do jogo para uma pasta XEX.",
                FeatureStatus.PARTIAL, onClick = { onOpen(Destination.Converter) },
            )
        }
        item {
            FeatureCard(
                "FTP", "Salva perfis, navega pelas pastas do console e enfileira envios e downloads.",
                FeatureStatus.PARTIAL, onClick = { onOpen(Destination.Ftp) },
            )
        }
        item { Text("Última operação", style = MaterialTheme.typography.titleMedium) }
        item {
            val last = ops.firstOrNull()
            if (last == null) {
                EmptyState("Nenhuma operação registrada ainda.")
            } else {
                Text(
                    "${labelType(last.type)} — ${labelStatus(last.status)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
fun FilesScreen(onOpenContentManager: () -> Unit, onOpenStorage: () -> Unit, onOpenTools: () -> Unit) {
    ScreenList("Arquivos") {
        item {
            FeatureCard(
                "Gerenciador de Conteúdo",
                "Identifica jogos, DLCs e atualizações pelos metadados STFS e copia pacotes com verificação SHA-256.",
                FeatureStatus.PARTIAL,
                onClick = onOpenContentManager,
            )
        }
        item {
            FeatureCard(
                "Armazenamento do celular",
                "Enfileira cópias de arquivos e pastas entre o armazenamento interno, cartões SD e mídias reconhecidas pelo Android.",
                FeatureStatus.PARTIAL,
                onClick = onOpenStorage,
            )
        }
        item { OutlinedButton(onClick = onOpenTools) { Text("Ferramentas de arquivos") } }
    }
}

@Composable
fun HistoryScreen(transfers: TransferViewModel, vm: HistoryViewModel = viewModel()) {
    val jobs by transfers.jobs.collectAsStateWithLifecycle()
    val notice by transfers.notice.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ops by vm.operations.collectAsStateWithLifecycle()
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    ScreenList("Histórico") {
        notice?.let { message ->
            item {
                Text(message)
                OutlinedButton(onClick = transfers::dismissNotice) { Text("OK") }
            }
        }
        queueSection(transfers, jobs, ctx)
        item { Text("Outras operações", style = MaterialTheme.typography.titleMedium) }
        if (ops.isEmpty()) {
            item { EmptyState("Nenhuma operação registrada ainda.") }
        } else {
            items(ops, key = { it.id }) { op ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(op.title, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${labelType(op.type)} · ${labelStatus(op.status)} · ${fmt.format(Date(op.startedAt))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    op.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item { OutlinedButton(onClick = vm::clear) { Text("Limpar histórico") } }
        }
        item {
            Text(
                "Todo o processamento é local. O app não envia arquivos nem telemetria.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    TransferDialogs(transfers)
}

private fun labelType(name: String): String =
    runCatching { OperationType.valueOf(name).label }.getOrDefault(name)

private fun labelStatus(name: String): String =
    runCatching { OperationStatus.valueOf(name).label }.getOrDefault(name)
