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
    ScreenList("X360 Pocket Tools") {
        item { Text("Acesso rápido", style = MaterialTheme.typography.titleMedium) }
        item {
            FeatureCard(
                "Conversor", "ISO → pasta do jogo (XEX) em teste; ISO → GOD ainda não.",
                FeatureStatus.PARTIAL, onClick = { onOpen(Destination.Converter) },
            )
        }
        item {
            FeatureCard(
                "FTP", "Perfis, navegação, envio/download de pastas e fila com pausa/retomada. Núcleo testado na JVM; app não compilado; sem teste em console.",
                FeatureStatus.PARTIAL, onClick = { onOpen(Destination.Ftp) },
            )
        }
        item {
            FeatureCard(
                "Dispositivos USB / FATX", "Leitura de HDs e pendrives do Xbox 360.",
                FeatureStatus.NOT_IMPLEMENTED, onClick = { onOpen(Destination.Files) },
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
fun FilesScreen(onOpenContentManager: () -> Unit, onOpenStorage: () -> Unit) {
    ScreenList("Arquivos") {
        item {
            FeatureCard(
                "Gerenciador de Conteúdo",
                "Varre Content/0000000000000000, identifica jogos, DLCs, atualizações e outros pacotes pelos metadados STFS, e copia pacotes com verificação SHA-256. Testado só na JVM; o app Android não foi compilado.",
                FeatureStatus.PARTIAL,
                onClick = onOpenContentManager,
            )
        }
        item {
            FeatureCard(
                "Armazenamento do celular",
                "Copia arquivos e pastas inteiras entre interno, cartão SD e USB visível ao Android (seletor do sistema), pela fila de transferências. Escrito, não compilado nem testado em aparelho.",
                FeatureStatus.PARTIAL,
                onClick = onOpenStorage,
            )
        }
        item {
            FeatureCard(
                "USB / FATX",
                "Existe apenas o parser do superbloco FATX/XTAF (testes escritos, ainda não executados). Sem acesso ao dispositivo.",
                FeatureStatus.PARTIAL,
            )
        }
    }
}

@Composable
fun HistoryScreen(vm: HistoryViewModel = viewModel()) {
    val ops by vm.operations.collectAsStateWithLifecycle()
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    ScreenList("Histórico e configurações") {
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
}

private fun labelType(name: String): String =
    runCatching { OperationType.valueOf(name).label }.getOrDefault(name)

private fun labelStatus(name: String): String =
    runCatching { OperationStatus.valueOf(name).label }.getOrDefault(name)
