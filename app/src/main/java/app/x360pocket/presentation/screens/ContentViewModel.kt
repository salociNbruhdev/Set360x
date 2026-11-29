package app.x360pocket.presentation.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.x360pocket.X360Application
import app.x360pocket.content.Category
import app.x360pocket.content.ContentCodec
import app.x360pocket.content.ContentCopier
import app.x360pocket.content.ContentException
import app.x360pocket.content.ContentIndex
import app.x360pocket.content.ContentItem
import app.x360pocket.content.ContentScanner
import app.x360pocket.content.CopyProgress
import app.x360pocket.content.GameEntry
import app.x360pocket.content.ImportPlan
import app.x360pocket.content.ImportPlanner
import app.x360pocket.content.ScanListener
import app.x360pocket.content.StfsHeaderParser
import app.x360pocket.content.TitleNames
import app.x360pocket.data.ItemRowEntity
import app.x360pocket.data.ManualNameEntity
import app.x360pocket.data.ScanMetaEntity
import app.x360pocket.storage.SafContentSink
import app.x360pocket.storage.SafTreeNode
import app.x360pocket.storage.resolvePath
import app.x360pocket.storage.availableSpace
import app.x360pocket.storage.copyGodToSaf
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ScanUi {
    data object Idle : ScanUi
    data class Scanning(val analyzed: Long, val current: String) : ScanUi
    data class Failed(val message: String) : ScanUi
    data object Cancelled : ScanUi
}

data class ScanMeta(
    val rootUri: String,
    val rootName: String,
    val scannedAt: Long,
    val filesAnalyzed: Long,
    val unexpected: List<String>,
)

data class TransferUi(val label: String, val fileName: String, val done: Long, val total: Long, val index: Int, val count: Int)

data class ImportCandidate(val uri: Uri, val fileName: String, val size: Long, val plan: ImportPlan)

data class ContentExportPreview(
    val items: List<ContentItem>, val destination: Uri, val source: String, val target: String,
    val bytes: Long, val free: Long, val conflicts: Int, val examples: List<String>,
)

class ContentViewModel(private val app: Application) : AndroidViewModel(app) {
    private val db = (app as X360Application).contentDatabase.dao()
    private val cancelFlag = AtomicBoolean(false)
    private var scanJob: Job? = null
    private var transferJob: Job? = null
    private val titleNames: TitleNames by lazy { TitleNames.builtIn() }
    private val scanCache = ContentScanner.Cache()
    private val activityPrefs = app.getSharedPreferences("library_activity", 0)
    private val _favorites = MutableStateFlow(activityPrefs.getStringSet("favorites", emptySet()).orEmpty().toSet())
    val favorites = _favorites.asStateFlow()
    private val _recent = MutableStateFlow(activityPrefs.getString("recent", "").orEmpty().split(',').filter { it.isNotEmpty() })
    val recent = _recent.asStateFlow()

    fun toggleFavorite(id: String) {
        _favorites.value = if (id in _favorites.value) _favorites.value - id else _favorites.value + id
        activityPrefs.edit().putStringSet("favorites", _favorites.value).apply()
    }

    fun rememberGame(id: String) {
        _recent.value = (listOf(id) + _recent.value.filter { it != id }).take(30)
        activityPrefs.edit().putString("recent", _recent.value.joinToString(",")).apply()
    }

    private val _items = MutableStateFlow<List<ContentItem>>(emptyList())
    private val _meta = MutableStateFlow<ScanMeta?>(null)
    val meta: StateFlow<ScanMeta?> = _meta.asStateFlow()
    private val _scan = MutableStateFlow<ScanUi>(ScanUi.Idle)
    val scan: StateFlow<ScanUi> = _scan.asStateFlow()
    private val _transfer = MutableStateFlow<TransferUi?>(null)
    val transfer: StateFlow<TransferUi?> = _transfer.asStateFlow()
    private val _summary = MutableStateFlow<List<String>>(emptyList())
    val summary: StateFlow<List<String>> = _summary.asStateFlow()
    private val _importReview = MutableStateFlow<List<ImportCandidate>?>(null)
    val importReview: StateFlow<List<ImportCandidate>?> = _importReview.asStateFlow()

    private val _exportPreview = MutableStateFlow<ContentExportPreview?>(null)
    val exportPreview = _exportPreview.asStateFlow()

    /** Jogos agrupados; recalculados quando a varredura ou os nomes manuais mudam. */
    val games: StateFlow<List<GameEntry>> = combine(_items, db.manualNames()) { items, manual ->
        ContentIndex.build(items, titleNames, manual.associate { it.titleId to it.name })
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val m = db.meta() ?: return@withContext null
                val rows = db.items()
                val items = try {
                    rows.flatMap { ContentCodec.decode(it.data) }
                } catch (e: IOException) {
                    emptyList() // cache ilegível: o usuário refaz a varredura
                }
                m to items
            }
            if (loaded != null) {
                val (m, items) = loaded
                _items.value = items
                _meta.value = ScanMeta(m.rootUri, m.rootName, m.scannedAt, m.filesAnalyzed,
                    if (m.unexpected.isEmpty()) emptyList() else m.unexpected.split('\n'))
            }
        }
    }

    // ---------------- varredura ----------------

    fun pickRoot(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // vale nesta sessão; só não persiste entre reinícios
        }
        scan(uri)
    }

    fun rescan() {
        val uri = _meta.value?.rootUri ?: return
        scan(Uri.parse(uri))
    }

    fun cancelScan() {
        cancelFlag.set(true)
    }

    private fun scan(treeUri: Uri) {
        if (_scan.value is ScanUi.Scanning || _transfer.value != null) return
        cancelFlag.set(false)
        _scan.value = ScanUi.Scanning(0, "")
        scanJob = viewModelScope.launch {
            val self = coroutineContext[Job]
            val listener = object : ScanListener {
                override fun onProgress(filesAnalyzed: Long, path: String) {
                    _scan.value = ScanUi.Scanning(filesAnalyzed, path)
                }

                override fun isCancelled(): Boolean = cancelFlag.get() || self?.isActive == false
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    val doc = DocumentFile.fromTreeUri(app, treeUri)
                        ?: throw IOException("A pasta escolhida não está acessível.")
                    val r = ContentScanner.scan(SafTreeNode(app, doc), listener, scanCache)
                    val metaRow = ScanMetaEntity(
                        rootUri = treeUri.toString(), rootName = r.rootName, scannedAt = System.currentTimeMillis(),
                        filesAnalyzed = r.filesAnalyzed, unexpected = r.unexpected.joinToString("\n"),
                    )
                    db.replaceScan(metaRow, r.items.mapIndexed { i, it ->
                        ItemRowEntity(it.path, i, ContentCodec.encode(listOf(it)))
                    })
                    r to metaRow
                }
                _items.value = result.first.items
                _meta.value = ScanMeta(result.second.rootUri, result.second.rootName, result.second.scannedAt,
                    result.second.filesAnalyzed, result.first.unexpected)
                _scan.value = ScanUi.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: ContentException) {
                _scan.value = if (e.kind() == ContentException.Kind.CANCELLED) ScanUi.Cancelled else ScanUi.Failed(e.message ?: "Falha na varredura.")
            } catch (e: Exception) {
                _scan.value = ScanUi.Failed("Falha na varredura: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // ---------------- nomes manuais ----------------

    fun setManualName(titleId: String, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (name.isBlank()) db.clearName(titleId) else db.setName(ManualNameEntity(titleId, name.trim()))
        }
    }

    // ---------------- exportação ----------------

    private fun exportPath(item: ContentItem): String {
        val header = requireNotNull(item.header)
        return "${header.titleIdHex()}/${header.contentTypeHex()}/${item.fileName}"
    }

    fun prepareExport(items: List<ContentItem>, destination: Uri) {
        if (transferJob?.isActive == true || _scan.value is ScanUi.Scanning) return
        val selected = items.filter { it.header != null }.distinctBy { it.path }
        if (selected.isEmpty()) return
        transferJob = viewModelScope.launch {
            try {
                _exportPreview.value = withContext(Dispatchers.IO) {
                    val root = contentRootDoc() ?: throw IOException("Abra a biblioteca de origem.")
                    val dest = DocumentFile.fromTreeUri(app, destination)
                        ?: throw IOException("Pasta de destino inacessível.")
                    val sink = SafContentSink(app, dest)
                    val paths = mutableSetOf<String>()
                    val conflicts = selected.mapNotNull {
                        val target = exportPath(it)
                        if (!paths.add(target.lowercase(java.util.Locale.ROOT)) || sink.exists(target) ||
                            it.header.contentType == 0x7000 && sink.exists("$target.data")) target else null
                    }
                    ContentExportPreview(selected, destination, root.name.orEmpty() + " · " + root.uri,
                        dest.name.orEmpty() + " · " + destination, selected.sumOf { it.totalBytes().coerceAtLeast(0) },
                        availableSpace(app, destination), conflicts.size, conflicts.take(10))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _summary.value = listOf(e.message ?: "Não foi possível preparar a exportação.")
            }
        }
    }

    fun dismissExport() { _exportPreview.value = null }

    fun confirmExport() {
        val preview = _exportPreview.value ?: return
        dismissExport()
        export(preview.items, preview.destination)
    }

    /** Copia os pacotes para TITLEID/TIPO e preserva as partes de jogos GOD. */
    private fun export(items: List<ContentItem>, destTree: Uri) {
        if (_transfer.value != null || _scan.value is ScanUi.Scanning) return
        cancelFlag.set(false)
        _summary.value = emptyList()
        transferJob = viewModelScope.launch {
            val self = coroutineContext[Job]
            val lines = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    val root = contentRootDoc() ?: throw IOException("Selecione primeiro a pasta de conteúdo.")
                    val dest = DocumentFile.fromTreeUri(app, destTree) ?: throw IOException("Pasta de destino inacessível.")
                    val sink = SafContentSink(app, dest)
                    items.forEachIndexed { idx, item ->
                        val header = item.header
                        if (header == null) return@forEachIndexed
                        val src = resolvePath(root, item.path)
                        if (src == null) {
                            lines += "Falhou ${item.fileName}: arquivo não encontrado (refaça a varredura)."
                            return@forEachIndexed
                        }
                        val rel = exportPath(item)
                        val progress = object : CopyProgress {
                            override fun onBytes(done: Long, total: Long) {
                                _transfer.value = TransferUi("Exportando", item.fileName, done, total, idx + 1, items.size)
                            }

                            override fun isCancelled(): Boolean = cancelFlag.get() || self?.isActive == false
                        }
                        _transfer.value = TransferUi("Exportando", item.fileName, 0, item.sizeBytes, idx + 1, items.size)
                        try {
                            if (header.contentType == 0x7000) {
                                val parts = resolvePath(root, "${item.path}.data")?.let { SafTreeNode(app, it) }
                                copyGodToSaf(SafTreeNode(app, src), parts, sink, rel, progress)
                            } else {
                                SafTreeNode(app, src).open().use { input ->
                                    ContentCopier.copy(input, item.sizeBytes, sink, rel, progress)
                                }
                            }
                            lines += "Exportado e verificado (SHA-256): $rel"
                        } catch (e: ContentException) {
                            lines += "Não copiado $rel: ${e.message}"
                            if (e.kind() == ContentException.Kind.CANCELLED) throw e
                        } catch (e: IOException) {
                            lines += "Falhou $rel: ${e.message}"
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lines += e.message ?: "Operação interrompida."
            } finally {
                _transfer.value = null
                _summary.value = lines
            }
        }
    }

    // ---------------- importação ----------------

    /** Lê o cabeçalho de cada arquivo escolhido e monta o plano de destino; nada é copiado ainda. */
    fun prepareImport(uris: List<Uri>) {
        if (_meta.value == null) {
            _summary.value = listOf("Selecione primeiro a pasta de conteúdo do Xbox 360 e faça a varredura.")
            return
        }
        viewModelScope.launch {
            val candidates = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val (name, size) = nameAndSize(uri)
                    val header = try {
                        app.contentResolver.openInputStream(uri)?.use { ins ->
                            val buf = ByteArray(StfsHeaderParser.READ_BYTES)
                            var n = 0
                            while (n < buf.size) {
                                val r = ins.read(buf, n, buf.size - n)
                                if (r <= 0) break
                                n += r
                            }
                            StfsHeaderParser.parse(buf, n).header()
                        }
                    } catch (_: IOException) {
                        null
                    }
                    ImportCandidate(uri, name, size, ImportPlanner.plan(name, header))
                }
            }
            _importReview.value = candidates
        }
    }

    fun dismissImport() {
        _importReview.value = null
    }

    /** Copia apenas os candidatos com destino determinado com segurança (CONFIDENT). */
    fun confirmImport() {
        val review = _importReview.value ?: return
        _importReview.value = null
        if (_transfer.value != null) return
        cancelFlag.set(false)
        _summary.value = emptyList()
        transferJob = viewModelScope.launch {
            val self = coroutineContext[Job]
            val lines = mutableListOf<String>()
            val ok = review.filter { it.plan.confidence == ImportPlan.Confidence.CONFIDENT }
            review.filter { it.plan.confidence != ImportPlan.Confidence.CONFIDENT }.forEach {
                lines += "Não importado ${it.fileName}: ${it.plan.reasons.firstOrNull() ?: "destino indeterminado"}"
            }
            try {
                withContext(Dispatchers.IO) {
                    val root = contentRootDoc() ?: throw IOException("A pasta de conteúdo não está mais acessível.")
                    val sink = SafContentSink(app, root)
                    ok.forEachIndexed { idx, c ->
                        val progress = object : CopyProgress {
                            override fun onBytes(done: Long, total: Long) {
                                _transfer.value = TransferUi("Importando", c.fileName, done, total, idx + 1, ok.size)
                            }

                            override fun isCancelled(): Boolean = cancelFlag.get() || self?.isActive == false
                        }
                        _transfer.value = TransferUi("Importando", c.fileName, 0, c.size, idx + 1, ok.size)
                        try {
                            app.contentResolver.openInputStream(c.uri).use { input ->
                                if (input == null) throw IOException("Não foi possível abrir o arquivo.")
                                ContentCopier.copy(input, c.size, sink, c.plan.destRelative, progress)
                            }
                            lines += "Importado e verificado (SHA-256): ${c.plan.destRelative}"
                        } catch (e: ContentException) {
                            lines += "Não importado ${c.fileName}: ${e.message}"
                            if (e.kind() == ContentException.Kind.CANCELLED) throw e
                        } catch (e: IOException) {
                            lines += "Falhou ${c.fileName}: ${e.message}"
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lines += e.message ?: "Operação interrompida."
            } finally {
                _transfer.value = null
                _summary.value = lines
            }
            rescan() // atualiza a lista com o que acabou de ser copiado
        }
    }

    fun cancelTransfer() {
        cancelFlag.set(true)
    }

    fun clearSummary() {
        _summary.value = emptyList()
    }

    // ---------------- auxiliares ----------------

    private fun contentRootDoc(): DocumentFile? {
        val uri = _meta.value?.rootUri ?: return null
        val doc = DocumentFile.fromTreeUri(app, Uri.parse(uri)) ?: return null
        return (ContentScanner.locateRoot(SafTreeNode(app, doc)) as SafTreeNode).doc
    }

    private fun nameAndSize(uri: Uri): Pair<String, Long> {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: "arquivo"
                val s = if (c.isNull(1)) -1L else c.getLong(1)
                return n to s
            }
        }
        return "arquivo" to -1L
    }
}
