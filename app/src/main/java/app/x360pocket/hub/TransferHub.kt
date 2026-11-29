package app.x360pocket.hub

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.documentfile.provider.DocumentFile
import app.x360pocket.ftp.FtpConfig
import app.x360pocket.storage.SafEndpoint
import app.x360pocket.transfer.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class TransferLocation(
    val label: String,
    val uri: String? = null,
    val folder: Boolean = true,
    val profile: FtpProfile? = null,
) {
    fun open(context: Context, profiles: FtpProfileStore): Endpoint {
        profile?.let { p ->
            return FtpEndpoint(FtpConfig(p.host, p.port, p.user, ""), p.basePath) {
                val current = profiles.list().firstOrNull { it.id == p.id }
                if (current == null || current.host != p.host || current.port != p.port || current.user != p.user) null
                else profiles.password(p.id)
            }
        }
        val address = Uri.parse(requireNotNull(uri))
        val document = if (folder) DocumentFile.fromTreeUri(context, address)
            else DocumentFile.fromSingleUri(context, address)
        return SafEndpoint(context, document ?: throw IOException("Escolha novamente o armazenamento."), label)
    }

    fun json(): JSONObject = JSONObject().put("label", label).put("uri", uri).put("folder", folder).apply {
        profile?.let { put("ftp", JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
            .put("port", it.port).put("user", it.user).put("base", it.basePath)) }
    }

    companion object {
        fun read(o: JSONObject): TransferLocation = TransferLocation(o.getString("label"), o.text("uri"),
            o.optBoolean("folder", true), o.optJSONObject("ftp")?.let {
                FtpProfile(it.getString("id"), it.getString("name"), it.getString("host"),
                    it.getInt("port"), it.getString("user"), it.getString("base"))
            })
    }
}

internal data class TransferRequest(
    val label: String,
    val source: TransferLocation,
    val sourcePath: String,
    val destination: TransferLocation,
    val destinationPath: String,
    val conflict: ConflictPolicy,
    val verify: VerifyMode,
) {
    fun spec(context: Context, profiles: FtpProfileStore) = JobSpec(label, source.open(context, profiles), sourcePath,
        destination.open(context, profiles), destinationPath).conflict(conflict).verify(verify)

    fun json() = JSONObject().put("label", label).put("source", source.json()).put("sourcePath", sourcePath)
        .put("destination", destination.json()).put("destinationPath", destinationPath)
        .put("conflict", conflict.name).put("verify", verify.name)

    companion object {
        fun read(o: JSONObject) = TransferRequest(o.getString("label"), TransferLocation.read(o.getJSONObject("source")),
            o.getString("sourcePath"), TransferLocation.read(o.getJSONObject("destination")),
            o.getString("destinationPath"), ConflictPolicy.valueOf(o.getString("conflict")), VerifyMode.valueOf(o.getString("verify")))
    }
}

class TransferHub(private val context: Context) {
    private data class Saved(val file: AtomicFile, val request: TransferRequest, var lastWrite: Long = 0L)

    private val directory = File(context.filesDir, "transferencias")
    private val profiles = FtpProfileStore(context)
    private val records = LinkedHashMap<Long, Saved>()
    private var loaded = false
    private val _jobs = MutableStateFlow<List<JobSnapshot>>(emptyList())
    val jobs = _jobs.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()
    val queue = TransferQueue(null, TransferListener(::changed))
    private val settings = context.getSharedPreferences("transfer_settings", Context.MODE_PRIVATE)
    private val _parallelism = MutableStateFlow(settings.getInt("parallelism", 1).coerceIn(1, 4))
    val parallelism = _parallelism.asStateFlow()

    init { queue.setParallelism(_parallelism.value) }

    fun setParallelism(value: Int) {
        queue.setParallelism(value)
        _parallelism.value = value
        settings.edit().putInt("parallelism", value).apply()
    }

    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        // AtomicFile can leave a .bak after an interrupted write on some Android versions.
        directory.listFiles().orEmpty().map { File(directory, it.name.removeSuffix(".bak")) }.distinct()
            .filter { it.name.endsWith(".job") }.sortedBy { it.name }.forEach { file ->
                try {
                    val atomic = AtomicFile(file)
                    DataInputStream(atomic.openRead().buffered()).use { input ->
                        val request = TransferRequest.read(JSONObject(input.readUTF()))
                        val id = queue.restore(request.spec(context, profiles), CheckpointCodec.read(input))
                        records[id] = Saved(atomic, request)
                    }
                } catch (e: Exception) {
                    _notice.value = "Parte do histórico de transferências não pôde ser recuperada."
                }
            }
        publish()
    }

    @Synchronized
    internal fun submit(request: TransferRequest): Long {
        load()
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Não foi possível criar o histórico.")
        val spec = request.spec(context, profiles)
        val saved = Saved(AtomicFile(File(directory, "${System.currentTimeMillis()}-${UUID.randomUUID()}.job")), request)
        val initial = TransferCheckpoint(JobState.QUEUED, null, emptyList(), null, emptyList())
        persist(saved, initial)
        val id = queue.restore(spec, initial)
        records[id] = saved
        queue.resume(id)
        publish()
        return id
    }

    @Synchronized
    private fun changed(event: JobSnapshot) {
        val record = records[event.id] ?: return
        val current = event
        val previous = _jobs.value.find { it.id == event.id }
        val now = android.os.SystemClock.elapsedRealtime()
        if (previous?.state != current.state || now - record.lastWrite >= 2_000L) {
            try {
                persist(record, queue.checkpoint(event.id) ?: return)
                record.lastWrite = now
            } catch (e: IOException) {
                _notice.value = "Não foi possível salvar o progresso de «${current.label}»."
            }
        }
        publish()
    }

    private fun publish() { _jobs.value = queue.snapshots() }

    private fun persist(record: Saved, checkpoint: TransferCheckpoint) {
        val stream = record.file.startWrite()
        try {
            val output = DataOutputStream(stream.buffered())
            output.writeUTF(record.request.json().toString())
            CheckpointCodec.write(output, checkpoint)
            output.flush()
            record.file.finishWrite(stream)
        } catch (e: Exception) {
            record.file.failWrite(stream)
            throw e
        }
    }
}

private fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)
