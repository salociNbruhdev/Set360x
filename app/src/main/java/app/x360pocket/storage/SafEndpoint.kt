package app.x360pocket.storage

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import app.x360pocket.transfer.Endpoint
import app.x360pocket.transfer.EntryInfo
import app.x360pocket.transfer.PathUtil
import app.x360pocket.transfer.TransferException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Pasta (ou arquivo único) escolhida no seletor do Android — armazenamento interno, cartão SD ou USB visível
 * ao sistema — como origem/destino da fila de transferências.
 *
 * Limitações conhecidas: não retoma GRAVAÇÃO (provedores SAF não garantem modo "append"), então um parcial
 * neste lado recomeça do zero; a leitura a partir de um deslocamento é suportada. Renomear só funciona dentro
 * da mesma pasta (é o que a fila usa: "nome.x360part" → "nome").
 */
class SafEndpoint(
    private val context: Context,
    private val root: DocumentFile,
    private val title: String,
) : Endpoint {
    private val warnings = ArrayList<String>()

    override fun label(): String = title
    override fun concurrencyRoot(): String? {
        val uri = root.uri
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = runCatching { android.provider.DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "")
        return "saf:${volume.lowercase(java.util.Locale.ROOT)}/${path.lowercase(java.util.Locale.ROOT)}".trimEnd('/')
    }
    override fun usableSpace(): Long = availableSpace(context, root.uri)

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: TransferException) {
        throw e
    } catch (e: SecurityException) {
        throw TransferException(TransferException.Kind.PERMANENT, "Sem permissão no armazenamento: ${e.message}", e)
    } catch (e: IOException) {
        throw TransferException(TransferException.Kind.PERMANENT, "Falha no armazenamento: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw TransferException(TransferException.Kind.PERMANENT, "Armazenamento recusou a operação: ${e.message}", e)
    }

    /** "" = a própria raiz (pasta ou arquivo único). */
    private fun docAt(rel: String): DocumentFile? {
        PathUtil.validateRelative(rel)
        var cur = root
        if (rel.isEmpty()) return cur
        for (seg in rel.split('/')) {
            cur = cur.findFile(seg) ?: return null
        }
        return cur
    }

    override fun stat(path: String): EntryInfo? = io {
        val d = docAt(path) ?: return@io null
        if (d.isDirectory) EntryInfo(d.name ?: "", true, -1) else EntryInfo(d.name ?: "", false, d.length())
    }

    override fun list(dir: String): List<EntryInfo> = io {
        val d = docAt(dir) ?: throw TransferException(TransferException.Kind.NOT_FOUND, "Pasta não encontrada: $dir")
        val out = ArrayList<EntryInfo>()
        for (c in d.listFiles()) {
            val n = c.name
            if (n == null) {
                warnings.add("Item sem nome em '$dir' foi ignorado pelo provedor de armazenamento.")
                continue
            }
            out.add(EntryInfo(n, c.isDirectory, if (c.isDirectory) -1 else c.length()))
        }
        out.sortBy { it.name() }
        out
    }

    override fun mkdirs(dir: String) = io {
        PathUtil.validateRelative(dir)
        if (dir.isEmpty()) return@io
        var cur = root
        for (seg in dir.split('/')) {
            val next = cur.findFile(seg)
            cur = when {
                next == null -> {
                    val made = cur.createDirectory(seg)
                        ?: throw TransferException(TransferException.Kind.PERMANENT, "Não foi possível criar a pasta $seg.")
                    if (made.name != seg) {
                        made.delete()
                        throw TransferException(
                            TransferException.Kind.PERMANENT,
                            "O armazenamento alterou o nome da pasta '$seg' para '${made.name}'.",
                        )
                    }
                    made
                }
                next.isDirectory -> next
                else -> throw TransferException(TransferException.Kind.ALREADY_EXISTS, "'$seg' existe e não é uma pasta.")
            }
        }
    }

    override fun delete(path: String) = io {
        val d = docAt(path) ?: return@io
        if (!d.delete() && d.exists()) {
            throw TransferException(TransferException.Kind.PERMANENT, "Não foi possível apagar $path.")
        }
    }

    override fun rename(from: String, to: String) = io {
        val src = docAt(from) ?: throw TransferException(TransferException.Kind.NOT_FOUND, "Não encontrado: $from")
        if (docAt(to) != null) throw TransferException(TransferException.Kind.ALREADY_EXISTS, "Já existe: $to")
        if (PathUtil.parent(from) != PathUtil.parent(to)) {
            throw TransferException(TransferException.Kind.UNSUPPORTED, "Renomear entre pastas diferentes não é suportado no SAF.")
        }
        val newName = PathUtil.nameOf(to)
        if (!src.renameTo(newName) || src.name != newName) {
            throw TransferException(
                TransferException.Kind.PERMANENT,
                "O armazenamento não manteve o nome '$newName' (ficou '${src.name}').",
            )
        }
    }

    override fun supportsResume(): Boolean = false
    override fun supportsResumeRead(): Boolean = true
    override fun supportsResumeWrite(): Boolean = false
    override fun canPull(): Boolean = true
    override fun canPushStream(): Boolean = true

    override fun openRead(path: String, offset: Long): InputStream = io {
        val d = docAt(path) ?: throw TransferException(TransferException.Kind.NOT_FOUND, "Não encontrado: $path")
        val input = context.contentResolver.openInputStream(d.uri)
            ?: throw TransferException(TransferException.Kind.PERMANENT, "Não foi possível abrir $path para leitura.")
        var left = offset
        try {
            while (left > 0) {
                val skipped = input.skip(left)
                if (skipped <= 0) {
                    if (input.read() < 0) throw TransferException(TransferException.Kind.PERMANENT, "Arquivo menor que o ponto de retomada.")
                    left--
                } else {
                    left -= skipped
                }
            }
        } catch (e: IOException) {
            input.close()
            throw e
        } catch (e: TransferException) {
            input.close()
            throw e
        }
        input
    }

    override fun openWrite(path: String, offset: Long): OutputStream = io {
        if (offset > 0) {
            throw TransferException(TransferException.Kind.RESUME_UNSUPPORTED, "Este armazenamento não retoma gravações.")
        }
        PathUtil.validateRelative(path)
        val parent = docAt(PathUtil.parent(path))
            ?: throw TransferException(TransferException.Kind.NOT_FOUND, "Pasta de destino inexistente.")
        val name = PathUtil.nameOf(path)
        if (parent.findFile(name) != null) throw TransferException(TransferException.Kind.ALREADY_EXISTS, "Já existe: $path")
        val file = parent.createFile("application/octet-stream", name)
            ?: throw TransferException(TransferException.Kind.PERMANENT, "Não foi possível criar o arquivo $name.")
        if (file.name != name) {
            file.delete()
            throw TransferException(
                TransferException.Kind.PERMANENT,
                "O armazenamento alterou o nome do arquivo '$name' para '${file.name}'.",
            )
        }
        context.contentResolver.openOutputStream(file.uri, "w") ?: run {
            file.delete()
            throw TransferException(TransferException.Kind.PERMANENT, "Não foi possível abrir $name para escrita.")
        }
    }

    override fun drainWarnings(): List<String> {
        val out = ArrayList(warnings)
        warnings.clear()
        return out
    }
}
