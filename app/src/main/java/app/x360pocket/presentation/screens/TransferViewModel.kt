package app.x360pocket.presentation.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.x360pocket.X360Application
import app.x360pocket.ftp.FtpConfig
import app.x360pocket.hub.FtpProfile
import app.x360pocket.hub.FtpProfileStore
import app.x360pocket.hub.TransferLocation
import app.x360pocket.hub.TransferRequest
import app.x360pocket.hub.TransferService
import app.x360pocket.transfer.ConflictPolicy
import app.x360pocket.transfer.EntryInfo
import app.x360pocket.transfer.FtpEndpoint
import app.x360pocket.transfer.FtpDiagnostic
import app.x360pocket.transfer.JobSnapshot
import app.x360pocket.transfer.TransferPreview
import app.x360pocket.transfer.VerifyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class BrowseState(
    val profile: FtpProfile? = null,
    val path: String = "",
    val entries: List<EntryInfo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val warnings: List<String> = emptyList(),
)

/** Perfis FTP, navegação no console, e criação de trabalhos na fila (FTP e armazenamento do Android). */
class TransferViewModel(private val app: Application) : AndroidViewModel(app) {
    private val hub = (app as X360Application).transferHub
    private val store = FtpProfileStore(app)

    val jobs = hub.jobs
    val parallelism = hub.parallelism
    fun setParallelism(value: Int) = hub.setParallelism(value)

    private val _profiles = MutableStateFlow(store.list())
    val profiles: StateFlow<List<FtpProfile>> = _profiles.asStateFlow()
    private val _browse = MutableStateFlow(BrowseState())
    val browse: StateFlow<BrowseState> = _browse.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _preview = MutableStateFlow<TransferPreview?>(null)
    val preview = _preview.asStateFlow()
    private val _preparing = MutableStateFlow(false)
    val preparing = _preparing.asStateFlow()
    private val _details = MutableStateFlow<JobSnapshot?>(null)
    val details = _details.asStateFlow()
    private var pending: TransferRequest? = null

    init {
        viewModelScope.launch { hub.notice.collect { if (it != null) _notice.value = it } }
    }

    /** Política escolhida pelo usuário para arquivos que já existem no destino. */
    private val _overwrite = MutableStateFlow(false)
    val overwrite: StateFlow<Boolean> = _overwrite.asStateFlow()
    private val _hashVerify = MutableStateFlow(false)
    val hashVerify: StateFlow<Boolean> = _hashVerify.asStateFlow()

    fun setOverwrite(v: Boolean) { _overwrite.value = v }
    fun setHashVerify(v: Boolean) { _hashVerify.value = v }
    fun dismissNotice() { _notice.value = null }

    // ---------------- perfis ----------------

    fun saveProfile(p: FtpProfile, password: String?) {
        store.save(p, password)
        _profiles.value = store.list()
    }

    fun deleteProfile(id: String) {
        store.delete(id)
        _profiles.value = store.list()
        if (_browse.value.profile?.id == id) closeBrowser()
    }

    fun exportSettings(uri: Uri) = settingsIo {
        app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(store.exportSettings(parallelism.value)) }
            ?: throw IOException("Não foi possível gravar o backup.")
        "Backup de perfis e preferências salvo."
    }

    fun importSettings(uri: Uri) = settingsIo {
        val raw = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val buffer = CharArray(4096)
            val output = StringBuilder()
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                require(output.length + count <= 512 * 1024) { "Backup maior que 512 KiB." }
                output.append(buffer, 0, count)
            }
            output.toString()
        } ?: throw IOException("Não foi possível ler o backup.")
        val (added, limit) = store.importSettings(raw)
        hub.setParallelism(limit)
        _profiles.value = store.list()
        "$added perfil(is) novo(s) e limite de transferências restaurado."
    }

    private fun settingsIo(work: () -> String) {
        viewModelScope.launch {
            _notice.value = try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "Falha no backup de configurações."
            }
        }
    }

    fun savedDownload(): Uri? {
        val profile = _browse.value.profile ?: return null
        return if (profile.rememberDownloadFolder) profile.downloadFolder?.let(Uri::parse) else null
    }

    // ---------------- navegação no console ----------------

    private fun endpoint(p: FtpProfile) =
        FtpEndpoint(FtpConfig(p.host, p.port, p.user, store.password(p.id)), p.basePath)

    fun testProfile(p: FtpProfile, password: String? = null) {
        _notice.value = "Testando ${p.name}…"
        viewModelScope.launch {
            _notice.value = withContext(Dispatchers.IO) {
                runCatching { FtpDiagnostic.test(FtpConfig(p.host, p.port, p.user, password ?: store.password(p.id)), p.basePath) }
                    .getOrElse { it.message ?: "Não foi possível testar a conexão FTP." }
            }
        }
    }

    fun open(p: FtpProfile) {
        _overwrite.value = p.overwrite
        _hashVerify.value = p.verifyHash
        _browse.value = BrowseState(profile = p)
        load("")
    }

    fun closeBrowser() { _browse.value = BrowseState() }

    fun enter(name: String) = load(join(_browse.value.path, name))

    fun up() {
        val path = _browse.value.path
        load(if (path.contains('/')) path.substringBeforeLast('/') else "")
    }

    fun reload() = load(_browse.value.path)

    /** Uma conexão curta por listagem: não disputa o limite de conexões do console com as transferências. */
    private fun load(path: String) {
        val p = _browse.value.profile ?: return
        _browse.value = _browse.value.copy(path = path, loading = true, error = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    endpoint(p).use { ep ->
                        val list = ep.list(path).sortedWith(compareBy({ !it.isDirectory }, { it.name().lowercase() }))
                        list to ep.drainWarnings()
                    }
                }
            }
            result.onSuccess { (list, warns) ->
                _browse.value = _browse.value.copy(entries = list, loading = false, warnings = warns)
            }.onFailure { e ->
                _browse.value = _browse.value.copy(entries = emptyList(), loading = false, error = e.message ?: e.toString())
            }
        }
    }

    // ---------------- trabalhos ----------------

    private fun location(uri: Uri, folder: Boolean, writable: Boolean = false): TransferLocation {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        try {
            app.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            throw IllegalArgumentException("O provedor não permite reabrir esse item. Escolha uma pasta ou arquivo local.", e)
        }
        val root = if (folder) DocumentFile.fromTreeUri(app, uri) else DocumentFile.fromSingleUri(app, uri)
        return TransferLocation(root?.name ?: if (folder) "Pasta" else "Arquivo", uri.toString(), folder)
    }

    private fun request(label: String, source: TransferLocation, from: String, target: TransferLocation, to: String) =
        TransferRequest(label, source, from, target, to,
            if (_overwrite.value) ConflictPolicy.OVERWRITE else ConflictPolicy.SKIP_SAME_SIZE,
            if (_hashVerify.value) VerifyMode.HASH else VerifyMode.SIZE)

    private fun preview(make: () -> TransferRequest) {
        if (_preparing.value || pending != null) return
        _preparing.value = true
        _notice.value = "Preparando prévia da transferência…"
        viewModelScope.launch {
            try {
                val (request, result) = withContext(Dispatchers.IO) {
                    val next = make()
                    next to TransferPreview.inspect(next.spec(app, store)) { !isActive }
                }
                pending = request
                _preview.value = result
                _notice.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = e.message ?: "Não foi possível preparar a transferência."
            } finally {
                _preparing.value = false
            }
        }
    }

    fun dismissPreview() { pending = null; _preview.value = null }

    fun confirmPreview() {
        val request = pending ?: return
        dismissPreview()
        _preparing.value = true
        viewModelScope.launch {
            try {
                val background = startTransferService()
                withContext(Dispatchers.IO) { hub.submit(request) }
                if (background) _notice.value = "Transferência adicionada à fila."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = e.message ?: "Não foi possível salvar a transferência."
            } finally {
                _preparing.value = false
            }
        }
    }

    fun upload(uri: Uri, isFolder: Boolean) {
        val b = _browse.value
        val p = b.profile ?: return
        preview {
            val source = location(uri, isFolder)
            val target = TransferLocation(p.name, profile = p)
            request("Enviar ${source.label} → ${p.name}", source, "", target, join(b.path, source.label))
        }
    }

    fun download(entry: EntryInfo, destTree: Uri) {
        val b = _browse.value
        val p = b.profile ?: return
        preview {
            val target = location(destTree, true, writable = true)
            val savedProfile = store.list().firstOrNull { it.id == p.id }
            if (savedProfile == p && p.rememberDownloadFolder && p.downloadFolder != destTree.toString()) {
                val updated = savedProfile.copy(downloadFolder = destTree.toString())
                store.save(updated, null)
                _profiles.value = store.list()
                if (_browse.value.profile?.id == p.id) _browse.value = _browse.value.copy(profile = updated)
            }
            request("Baixar ${entry.name()} ← ${p.name}", TransferLocation(p.name, profile = p),
                join(b.path, entry.name()), target, entry.name())
        }
    }

    fun copyLocal(src: Uri, srcIsFolder: Boolean, destTree: Uri) = preview {
        val source = location(src, srcIsFolder)
        val target = location(destTree, true, writable = true)
        if (src.authority == destTree.authority) {
            val from = if (srcIsFolder) DocumentsContract.getTreeDocumentId(src) else DocumentsContract.getDocumentId(src)
            val to = DocumentsContract.getTreeDocumentId(destTree)
            val output = if (to.endsWith(":")) to + source.label else join(to, source.label)
            require(!output.equals(from, true) && !output.startsWith("$from/", true)) {
                "Escolha um destino fora da origem."
            }
        }
        request("Copiar ${source.label}", source, "", target, source.label)
    }

    fun pause(id: Long) = action { hub.queue.pause(id) }
    fun resume(id: Long) = action(background = true) { hub.queue.resume(id) }
    fun cancel(id: Long) = action { hub.queue.cancel(id) }
    fun retryFailed(id: Long) = action(background = true) { hub.queue.retryFailed(id) }

    private fun action(background: Boolean = false, run: () -> Boolean) {
        viewModelScope.launch {
            if (background) startTransferService()
            if (!withContext(Dispatchers.IO) { run() }) _notice.value = "A ação não está disponível para esta transferência."
        }
    }

    private fun startTransferService(): Boolean {
        return try {
            TransferService.start(app)
            true
        } catch (_: IllegalStateException) {
            _notice.value = "O Android não permitiu iniciar a notificação da transferência."
            false
        } catch (_: SecurityException) {
            _notice.value = "O Android não permitiu iniciar a notificação da transferência."
            false
        }
    }

    fun showDetails(id: Long) { _details.value = hub.queue.snapshot(id) }
    fun dismissDetails() { _details.value = null }

    private fun join(a: String, b: String) = if (a.isEmpty()) b else "$a/$b"
}
