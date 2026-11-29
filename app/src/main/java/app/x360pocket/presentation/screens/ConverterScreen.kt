package app.x360pocket.presentation.screens

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.x360pocket.domain.model.FeatureStatus
import app.x360pocket.presentation.components.FeatureCard
import app.x360pocket.presentation.components.ScreenList

@Composable
fun ConverterScreen(vm: ConverterViewModel = viewModel()) {
    val ctx = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val isoName by vm.isoName.collectAsStateWithLifecycle()
    val destUri by vm.destUri.collectAsStateWithLifecycle()
    val folderName by vm.folderName.collectAsStateWithLifecycle()
    val batch by vm.batch.collectAsStateWithLifecycle()

    val pickIso = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onIsoPicked(uri)
    }
    val pickDest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onDestinationPicked(uri)
    }
    val pickBatch = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.selectBatch(uris)
    }
    val running = state is ExtractionUiState.Running
    val ready = state is ExtractionUiState.Ready ||
        state is ExtractionUiState.Finished || state is ExtractionUiState.GodFinished ||
        state is ExtractionUiState.Cancelled || state is ExtractionUiState.BatchFinished ||
        state is ExtractionUiState.Failed && isoName != null
    fun size(bytes: Long): String = Formatter.formatFileSize(ctx, bytes)

    ScreenList("Conversor") {
        item {
            FeatureCard(
                "ISO → Pasta do jogo (XEX)",
                "Extrai a ISO preservando as pastas e o arquivo default.xex.",
                FeatureStatus.PARTIAL,
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickIso.launch(arrayOf("*/*")) }, enabled = !running) {
                    Text(if (isoName == null) "Selecionar ISO" else "ISO: $isoName")
                }
                OutlinedButton(onClick = { pickDest.launch(null) }, enabled = !running) {
                    Text(if (destUri == null) "Escolher pasta de destino" else "Destino escolhido (trocar)")
                }
                OutlinedTextField(
                    value = folderName,
                    onValueChange = vm::onFolderNameChanged,
                    label = { Text("Nome do jogo") },
                    singleLine = true,
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            when (val s = state) {
                ExtractionUiState.Idle -> Text(
                    "Selecione uma ISO de Xbox 360 para analisar.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ExtractionUiState.Analyzing -> Text("Analisando a imagem…")
                is ExtractionUiState.Ready -> SummaryText(s.summary.layout().label(), s.summary.fileCount(),
                    s.summary.directoryCount(), size(s.summary.totalBytes()), s.summary.hasDefaultXex())
                is ExtractionUiState.Running -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.stage, style = MaterialTheme.typography.titleSmall)
                    if (s.total > 0) {
                        LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                        Text("${size(s.done)} de ${size(s.total)}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (s.current.isNotEmpty()) Text(s.current, style = MaterialTheme.typography.bodySmall)
                }
                is ExtractionUiState.Finished -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Concluído: pasta '${s.folderName}'", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(
                        if (s.verified) "Todos os arquivos foram relidos e conferidos (SHA-256)."
                        else "Extraído, mas sem verificação por releitura.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    s.warnings.forEach { Text("Aviso: $it", style = MaterialTheme.typography.bodySmall) }
                }
                is ExtractionUiState.GodFinished -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Pacote GOD verificado · ${s.relative}", color = MaterialTheme.colorScheme.primary)
                    Text(size(s.bytes))
                    s.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                is ExtractionUiState.BatchFinished -> Text("${s.completed} conversão(ões) concluída(s).")
                is ExtractionUiState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                ExtractionUiState.Cancelled -> Text("Operação cancelada. Nada foi mantido no destino.")
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (running) {
                    OutlinedButton(onClick = vm::cancel) { Text("Cancelar") }
                } else {
                    Button(onClick = vm::startExtraction, enabled = ready && destUri != null) { Text("Extrair para XEX") }
                    OutlinedButton(onClick = vm::startGod, enabled = ready && destUri != null) { Text("Converter para GOD") }
                    OutlinedButton(onClick = { pickBatch.launch(arrayOf("*/*")) }) { Text("Selecionar ISOs para lote") }
                    if (batch.isNotEmpty()) {
                        Button(onClick = vm::startGodBatch, enabled = destUri != null && state != ExtractionUiState.Analyzing) {
                            Text("Converter ${batch.size} ISOs para GOD")
                        }
                    }
                }
                Text(
                    "O GOD usa espaço interno temporário e grava o pacote na pasta escolhida.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        (state as? ExtractionUiState.BatchFinished)?.results?.forEach { result -> item { Text(result) } }

    }
}

@Composable
private fun SummaryText(layout: String, files: Int, dirs: Int, total: String, hasXex: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Imagem válida: $layout", style = MaterialTheme.typography.titleSmall)
        Text("$files arquivos em $dirs pastas · $total", style = MaterialTheme.typography.bodyMedium)
        Text(
            if (hasXex) "default.xex encontrado na raiz." else "Aviso: default.xex não encontrado na raiz.",
            style = MaterialTheme.typography.bodySmall,
            color = if (hasXex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}
