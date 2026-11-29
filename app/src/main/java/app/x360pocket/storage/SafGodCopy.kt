package app.x360pocket.storage

import app.x360pocket.content.ContentCopier
import app.x360pocket.content.CopyProgress
import app.x360pocket.content.GodContentSet
import app.x360pocket.content.TreeNode
import java.io.IOException

/** Copia e confere cada parte, grava o cabeçalho por último e limpa a saída criada em caso de erro. */
fun copyGodToSaf(header: TreeNode, data: TreeNode?, sink: SafContentSink, relative: String, progress: CopyProgress) {
    val parts = GodContentSet.verify(header, data)
    val dataPath = "$relative.data"
    if (sink.exists(relative) || sink.exists(dataPath)) throw IOException("Já existe um pacote ou pasta .data para esse Media ID.")
    sink.ensureDirectory(relative.substringBeforeLast('/'))
    val created = sink.createFreshDirectory(dataPath)
    val total = header.length() + parts.sumOf { it.length() }
    var done = 0L
    try {
        for (entry in parts + header) {
            val target = if (entry === header) relative else "$dataPath/${entry.name()}"
            val offset = done
            entry.open().use { input ->
                ContentCopier.copy(input, entry.length(), sink, target, object : CopyProgress {
                    override fun onBytes(bytes: Long, ignored: Long) = progress.onBytes(offset + bytes, total)
                    override fun isCancelled() = progress.isCancelled()
                })
            }
            done += entry.length()
        }
    } catch (e: Exception) {
        runCatching {
            if (!created.delete() && created.exists()) throw IOException("Não foi possível remover as partes parciais.")
        }.exceptionOrNull()?.let(e::addSuppressed)
        throw e
    }
}
