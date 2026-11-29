package app.x360pocket.presentation.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.x360pocket.hub.FtpProfile
import app.x360pocket.presentation.components.EmptyState
import app.x360pocket.presentation.components.ScreenList
import app.x360pocket.transfer.EntryInfo
import app.x360pocket.transfer.JobSnapshot
import app.x360pocket.transfer.JobState
import app.x360pocket.transfer.ItemState

private fun stateLabel(s: JobState) = when (s) {
    JobState.QUEUED -> "Na fila"
    JobState.PLANNING -> "Listando arquivos"
    JobState.RUNNING -> "Transferindo"
    JobState.PAUSED -> "Pausado"
    JobState.COMPLETED -> "Concluído"
    JobState.COMPLETED_WITH_ERRORS -> "Concluído com problemas"
    JobState.FAILED -> "Falhou"
    JobState.CANCELLED -> "Cancelado"
}

/** Opções que valem para os próximos trabalhos criados. */
@Composable
private fun OptionsRow(vm: TransferViewModel) {
    val overwrite by vm.overwrite.collectAsStateWithLifecycle()
    val hash by vm.hashVerify.collectAsStateWithLifecycle()
    val parallel by vm.parallelism.collectAsStateWithLifecycle()
    Column {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Transferências simultâneas: $parallel")
            TextButton(enabled = parallel > 1, onClick = { vm.setParallelism(parallel - 1) }) { Text("Diminuir") }
            TextButton(enabled = parallel < 4, onClick = { vm.setParallelism(parallel + 1) }) { Text("Aumentar") }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = overwrite, onCheckedChange = vm::setOverwrite)
            Text("Substituir arquivos que já existem (só depois da cópia nova estar completa)", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = hash, onCheckedChange = vm::setHashVerify)
            Text("Conferir conteúdo por SHA-256 quando possível (mais lento; FTP só confere tamanho)", style = MaterialTheme.typography.bodySmall)
        }
        if (!overwrite) {
            Text(
                "Padrão: arquivos que já existem com o mesmo tamanho são pulados (o conteúdo não é comparado); com tamanho diferente, o item falha sem sobrescrever.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Painel compartilhado: todos os trabalhos da fila, do mais novo ao mais antigo. */
fun LazyListScope.queueSection(vm: TransferViewModel, jobs: List<JobSnapshot>, ctx: android.content.Context) {
    item { Text("Fila de transferências", style = MaterialTheme.typography.titleMedium) }
    if (jobs.isEmpty()) {
        item { EmptyState("Nenhuma transferência ainda.") }
        return
    }
    items(jobs.reversed(), key = { it.id }) { j ->
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(j.label, style = MaterialTheme.typography.titleSmall)
                Text(stateLabel(j.state), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (j.state == JobState.RUNNING || j.state == JobState.PAUSED) {
                    if (j.totalBytes > 0) {
                        LinearProgressIndicator(progress = { (j.doneBytes.toFloat() / j.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        "${Formatter.formatFileSize(ctx, j.doneBytes)} de ${Formatter.formatFileSize(ctx, j.totalBytes)} · ${j.doneItems + j.skippedItems}/${j.totalItems} arquivos",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    j.currentItem?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (j.bytesPerSecond > 0) {
                        val eta = if (j.remainingSeconds >= 0) " · ~${j.remainingSeconds} s restantes" else ""
                        Text("${Formatter.formatFileSize(ctx, j.bytesPerSecond)}/s$eta", style = MaterialTheme.typography.bodySmall)
                    }
                }
                j.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                j.warnings.forEach { Text("Aviso: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (j.failedItems > 0) {
                    Text("${j.failedItems} arquivo(s) com falha.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { vm.showDetails(j.id) }) { Text("Ver arquivos e falhas") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (j.state) {
                        JobState.QUEUED, JobState.PLANNING, JobState.RUNNING -> {
                            OutlinedButton(onClick = { vm.pause(j.id) }) { Text("Pausar") }
                            OutlinedButton(onClick = { vm.cancel(j.id) }) { Text("Cancelar") }
                        }
                        JobState.PAUSED -> {
                            Button(onClick = { vm.resume(j.id) }) { Text("Retomar") }
                            OutlinedButton(onClick = { vm.cancel(j.id) }) { Text("Cancelar") }
                        }
                        JobState.COMPLETED_WITH_ERRORS, JobState.FAILED ->
                            OutlinedButton(onClick = { vm.retryFailed(j.id) }) { Text("Tentar de novo os que falharam") }
                        else -> {}
                    }
                }
            }
        }
    }
}

@Composable
fun FtpScreen(vm: TransferViewModel) {
    val ctx = LocalContext.current
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val browse by vm.browse.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<FtpProfile?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<EntryInfo?>(null) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.upload(uri, false)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.upload(uri, true)
    }
    val pickDest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val e = pendingDownload
        if (uri != null && e != null) vm.download(e, uri)
        pendingDownload = null
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) vm.exportSettings(it)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) vm.importSettings(it)
    }

    ScreenList("FTP") {
        item {
            Text(
                "Use uma rede local confiável. O FTP transmite a senha e os arquivos sem criptografia.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        notice?.let { n ->
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(n, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = vm::dismissNotice) { Text("OK") }
                }
            }
        }
        val current = browse.profile
        if (current == null) {
            item { Text("Consoles salvos", style = MaterialTheme.typography.titleMedium) }
            if (profiles.isEmpty()) item { EmptyState("Nenhum console salvo. Toque em \"Adicionar console\".") }
            items(profiles, key = { it.id }) { p ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { vm.open(p) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleSmall)
                        Text("${p.user}@${p.host}:${p.port}${p.basePath}", style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { vm.open(p) }) { Text("Abrir") }
                            TextButton(onClick = { editing = p }) { Text("Editar") }
                            TextButton(onClick = { vm.deleteProfile(p.id) }) { Text("Remover") }
                        }
                        TextButton(onClick = { vm.testProfile(p) }) { Text("Testar conexão") }
                    }
                }
            }
            item { Button(onClick = { creating = true }) { Text("Adicionar console") } }
            item { OutlinedButton(onClick = { backup.launch("set360x-configuracoes.json") }) { Text("Exportar configurações") } }
            item { OutlinedButton(onClick = { restore.launch(arrayOf("application/json", "text/plain")) }) { Text("Restaurar configurações") } }
        } else {
            item { Text("${current.name} — /${browse.path}", style = MaterialTheme.typography.titleMedium) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::closeBrowser) { Text("Trocar") }
                    OutlinedButton(onClick = vm::up, enabled = browse.path.isNotEmpty()) { Text("Subir") }
                    OutlinedButton(onClick = vm::reload) { Text("Atualizar") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text("Enviar arquivo") }
                    Button(onClick = { pickFolder.launch(null) }) { Text("Enviar pasta") }
                }
            }
            item { OptionsRow(vm) }
            if (browse.loading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            browse.error?.let { err -> item { Text(err, color = MaterialTheme.colorScheme.error) } }
            browse.warnings.forEach { w -> item { Text("Aviso: $w", style = MaterialTheme.typography.bodySmall) } }
            if (!browse.loading && browse.error == null && browse.entries.isEmpty()) item { EmptyState("Pasta vazia.") }
            items(browse.entries, key = { it.name() }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = e.isDirectory) { vm.enter(e.name()) }.padding(vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text((if (e.isDirectory) "📁 " else "") + e.name(), style = MaterialTheme.typography.bodyLarge)
                        if (!e.isDirectory) Text(Formatter.formatFileSize(ctx, e.size()), style = MaterialTheme.typography.bodySmall)
                    }
                    Column {
                        vm.savedDownload()?.let { saved ->
                            TextButton(onClick = { vm.download(e, saved) }) { Text("Baixar no destino salvo") }
                        }
                        TextButton(onClick = { pendingDownload = e; pickDest.launch(null) }) { Text("Escolher destino") }
                    }
                }
            }
        }
        queueSection(vm, jobs, ctx)
    }

    TransferDialogs(vm)
    if (creating || editing != null) {
        ProfileDialog(
            initial = editing,
            onDismiss = { creating = false; editing = null },
            onSave = { p, pw -> vm.saveProfile(p, pw); creating = false; editing = null },
        )
    }
}

@Composable
private fun ProfileDialog(initial: FtpProfile?, onDismiss: () -> Unit, onSave: (FtpProfile, String?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "Meu Xbox 360") }
    var host by rememberSaveable { mutableStateOf(initial?.host ?: "") }
    var port by rememberSaveable { mutableStateOf((initial?.port ?: 21).toString()) }
    var user by rememberSaveable { mutableStateOf(initial?.user ?: "xbox") }
    var password by rememberSaveable { mutableStateOf("") }
    var base by rememberSaveable { mutableStateOf(initial?.basePath ?: "") }
    var overwrite by rememberSaveable { mutableStateOf(initial?.overwrite ?: false) }
    var verify by rememberSaveable { mutableStateOf(initial?.verifyHash ?: false) }
    var rememberFolder by rememberSaveable { mutableStateOf(initial?.rememberDownloadFolder ?: false) }
    val portNum = port.toIntOrNull()
    val valid = name.isNotBlank() && host.isNotBlank() && portNum != null && portNum in 1..65535
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Novo console" else "Editar console") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                OutlinedTextField(host, { host = it.trim() }, label = { Text("IP do console") }, singleLine = true)
                OutlinedTextField(port, { port = it }, label = { Text("Porta") }, singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text("Usuário") }, singleLine = true)
                OutlinedTextField(
                    password, { password = it },
                    label = { Text(if (initial == null) "Senha" else "Senha (vazio mantém a atual)") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(base, { base = it }, label = { Text("Pasta inicial (ex.: /Hdd1)") }, singleLine = true)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(overwrite, { overwrite = it })
                    Text("Permitir substituir arquivos")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(verify, { verify = it })
                    Text("Preferir verificação SHA-256")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(rememberFolder, { rememberFolder = it })
                    Text("Lembrar a pasta de download para este console")
                }
                Text("A senha é guardada cifrada no Android Keystore e nunca aparece em logs.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val p = FtpProfile(
                        id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                        name = name.trim(), host = host, port = portNum ?: 21, user = user, basePath = base.trim(),
                        overwrite = overwrite, verifyHash = verify, rememberDownloadFolder = rememberFolder,
                        downloadFolder = initial?.downloadFolder?.takeIf { rememberFolder },
                    )
                    onSave(p, if (password.isEmpty() && initial != null) null else password)
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Copiar arquivos/pastas entre armazenamentos que o Android enxerga (interno, cartão SD, USB). */
@Composable
fun StorageScreen(vm: TransferViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    var src by remember { mutableStateOf<Uri?>(null) }
    var srcIsFolder by remember { mutableStateOf(true) }
    var dest by remember { mutableStateOf<Uri?>(null) }

    val pickSrcFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) { src = uri; srcIsFolder = false }
    }
    val pickSrcFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) { src = uri; srcIsFolder = true }
    }
    val pickDest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) dest = uri
    }

    ScreenList("Armazenamento do celular") {
        item { OutlinedButton(onClick = onBack) { Text("Voltar") } }
        item {
            Text(
                "Escolha as pastas no seletor do Android. Ao retomar, o app preserva os arquivos concluídos. Alguns destinos exigem recomeçar o arquivo parcial.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        notice?.let { n ->
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(n, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::dismissNotice) { Text("OK") }
                }
            }
        }
        item { Text("Origem: ${src?.lastPathSegment ?: "nenhuma"}", style = MaterialTheme.typography.bodyMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickSrcFile.launch(arrayOf("*/*")) }) { Text("Escolher arquivo") }
                OutlinedButton(onClick = { pickSrcFolder.launch(null) }) { Text("Escolher pasta") }
            }
        }
        item { Text("Destino: ${dest?.lastPathSegment ?: "nenhum"}", style = MaterialTheme.typography.bodyMedium) }
        item { OutlinedButton(onClick = { pickDest.launch(null) }) { Text("Escolher pasta de destino") } }
        item { OptionsRow(vm) }
        item {
            Button(
                enabled = src != null && dest != null && !preparing,
                onClick = { vm.copyLocal(src!!, srcIsFolder, dest!!) },
            ) { Text("Copiar") }
        }
        queueSection(vm, jobs, ctx)
    }
    TransferDialogs(vm)
}

@Composable
fun TransferDialogs(vm: TransferViewModel) {
    val preview by vm.preview.collectAsStateWithLifecycle()
    val details by vm.details.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.confirmPreview()
    }
    preview?.let { p ->
        val tooSmall = p.freeBytes() >= 0 && p.conflicts() == 0 && p.bytes() > p.freeBytes()
        AlertDialog(
            onDismissRequest = vm::dismissPreview,
            title = { Text("Revisar transferência") },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { Text("Origem · ${p.source()}") }
                    item { Text("Destino · ${p.destination()}") }
                    item { Text("${p.files()} arquivo(s) · ${Formatter.formatFileSize(ctx, p.bytes())}") }
                    if (p.unknownSizes() > 0) item { Text("${p.unknownSizes()} arquivo(s) têm tamanho desconhecido.") }
                    if (p.invalidItems() > 0) item { Text("${p.invalidItems()} item(ns) inválido(s).") }
                    item {
                        Text(if (p.freeBytes() < 0) "Espaço livre não informado pelo destino."
                            else "Espaço livre · ${Formatter.formatFileSize(ctx, p.freeBytes())}")
                    }
                    if (tooSmall) item { Text("Espaço insuficiente no destino.", color = MaterialTheme.colorScheme.error) }
                    item { Text("${p.conflicts()} conflito(s) de nome") }
                    items(p.examples()) { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(enabled = !tooSmall, onClick = {
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                        ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED &&
                        !ctx.getSharedPreferences("transfer_settings", 0).getBoolean("notificationsAsked", false)
                    ) {
                        ctx.getSharedPreferences("transfer_settings", 0).edit().putBoolean("notificationsAsked", true).apply()
                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else vm.confirmPreview()
                }) { Text("Adicionar à fila") }
            },
            dismissButton = { TextButton(onClick = vm::dismissPreview) { Text("Voltar") } },
        )
    }
    details?.let { job ->
        AlertDialog(
            onDismissRequest = vm::dismissDetails,
            title = { Text(job.label) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { Text(stateLabel(job.state)) }
                    job.message?.let { item { Text(it) } }
                    items(job.items.sortedBy { it.state != ItemState.FAILED }) { file ->
                        Text(file.path, style = MaterialTheme.typography.titleSmall)
                        val state = when (file.state) {
                            ItemState.PENDING -> "Pendente"
                            ItemState.RUNNING -> "Transferindo"
                            ItemState.DONE -> "Concluído"
                            ItemState.SKIPPED -> "Ignorado"
                            ItemState.FAILED -> "Falhou"
                            ItemState.CANCELLED -> "Cancelado"
                        }
                        Text(listOfNotNull(state, file.message).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissDetails) { Text("Fechar") } },
            dismissButton = if (job.state == JobState.FAILED || job.failedItems > 0 && job.state.isTerminal) {
                { TextButton(onClick = { vm.retryFailed(job.id); vm.dismissDetails() }) { Text("Repetir falhas") } }
            } else null,
        )
    }
}
