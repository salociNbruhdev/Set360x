package app.x360pocket.presentation.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.x360pocket.content.Category
import app.x360pocket.content.ContentIndex
import app.x360pocket.content.ContentItem
import app.x360pocket.content.GameEntry
import app.x360pocket.content.IdState
import app.x360pocket.content.ImportPlan
import app.x360pocket.content.StfsHeader
import app.x360pocket.presentation.components.EmptyState
import app.x360pocket.presentation.components.ScreenList
import java.text.DateFormat
import java.util.Date

@Composable
fun ContentManagerScreen(vm: ContentViewModel, onOpenGame: (String) -> Unit) {
    val ctx = LocalContext.current
    val games by vm.games.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val scan by vm.scan.collectAsStateWithLifecycle()
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val review by vm.importReview.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var onlyDlc by rememberSaveable { mutableStateOf(false) }
    var onlyUpdate by rememberSaveable { mutableStateOf(false) }
    var onlyUnnamed by rememberSaveable { mutableStateOf(false) }
    var activityFilter by rememberSaveable { mutableStateOf(0) }
    var sizeFilter by rememberSaveable { mutableStateOf(0) }
    var kindFilter by rememberSaveable { mutableStateOf<Category?>(null) }

    val pickRoot = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.pickRoot(uri)
    }
    val pickPackages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.prepareImport(uris)
    }

    var checkedTitles by remember { mutableStateOf(setOf<String>()) }
    var onlyCategory by rememberSaveable { mutableStateOf<Category?>(null) }
    val batch = games.filter { it.titleId in checkedTitles }.flatMap { game ->
        game.items.filter { it.header != null && (onlyCategory == null || it.category() == onlyCategory) }
    }
    val pickBatchTarget = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.prepareExport(batch, uri)
    }

    val matches = ContentIndex.filter(games, query).filter {
        (!onlyDlc || it.count(Category.DLC) > 0) &&
            (!onlyUpdate || it.count(Category.UPDATE) > 0) &&
            (!onlyUnnamed || it.name == null) &&
            (activityFilter != 1 || it.titleId in favorites) &&
            (activityFilter != 2 || it.titleId in recent) &&
            it.items.any { item ->
                (kindFilter == null || item.header != null && item.category() == kindFilter) &&
                    when (sizeFilter) {
                        1 -> item.totalBytes() in 0L..(1L shl 30)
                        2 -> item.totalBytes() > (1L shl 30)
                        else -> true
                    }
            }
    }
    val shown = if (activityFilter == 2) matches.sortedBy { recent.indexOf(it.titleId) } else matches
    val busy = scan is ScanUi.Scanning || transfer != null

    ScreenList("Gerenciador de Conteúdo") {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Selecione a pasta Content/0000000000000000 do Xbox 360 (ou a pasta Content). " +
                        "O app só lê o início de cada pacote e nunca apaga, move ou sobrescreve nada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { pickRoot.launch(null) }, enabled = !busy) {
                    Text(if (meta == null) "Selecionar pasta de conteúdo" else "Trocar pasta e varrer")
                }
                if (meta != null) {
                    OutlinedButton(onClick = vm::rescan, enabled = !busy) { Text("Nova varredura") }
                    OutlinedButton(onClick = { pickPackages.launch(arrayOf("*/*")) }, enabled = !busy) {
                        Text("Importar pacotes (DLC/atualização)")
                    }
                }
            }
        }
        item {
            when (val s = scan) {
                is ScanUi.Scanning -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Analisando… ${s.analyzed} arquivos", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (s.current.isNotEmpty()) Text(s.current, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = vm::cancelScan) { Text("Cancelar varredura") }
                }
                is ScanUi.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                ScanUi.Cancelled -> Text("Varredura cancelada. Os resultados anteriores foram mantidos.")
                ScanUi.Idle -> meta?.let { m ->
                    val pkgs = games.sumOf { it.items.size }
                    Text(
                        "${games.size} jogos · $pkgs itens · ${m.filesAnalyzed} arquivos analisados · " +
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(m.scannedAt)) +
                            if (m.unexpected.isNotEmpty()) " · ${m.unexpected.size} fora do padrão (não lidos)" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        transfer?.let { t ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${t.label} ${t.index}/${t.count}: ${t.fileName}", style = MaterialTheme.typography.titleSmall)
                    if (t.total > 0) {
                        LinearProgressIndicator(progress = { t.done.toFloat() / t.total }, modifier = Modifier.fillMaxWidth())
                        Text("${Formatter.formatFileSize(ctx, t.done)} de ${Formatter.formatFileSize(ctx, t.total)}",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = vm::cancelTransfer) { Text("Cancelar") }
                }
            }
        }
        if (summary.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Resultado da transferência", style = MaterialTheme.typography.titleSmall)
                        summary.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = vm::clearSummary) { Text("Fechar") }
                    }
                }
            }
        }
        if (meta != null && scan !is ScanUi.Scanning) {
            item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("Buscar por nome ou Title ID") }, modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = onlyDlc, onClick = { onlyDlc = !onlyDlc }, label = { Text("Com DLC") })
                    FilterChip(selected = onlyUpdate, onClick = { onlyUpdate = !onlyUpdate }, label = { Text("Com atualização") })
                    FilterChip(selected = onlyUnnamed, onClick = { onlyUnnamed = !onlyUnnamed }, label = { Text("Sem nome") })
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Todos", "Favoritos", "Recentes").forEachIndexed { index, label ->
                        FilterChip(activityFilter == index, { activityFilter = index }, { Text(label) })
                    }
                    listOf("Qualquer tamanho", "Até 1 GiB", "Acima de 1 GiB").forEachIndexed { index, label ->
                        FilterChip(sizeFilter == index, { sizeFilter = index }, { Text(label) })
                    }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(null) + Category.entries).forEach { kind ->
                        FilterChip(kindFilter == kind, { kindFilter = kind }, { Text(kind?.label() ?: "Todos os tipos") })
                    }
                }
            }
            if (shown.isEmpty()) {
                item { EmptyState(if (games.isEmpty()) "Nenhum jogo ou pacote encontrado na pasta." else "Nenhum jogo corresponde à busca.") }
            }
            if (checkedTitles.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${checkedTitles.size} título(s) selecionado(s)")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(null, Category.GAME, Category.DLC, Category.UPDATE).forEach { category ->
                                FilterChip(selected = onlyCategory == category, onClick = { onlyCategory = category },
                                    label = { Text(category?.label() ?: "Todos") })
                            }
                        }
                        Button(onClick = { pickBatchTarget.launch(null) }, enabled = !busy && batch.isNotEmpty()) {
                            Text("Exportar em lote (${batch.size})")
                        }
                        TextButton(onClick = { checkedTitles = emptySet() }) { Text("Limpar seleção") }
                    }
                }
            }
            items(shown, key = { it.titleId }) { g ->
                GameCard(g, g.titleId in checkedTitles, { checked ->
                    checkedTitles = if (checked) checkedTitles + g.titleId else checkedTitles - g.titleId
                }) { vm.rememberGame(g.titleId); onOpenGame(g.titleId) }
            }
        } else if (meta == null && scan !is ScanUi.Scanning) {
            item { EmptyState("Nenhuma varredura feita ainda.") }
        }
    }

    ContentExportDialog(vm)
    review?.let { list ->
        val ready = list.count { it.plan.confidence == ImportPlan.Confidence.CONFIDENT }
        AlertDialog(
            onDismissRequest = vm::dismissImport,
            title = { Text("Revisar importação") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.forEach { c ->
                        Column {
                            Text(c.fileName, style = MaterialTheme.typography.titleSmall)
                            if (c.plan.confidence == ImportPlan.Confidence.CONFIDENT) {
                                Text("Destino: Content/0000000000000000/${c.plan.destRelative}", style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("Não será importado: ${c.plan.reasons.joinToString(" ")}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Text("Arquivos existentes nunca são sobrescritos; cada cópia é conferida por SHA-256.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = vm::confirmImport, enabled = ready > 0) { Text("Importar $ready") } },
            dismissButton = { TextButton(onClick = vm::dismissImport) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun GameCard(g: GameEntry, checked: Boolean, onCheck: (Boolean) -> Unit, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = onCheck)
                Text(g.displayName(), style = MaterialTheme.typography.titleMedium)
            }
            Text("Title ID ${g.titleId}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            val others = g.count(Category.MARKETPLACE) + g.unidentified().size
            Text(
                "DLCs: ${g.count(Category.DLC)} · Atualizações: ${g.count(Category.UPDATE)} · Outros: $others",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (g.nameSource != GameEntry.NameSource.PACKAGE) {
                Text("Nome: ${g.nameSource.label()}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun GameDetailScreen(vm: ContentViewModel, titleId: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val games by vm.games.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val game = games.firstOrNull { it.titleId == titleId }
    var tab by rememberSaveable { mutableStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var nameDraft by rememberSaveable { mutableStateOf("") }
    val detailsSummary by vm.summary.collectAsStateWithLifecycle()

    if (game == null) {
        ScreenList("Jogo") {
            item { EmptyState("Este título não está mais na lista. Faça uma nova varredura.") }
            item { OutlinedButton(onClick = onBack) { Text("Voltar") } }
        }
        return
    }
    val categories = Category.values()
    val current = categories[tab]
    val list = game.items(current)
    val chosen = game.items.filter { it.path in selected }
    val pickDest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.prepareExport(chosen, uri)
    }

    ScreenList(game.displayName()) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Title ID ${game.titleId} · nome: ${game.nameSource.label()}", style = MaterialTheme.typography.bodyMedium)
                Text("Tamanho total: ${Formatter.formatFileSize(ctx, game.totalBytes())}", style = MaterialTheme.typography.bodySmall)
                game.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onBack) { Text("Voltar") }
                    OutlinedButton(onClick = { nameDraft = game.name ?: ""; naming = true }) { Text("Definir nome") }
                    OutlinedButton(onClick = { vm.toggleFavorite(titleId) }) {
                        Text(if (titleId in favorites) "Remover favorito" else "Favoritar")
                    }
                }
            }
        }
        item {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                categories.forEachIndexed { i, c ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text("${c.label()} (${game.count(c)})") })
                }
            }
        }
        if (list.isEmpty()) {
            item { EmptyState("Nada encontrado em ${current.label()}.") }
        }
        items(list, key = { it.path }) { item ->
            ItemCard(item, item.path in selected, item.header != null) { on ->
                selected = if (on) selected + item.path else selected - item.path
            }
        }
        val loose = game.unidentified()
        if (loose.isNotEmpty() && current == Category.MARKETPLACE) {
            item { Text("Não identificados", style = MaterialTheme.typography.titleSmall) }
            items(loose, key = { "u:" + it.path }) { item -> ItemCard(item, false, false) { } }
        }
        transfer?.let { t ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${t.label} ${t.index}/${t.count} · ${t.fileName}")
                    if (t.total > 0) {
                        LinearProgressIndicator(progress = { (t.done.toFloat() / t.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = vm::cancelTransfer) { Text("Cancelar") }
                }
            }
        }
        if (detailsSummary.isNotEmpty()) item {
            Column {
                detailsSummary.forEach { Text(it) }
                TextButton(onClick = vm::clearSummary) { Text("Fechar resultado") }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { pickDest.launch(null) }, enabled = chosen.isNotEmpty() && transfer == null) {
                    Text("Exportar selecionados (${chosen.size})")
                }
                Text(
                    "A exportação usa TITLEID/TIPO/arquivo e inclui as partes .data dos pacotes GOD.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (naming) {
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Nome do jogo ${game.titleId}") },
            text = {
                OutlinedTextField(value = nameDraft, onValueChange = { nameDraft = it }, singleLine = true,
                    label = { Text("Nome (vazio remove o nome manual)") })
            },
            confirmButton = { TextButton(onClick = { vm.setManualName(game.titleId, nameDraft); naming = false }) { Text("Salvar") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancelar") } },
        )
    }
    ContentExportDialog(vm)
}

@Composable
private fun ContentExportDialog(vm: ContentViewModel) {
    val preview by vm.exportPreview.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    preview?.let { planned ->
        val tooSmall = planned.free >= 0 && planned.conflicts == 0 && planned.bytes > planned.free
        AlertDialog(
            onDismissRequest = vm::dismissExport,
            title = { Text("Revisar cópia organizada") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { Text("Origem · ${planned.source}") }
                    item { Text("Destino · ${planned.target}") }
                    item { Text("${planned.items.size} pacote(s) · ${Formatter.formatFileSize(ctx, planned.bytes)}") }
                    item { Text(if (planned.free < 0) "Espaço livre não informado pelo destino."
                        else "Espaço livre · ${Formatter.formatFileSize(ctx, planned.free)}") }
                    if (tooSmall) item { Text("Espaço insuficiente.", color = MaterialTheme.colorScheme.error) }
                    item { Text("${planned.conflicts} conflito(s) · os arquivos existentes serão preservados.") }
                    items(planned.examples) { Text(it, style = MaterialTheme.typography.bodySmall) }
                    item { Text("Estrutura por Title ID e tipo") }
                    items(planned.items.take(30)) { content ->
                        val header = content.header
                        Text("${header.titleIdHex()}/${header.contentTypeHex()}/${content.fileName}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (planned.items.size > 30) item { Text("Mais ${planned.items.size - 30} pacote(s).") }
                }
            },
            confirmButton = { TextButton(onClick = vm::confirmExport, enabled = !tooSmall) { Text("Exportar") } },
            dismissButton = { TextButton(onClick = vm::dismissExport) { Text("Voltar") } },
        )
    }
}

@Composable
private fun ItemCard(item: ContentItem, checked: Boolean, selectable: Boolean, onCheck: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val h = item.header
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selectable) Checkbox(checked = checked, onCheckedChange = onCheck)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    if (h != null && h.displayName.isNotEmpty()) h.displayName else item.fileName,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text("Arquivo: ${item.fileName}", style = MaterialTheme.typography.bodySmall)
                if (h != null) {
                    Text("${h.kindLabel()} · ${Formatter.formatFileSize(ctx, item.totalBytes())}", style = MaterialTheme.typography.bodySmall)
                    Text("Title ID ${h.titleIdHex()} · Versão ${StfsHeader.versionString(h.version)} (base ${StfsHeader.versionString(h.baseVersion)})",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(Formatter.formatFileSize(ctx, item.totalBytes()), style = MaterialTheme.typography.bodySmall)
                }
                Text("Local: Content/0000000000000000/${item.path}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (item.dataFileCount > 0) {
                    Text("Partes GOD (.data): ${item.dataFileCount} arquivos", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Estado: ${item.state.label()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item.state == IdState.IDENTIFIED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                item.duplicateOf?.let { Text("Duplicado de $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                item.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
