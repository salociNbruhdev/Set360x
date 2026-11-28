package app.x360pocket.presentation.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.x360pocket.X360Application
import app.x360pocket.ftp.FtpConfig
import app.x360pocket.hub.FtpProfile
import app.x360pocket.hub.FtpProfileStore
import app.x360pocket.storage.SafEndpoint
import app.x360pocket.transfer.ConflictPolicy
import app.x360pocket.transfer.EntryInfo
import app.x360pocket.transfer.FtpEndpoint
import app.x360pocket.transfer.JobSpec
import app.x360pocket.transfer.VerifyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private val _profiles = MutableStateFlow(store.list())
    val profiles: StateFlow<List<FtpProfile>> = _profiles.asStateFlow()
    private val _browse = MutableStateFlow(BrowseState())
    val browse: StateFlow<BrowseState> = _browse.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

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

    // ---------------- navegação no console ----------------

    private fun endpoint(p: FtpProfile) =
        FtpEndpoint(FtpConfig(p.host, p.port, p.user, store.password(p.id)), p.basePath)

    fun open(p: FtpProfile) {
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

    private fun safRoot(uri: Uri, isFolder: Boolean): DocumentFile? {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        return if (isFolder) DocumentFile.fromTreeUri(app, uri) else DocumentFile.fromSingleUri(app, uri)
    }

    private fun policy() = if (_overwrite.value) ConflictPolicy.OVERWRITE else ConflictPolicy.SKIP_SAME_SIZE
    private fun verify() = if (_hashVerify.value) VerifyMode.HASH else VerifyMode.SIZE

    private fun JobSpec.configured(): JobSpec = conflict(policy()).verify(verify())

    /** Celular → console, na pasta que está aberta no navegador. */
    fun upload(uri: Uri, isFolder: Boolean) {
        val b = _browse.value
        val p = b.profile ?: return
        val root = safRoot(uri, isFolder)
        if (root == null) {
            _notice.value = "O Android não permitiu abrir o item escolhido."
            return
        }
        val name = root.name ?: if (isFolder) "pasta" else "arquivo"
        val spec = JobSpec("Enviar $name → ${p.name}", SafEndpoint(app, root, name), "", endpoint(p), join(b.path, name))
        hub.queue.submit(spec.configured())
        _notice.value = "\"$name\" entrou na fila de envio."
    }

    /** Console → celular (pasta escolhida no seletor). */
    fun download(entry: EntryInfo, destTree: Uri) {
        val b = _browse.value
        val p = b.profile ?: return
        val dest = safRoot(destTree, true)
        if (dest == null) {
            _notice.value = "O Android não permitiu abrir a pasta de destino."
            return
        }
        val spec = JobSpec(
            "Baixar ${entry.name()} ← ${p.name}", endpoint(p), join(b.path, entry.name()),
            SafEndpoint(app, dest, dest.name ?: "destino"), entry.name(),
        )
        hub.queue.submit(spec.configured())
        _notice.value = "\"${entry.name()}\" entrou na fila de download."
    }

    /** Celular → celular (interno, cartão SD, USB visível ao Android). */
    fun copyLocal(src: Uri, srcIsFolder: Boolean, destTree: Uri) {
        val s = safRoot(src, srcIsFolder)
        val d = safRoot(destTree, true)
        if (s == null || d == null) {
            _notice.value = "O Android não permitiu abrir origem ou destino."
            return
        }
        val name = s.name ?: if (srcIsFolder) "pasta" else "arquivo"
        val spec = JobSpec(
            "Copiar $name", SafEndpoint(app, s, name), "", SafEndpoint(app, d, d.name ?: "destino"), name,
        )
        hub.queue.submit(spec.configured())
        _notice.value = "\"$name\" entrou na fila de cópia."
    }

    fun pause(id: Long) { hub.queue.pause(id) }
    fun resume(id: Long) { hub.queue.resume(id) }
    fun cancel(id: Long) { hub.queue.cancel(id) }
    fun retryFailed(id: Long) { hub.queue.retryFailed(id) }

    private fun join(a: String, b: String) = if (a.isEmpty()) b else "$a/$b"
}
