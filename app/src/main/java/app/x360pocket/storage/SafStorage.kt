package app.x360pocket.storage

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import app.x360pocket.conversion.xdvdfs.ExtractionSink
import app.x360pocket.conversion.xdvdfs.FileChannelSource
import app.x360pocket.conversion.xdvdfs.RandomAccessSource
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Abre a ISO escolhida no seletor do Android como fonte de leitura posicional (sem copiar o arquivo). */
fun openIsoSource(context: Context, uri: Uri): RandomAccessSource {
    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw IOException("Não foi possível abrir o arquivo selecionado.")
    // AutoCloseInputStream é dono do descritor: fechar a fonte fecha tudo uma única vez.
    val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
    val delegate = FileChannelSource(stream.channel)
    return object : RandomAccessSource {
        override fun length(): Long = delegate.length()

        override fun readFully(offset: Long, dst: ByteArray, dstOff: Int, len: Int) =
            delegate.readFully(offset, dst, dstOff, len)

        override fun close() = stream.close()
    }
}

/**
 * Destino da extração dentro de uma pasta escolhida via Storage Access Framework.
 * Recusa sobrescrita e confere se o provedor manteve exatamente o nome pedido.
 */
class SafTreeSink(private val context: Context, private val root: DocumentFile) : ExtractionSink {
    private val dirs = HashMap<String, DocumentFile>().apply { put("", root) }
    private val files = HashMap<String, DocumentFile>()

    override fun isEmpty(): Boolean = root.listFiles().isEmpty()

    private fun split(path: String): Pair<DocumentFile, String> {
        val idx = path.lastIndexOf('/')
        val parentPath = if (idx < 0) "" else path.substring(0, idx)
        val parent = dirs[parentPath] ?: throw IOException("Pasta pai não foi criada: $parentPath")
        return parent to path.substring(idx + 1)
    }

    override fun createDirectory(relativePath: String) {
        val (parent, name) = split(relativePath)
        if (parent.findFile(name) != null) throw IOException("Já existe no destino: $relativePath")
        val dir = parent.createDirectory(name)
            ?: throw IOException("Não foi possível criar a pasta: $relativePath")
        if (dir.name != name) {
            dir.delete()
            throw IOException("O armazenamento alterou o nome da pasta '$name' para '${dir.name}'.")
        }
        dirs[relativePath] = dir
    }

    override fun createFile(relativePath: String): OutputStream {
        val (parent, name) = split(relativePath)
        if (parent.findFile(name) != null) throw IOException("Já existe no destino: $relativePath")
        val file = parent.createFile("application/octet-stream", name)
            ?: throw IOException("Não foi possível criar o arquivo: $relativePath")
        if (file.name != name) {
            file.delete()
            throw IOException("O armazenamento alterou o nome do arquivo '$name' para '${file.name}'.")
        }
        val out = context.contentResolver.openOutputStream(file.uri, "w")
        if (out == null) {
            file.delete()
            throw IOException("Não foi possível abrir o arquivo para escrita: $relativePath")
        }
        files[relativePath] = file
        return out
    }

    override fun openFile(relativePath: String): InputStream {
        val file = files[relativePath] ?: throw IOException("Arquivo desconhecido: $relativePath")
        return context.contentResolver.openInputStream(file.uri)
            ?: throw IOException("Não foi possível reabrir para verificação: $relativePath")
    }

    override fun rollback(createdPaths: List<String>) {
        var first: IOException? = null
        for (i in createdPaths.indices.reversed()) {
            val doc = files[createdPaths[i]] ?: dirs[createdPaths[i]]
            try {
                doc?.delete()
            } catch (e: Exception) {
                if (first == null) first = IOException("Falha ao limpar ${createdPaths[i]}: ${e.message}")
            }
        }
        first?.let { throw it }
    }
}
