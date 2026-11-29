package app.x360pocket.presentation.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile
import app.x360pocket.X360Application
import app.x360pocket.presentation.components.ScreenList
import app.x360pocket.storage.SafEndpoint
import app.x360pocket.transfer.DiagnosticReport
import app.x360pocket.transfer.FileAudit
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.util.function.BooleanSupplier

@Composable
fun ToolsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as X360Application
    val scope = rememberCoroutineScope()
    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    var target by rememberSaveable { mutableStateOf<Uri?>(null) }
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var expected by rememberSaveable { mutableStateOf("") }
    var report by remember { mutableStateOf("") }
    var candidates by remember { mutableStateOf<List<File>>(emptyList()) }
    var running by remember { mutableStateOf<Job?>(null) }

    fun run(work: suspend () -> String) {
        if (running != null) return
        report = "Processando…"
        running = scope.launch {
            try {
                report = work()
            } catch (failure: CancellationException) {
                report = "Operação cancelada."
                throw failure
            } catch (failure: Exception) {
                report = failure.message ?: "Falha na operação."
            } finally {
                running = null
            }
        }
    }

    suspend fun audit(work: (BooleanSupplier) -> String) = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        work(BooleanSupplier { job?.isActive != true })
    }

    fun endpoint(uri: Uri, folder: Boolean): SafEndpoint {
        val doc = if (folder) DocumentFile.fromTreeUri(app, uri) else DocumentFile.fromSingleUri(app, uri)
        return SafEndpoint(app, doc ?: throw IOException("Armazenamento inacessível."), if (folder) "Pasta" else "Arquivo")
    }

    val pickSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { source = it ?: source }
    val pickTarget = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { target = it ?: target }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file = it ?: file }
    val saveReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) run {
            withContext(Dispatchers.IO) {
                val hub = app.transferHub
                val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                val content = DiagnosticReport.render(version, "Android ${android.os.Build.VERSION.SDK_INT}",
                    hub.jobs.value.mapNotNull { hub.queue.snapshot(it.id) })
                app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                    ?: throw IOException("Não foi possível gravar o relatório.")
            }
            "Diagnóstico salvo."
        }
    }

    ScreenList("Ferramentas") {
        item { OutlinedButton(onClick = onBack) { Text("Voltar") } }
        item { OutlinedButton(enabled = running == null, onClick = { pickSource.launch(null) }) {
            Text(if (source == null) "Escolher biblioteca" else "Trocar biblioteca")
        } }
        item { OutlinedButton(enabled = running == null, onClick = { pickTarget.launch(null) }) {
            Text(if (target == null) "Escolher destino" else "Trocar destino")
        } }
        listOf(false, true).forEach { verify ->
            item { OutlinedButton(enabled = running == null && source != null && target != null, onClick = {
                val left = source ?: return@OutlinedButton
                val right = target ?: return@OutlinedButton
                run { audit { FileAudit.compare(endpoint(left, true), endpoint(right, true), verify, it) } }
            }) { Text(if (verify) "Conferir pastas por SHA-256" else "Comparar pastas") } }
        }
        item { OutlinedButton(enabled = running == null && source != null, onClick = {
            val uri = source ?: return@OutlinedButton
            run { audit { FileAudit.duplicates(endpoint(uri, true), it) } }
        }) { Text("Encontrar duplicados") } }
        item { OutlinedButton(enabled = running == null, onClick = { pickFile.launch(arrayOf("*/*")) }) {
            Text(if (file == null) "Escolher arquivo para verificar" else "Trocar arquivo")
        } }
        item { OutlinedTextField(expected, { expected = it }, label = { Text("SHA-256 esperado (opcional)") }, singleLine = true) }
        item { OutlinedButton(enabled = running == null && file != null, onClick = {
            val uri = file ?: return@OutlinedButton
            val hash = expected.trim()
            run {
                require(hash.isEmpty() || hash.matches(Regex("[0-9a-fA-F]{64}"))) { "Informe 64 caracteres hexadecimais." }
                val actual = audit { FileAudit.sha256(endpoint(uri, false), "", it) }
                when {
                    hash.isEmpty() -> actual
                    hash.equals(actual, ignoreCase = true) -> "$actual\nO SHA-256 confere."
                    else -> "$actual\nO SHA-256 diverge."
                }
            }
        }) { Text("Verificar arquivo") } }
        item { OutlinedButton(enabled = running == null, onClick = { saveReport.launch("set360x-diagnostico.txt") }) {
            Text("Exportar diagnóstico")
        } }
        item { OutlinedButton(enabled = running == null, onClick = {
            run {
                val (files, bytes) = withContext(Dispatchers.IO) {
                    val files = app.abandonedGodStages()
                    files to files.sumOf { dir -> dir.walkTopDown().filter(File::isFile).sumOf(File::length) }
                }
                candidates = files
                "${files.size} temporário(s) abandonado(s) · ${Formatter.formatFileSize(ctx, bytes)}"
            }
        }) { Text("Inspecionar temporários GOD") } }
        if (running != null) item { TextButton(onClick = { running?.cancel() }) { Text("Cancelar") } }
        if (report.isNotEmpty()) items(report.lines()) { Text(it) }
    }
    if (candidates.isNotEmpty()) AlertDialog(
        onDismissRequest = { candidates = emptyList() },
        title = { Text("Limpar temporários GOD") },
        text = { Text("Remover ${candidates.size} pasta(s) de conversões anteriores?") },
        confirmButton = { TextButton(onClick = {
            val selected = candidates.toSet()
            candidates = emptyList()
            run {
                val removed = withContext(Dispatchers.IO) {
                    app.abandonedGodStages().count { it in selected && it.deleteRecursively() }
                }
                "$removed temporário(s) removido(s)."
            }
        }) { Text("Remover temporários") } },
        dismissButton = { TextButton(onClick = { candidates = emptyList() }) { Text("Voltar") } },
    )
}
