package app.x360pocket.presentation.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.os.StatFs
import android.text.format.Formatter
import app.x360pocket.content.CopyProgress
import app.x360pocket.content.FileTreeNode
import app.x360pocket.conversion.god.GodPackage
import app.x360pocket.storage.SafContentSink
import app.x360pocket.storage.availableSpace
import app.x360pocket.storage.copyGodToSaf
import java.nio.file.Files
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.x360pocket.X360Application
import app.x360pocket.conversion.xdvdfs.ExtractionOptions
import app.x360pocket.conversion.xdvdfs.ImageSummary
import app.x360pocket.conversion.xdvdfs.ProgressListener
import app.x360pocket.conversion.xdvdfs.XdvdfsException
import app.x360pocket.conversion.xdvdfs.XdvdfsExtractor
import app.x360pocket.data.OperationEntity
import app.x360pocket.domain.model.OperationStatus
import app.x360pocket.domain.model.OperationType
import app.x360pocket.storage.SafTreeSink
import app.x360pocket.storage.openIsoSource
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ExtractionUiState {
    data object Idle : ExtractionUiState
    data object Analyzing : ExtractionUiState
    data class Ready(val summary: ImageSummary) : ExtractionUiState
    data class Running(val stage: String, val done: Long, val total: Long, val current: String) : ExtractionUiState
    data class Finished(
        val summary: ImageSummary,
        val verified: Boolean,
        val warnings: List<String>,
        val folderName: String,
    ) : ExtractionUiState
    data class GodFinished(val relative: String, val bytes: Long, val warnings: List<String>) : ExtractionUiState
    data class BatchFinished(val results: List<String>, val completed: Int) : ExtractionUiState
    data class Failed(val message: String) : ExtractionUiState
    data object Cancelled : ExtractionUiState
}

/**
 * ISO → pasta do jogo (XEX). A extração roda em viewModelScope: se o usuário sair do app de vez
 * (ou o sistema encerrar o processo) ela é interrompida; o histórico registra "interrompida".
 * Serviço em primeiro plano ainda NÃO foi implementado.
 */
class ConverterViewModel(private val app: Application) : AndroidViewModel(app) {
    private val dao = (app as X360Application).database.operationDao()
    private val cancelFlag = AtomicBoolean(false)
    private var job: Job? = null

    private val _isoUri = MutableStateFlow<Uri?>(null)
    val isoUri: StateFlow<Uri?> = _isoUri.asStateFlow()
    private val _isoName = MutableStateFlow<String?>(null)
    val isoName: StateFlow<String?> = _isoName.asStateFlow()
    private val _destUri = MutableStateFlow<Uri?>(null)
    val destUri: StateFlow<Uri?> = _destUri.asStateFlow()
    private val _folderName = MutableStateFlow("")
    val folderName: StateFlow<String> = _folderName.asStateFlow()
    private val _state = MutableStateFlow<ExtractionUiState>(ExtractionUiState.Idle)
    val state: StateFlow<ExtractionUiState> = _state.asStateFlow()
    private val _batch = MutableStateFlow<List<Uri>>(emptyList())
    val batch = _batch.asStateFlow()

    fun selectBatch(uris: List<Uri>) {
        if (job?.isActive != true) _batch.value = uris.distinct()
    }

    fun onIsoPicked(uri: Uri) {
        if (_state.value is ExtractionUiState.Running) return
        val name = displayName(uri) ?: "jogo.iso"
        _isoUri.value = uri
        _isoName.value = name
        _folderName.value = sanitizeFolderName(name.substringBeforeLast('.', name))
        _state.value = ExtractionUiState.Analyzing
        viewModelScope.launch {
            _state.value = try {
                val summary = withContext(Dispatchers.IO) {
                    openIsoSource(app, uri).use { XdvdfsExtractor.analyze(it) }
                }
                ExtractionUiState.Ready(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ExtractionUiState.Failed(describe(e))
            }
        }
    }

    fun onDestinationPicked(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // A permissão vale ao menos nesta sessão; só não persiste entre reinícios.
        }
        _destUri.value = uri
    }

    fun onFolderNameChanged(text: String) {
        _folderName.value = text
    }

    fun cancel() {
        cancelFlag.set(true)
    }

    fun startGod() {
        val iso = _isoUri.value ?: return
        val title = _folderName.value.trim().ifEmpty { _isoName.value.orEmpty().substringBeforeLast('.') }
        runGod(listOf(iso), title)
    }

    fun startGodBatch() = runGod(_batch.value, null)

    private fun runGod(inputs: List<Uri>, singleTitle: String?) {
        val tree = _destUri.value ?: return
        if (job?.isActive == true || inputs.isEmpty() || _state.value == ExtractionUiState.Analyzing) return
        cancelFlag.set(false)
        _state.value = ExtractionUiState.Running("Verificando espaço livre", 0, 0, "")
        job = viewModelScope.launch {
            val results = mutableListOf<String>()
            var completed = 0
            for ((index, iso) in inputs.withIndex()) {
                if (cancelFlag.get()) break
                val title = singleTitle ?: withContext(Dispatchers.IO) {
                    displayName(iso)?.substringBeforeLast('.') ?: "Jogo ${index + 1}"
                }
                val prefix = if (singleTitle == null) "${index + 1}/${inputs.size} · $title · " else ""
                val outcome = convertGod(iso, tree, title, prefix)
                if (singleTitle != null) {
                    _state.value = outcome
                } else {
                    val message = when (outcome) {
                        is ExtractionUiState.GodFinished -> {
                            completed++
                            "concluído · ${outcome.relative}"
                        }
                        is ExtractionUiState.Failed -> outcome.message
                        else -> "conversão cancelada"
                    }
                    results.add("$title · $message")
                }
            }
            if (singleTitle == null) {
                if (results.size < inputs.size) results.add("${inputs.size - results.size} ISO(s) pendente(s).")
                _state.value = ExtractionUiState.BatchFinished(results, completed)
            }
        }
    }

    private suspend fun convertGod(iso: Uri, tree: Uri, title: String, prefix: String): ExtractionUiState {
        val self = kotlinx.coroutines.currentCoroutineContext()[Job]
        fun progress(stage: String, done: Long = 0, total: Long = 0, path: String = "") {
            _state.value = ExtractionUiState.Running(prefix + stage, done, total, path)
        }
        progress("Verificando espaço livre")
        val id = dao.insert(OperationEntity(
            type = OperationType.ISO_TO_GOD.name, title = title, status = OperationStatus.RUNNING.name,
            message = null, startedAt = System.currentTimeMillis(), finishedAt = null,
        ))
        val listener = object : ProgressListener {
            private var stage = "Preparando pacote GOD"

            override fun onStage(s: ProgressListener.Stage) {
                stage = when (s) {
                    ProgressListener.Stage.EXTRACTING -> "Gerando partes GOD"
                    ProgressListener.Stage.VERIFYING -> "Verificando partes e cadeias de hash"
                    else -> stageLabel(s)
                }
                progress(stage)
            }

            override fun onProgress(done: Long, total: Long, path: String) = progress(stage, done, total, path)

            override fun isCancelled(): Boolean = cancelFlag.get() || self?.isActive != true
        }
        return try {
            val result = withContext(Dispatchers.IO) {
                val dest = DocumentFile.fromTreeUri(app, tree) ?: throw IOException("Destino inacessível.")
                openIsoSource(app, iso).use { source ->
                    val bytes = GodPackage.requiredBytes(source)
                    val stagingDirectory = (app as X360Application).godStagingDirectory
                    val stagingFree = StatFs(stagingDirectory.path).availableBytes
                    val destinationFree = availableSpace(app, tree)
                    val primary = tree.authority == "com.android.externalstorage.documents" &&
                        DocumentsContract.getTreeDocumentId(tree).substringBefore(':').equals("primary", true)
                    val reserve = if (primary) Math.multiplyExact(bytes, 2L) else bytes
                    if (stagingFree < reserve) throw IOException(
                        "Espaço interno insuficiente para preparar o GOD. Necessário: ${Formatter.formatFileSize(app, reserve)}.",
                    )
                    if (destinationFree in 0 until bytes) throw IOException(
                        "Espaço insuficiente no destino. Necessário: ${Formatter.formatFileSize(app, bytes)}.",
                    )
                    val stage = Files.createTempDirectory(stagingDirectory.toPath(), "set360x-god-").toFile()
                    try {
                        val pkg = GodPackage.write(source, stage.toPath(), title, false, listener)
                        val relative = stage.toPath().relativize(pkg.header()).toString()
                        copyGodToSaf(FileTreeNode(pkg.header()), FileTreeNode(pkg.data()),
                            SafContentSink(app, dest), relative, object : CopyProgress {
                                override fun onBytes(done: Long, total: Long) {
                                    progress("Copiando e conferindo o GOD", done, total, relative)
                                }
                                override fun isCancelled() = listener.isCancelled()
                            })
                        ExtractionUiState.GodFinished(relative, bytes, pkg.volume().warnings() +
                            if (destinationFree < 0) listOf("O provedor não informou o espaço livre no destino.") else emptyList())
                    } finally {
                        stage.deleteRecursively()
                    }
                }
            }
            finish(id, OperationStatus.COMPLETED, result.relative)
            result
        } catch (e: CancellationException) {
            finish(id, OperationStatus.CANCELLED, "Conversão cancelada.")
            throw e
        } catch (e: Exception) {
            val cancelled = listener.isCancelled()
            val message = if (cancelled) "Conversão cancelada." else describe(e)
            finish(id, if (cancelled) OperationStatus.CANCELLED else OperationStatus.FAILED, message)
            if (cancelled) ExtractionUiState.Cancelled else ExtractionUiState.Failed(message)
        }
    }

    fun startExtraction() {
        val iso = _isoUri.value ?: return
        val tree = _destUri.value ?: return
        if (job?.isActive == true) return
        val folder = sanitizeFolderName(_folderName.value)
        if (folder.isBlank()) {
            _state.value = ExtractionUiState.Failed("Informe um nome de pasta válido para o jogo.")
            return
        }
        cancelFlag.set(false)
        job = viewModelScope.launch {
            val self = coroutineContext[Job]
            val startedAt = System.currentTimeMillis()
            val id = dao.insert(
                OperationEntity(
                    type = OperationType.ISO_TO_XEX_FOLDER.name, title = folder,
                    status = OperationStatus.RUNNING.name, message = null,
                    startedAt = startedAt, finishedAt = null,
                ),
            )
            _state.value = ExtractionUiState.Running("Preparando", 0, 0, "")
            var createdRoot: DocumentFile? = null
            val listener = object : ProgressListener {
                private var stage = ""
                override fun onStage(s: ProgressListener.Stage) {
                    stage = stageLabel(s)
                    _state.value = ExtractionUiState.Running(stage, 0, 0, "")
                }

                override fun onProgress(bytesDone: Long, bytesTotal: Long, currentPath: String) {
                    _state.value = ExtractionUiState.Running(stage, bytesDone, bytesTotal, currentPath)
                }

                override fun isCancelled(): Boolean = cancelFlag.get() || self?.isActive == false
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    val parent = DocumentFile.fromTreeUri(app, tree)
                        ?: throw IOException("A pasta de destino não está acessível.")
                    if (parent.findFile(folder) != null) {
                        throw XdvdfsException(
                            XdvdfsException.Kind.DESTINATION_NOT_EMPTY,
                            "Já existe '$folder' no destino. Escolha outro nome para evitar sobrescrita.",
                        )
                    }
                    val root = parent.createDirectory(folder)
                        ?: throw IOException("Não foi possível criar a pasta de destino.")
                    createdRoot = root
                    openIsoSource(app, iso).use { source ->
                        XdvdfsExtractor.extract(source, SafTreeSink(app, root), ExtractionOptions.defaults(), listener)
                    }
                }
                val s = result.summary()
                finish(id, OperationStatus.COMPLETED, "${s.fileCount()} arquivos, verificado: ${result.verified()}")
                _state.value = ExtractionUiState.Finished(s, result.verified(), result.warnings(), folder)
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    createdRoot?.delete()
                    finish(id, OperationStatus.CANCELLED, "Cancelada; resultado parcial removido.")
                }
                throw e
            } catch (e: Exception) {
                val cancelled = e is XdvdfsException && e.kind() == XdvdfsException.Kind.CANCELLED
                withContext(NonCancellable + Dispatchers.IO) { createdRoot?.delete() }
                val msg = describe(e)
                finish(id, if (cancelled) OperationStatus.CANCELLED else OperationStatus.FAILED, msg)
                _state.value = if (cancelled) ExtractionUiState.Cancelled else ExtractionUiState.Failed(msg)
            }
        }
    }

    private suspend fun finish(id: Long, status: OperationStatus, message: String?) {
        withContext(NonCancellable) { dao.finish(id, status.name, message, System.currentTimeMillis()) }
    }

    private fun displayName(uri: Uri): String? =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun describe(e: Throwable): String = when (e) {
        is XdvdfsException -> e.message ?: "Erro ao processar a imagem."
        is IOException -> "Erro de leitura ou gravação: ${e.message ?: "desconhecido"}"
        else -> "Erro inesperado (${e.javaClass.simpleName})."
    }

    private fun stageLabel(s: ProgressListener.Stage): String = when (s) {
        ProgressListener.Stage.ANALYZING -> "Analisando a imagem"
        ProgressListener.Stage.CHECKING_SPACE -> "Verificando o destino"
        ProgressListener.Stage.EXTRACTING -> "Extraindo arquivos"
        ProgressListener.Stage.VERIFYING -> "Verificando arquivos extraídos"
    }

    private fun sanitizeFolderName(raw: String): String =
        raw.map { if (it < ' ' || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").trim().trimStart('.').take(100)
}
