package app.x360pocket.storage

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import app.x360pocket.content.ContentSink
import app.x360pocket.content.TreeNode
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Nó da árvore do SAF para o varredor de conteúdo (somente leitura). */
class SafTreeNode(private val context: Context, val doc: DocumentFile) : TreeNode {
    override fun name(): String = doc.name ?: ""
    override fun isDirectory(): Boolean = doc.isDirectory
    override fun length(): Long = if (doc.isDirectory) -1 else doc.length()
    override fun revision(): String? = doc.lastModified().takeIf { it > 0 }?.let { "${doc.uri}\n$it\n${doc.length()}" }
    override fun children(): List<TreeNode> =
        doc.listFiles().map { SafTreeNode(context, it) }.sortedBy { it.name().lowercase() }

    override fun open(): InputStream =
        context.contentResolver.openInputStream(doc.uri) ?: throw IOException("Não foi possível abrir ${name()}.")
}

/** Segue "a/b/c" a partir de [root]; null se algum trecho não existir. */
fun resolvePath(root: DocumentFile, relative: String): DocumentFile? {
    var cur: DocumentFile = root
    for (seg in relative.split('/')) {
        cur = cur.findFile(seg) ?: return null
    }
    return cur
}

/**
 * Destino de cópia dentro de uma pasta do SAF. Nunca sobrescreve e confere se o provedor manteve o
 * nome pedido (um pacote Xbox renomeado deixaria de ser reconhecido pelo console).
 */
class SafContentSink(private val context: Context, private val root: DocumentFile) : ContentSink {
    override fun exists(relativePath: String): Boolean = resolvePath(root, relativePath) != null

    override fun ensureDirectory(relativePath: String) {
        var cur = root
        for (seg in relativePath.split('/')) {
            val next = cur.findFile(seg)
            cur = when {
                next == null -> {
                    val made = cur.createDirectory(seg) ?: throw IOException("Não foi possível criar a pasta $seg.")
                    if (made.name != seg) {
                        made.delete()
                        throw IOException("O armazenamento alterou o nome da pasta '$seg' para '${made.name}'.")
                    }
                    made
                }
                next.isDirectory -> next
                else -> throw IOException("'$seg' existe e não é uma pasta.")
            }
        }
    }

    fun createFreshDirectory(relativePath: String): DocumentFile {
        val parent = resolvePath(root, relativePath.substringBeforeLast('/'))
            ?: throw IOException("Pasta de destino inexistente.")
        val name = relativePath.substringAfterLast('/')
        if (parent.findFile(name) != null) throw IOException("Já existe: $relativePath")
        val dir = parent.createDirectory(name) ?: throw IOException("Não foi possível criar $relativePath.")
        if (dir.name != name) {
            dir.delete()
            throw IOException("O armazenamento alterou o nome de $relativePath.")
        }
        return dir
    }

    override fun createFile(relativePath: String): OutputStream {
        val idx = relativePath.lastIndexOf('/')
        val parent = if (idx < 0) root else resolvePath(root, relativePath.substring(0, idx))
            ?: throw IOException("Pasta de destino inexistente.")
        val name = relativePath.substring(idx + 1)
        if (parent.findFile(name) != null) throw IOException("Já existe: $relativePath")
        val file = parent.createFile("application/octet-stream", name)
            ?: throw IOException("Não foi possível criar o arquivo $name.")
        if (file.name != name) {
            file.delete()
            throw IOException("O armazenamento alterou o nome do arquivo '$name' para '${file.name}'.")
        }
        val out = context.contentResolver.openOutputStream(file.uri, "w")
        if (out == null) {
            file.delete()
            throw IOException("Não foi possível abrir $name para escrita.")
        }
        return out
    }

    override fun openFile(relativePath: String): InputStream {
        val file = resolvePath(root, relativePath) ?: throw IOException("Arquivo não encontrado: $relativePath")
        return context.contentResolver.openInputStream(file.uri)
            ?: throw IOException("Não foi possível reabrir $relativePath para verificação.")
    }

    override fun delete(relativePath: String) {
        resolvePath(root, relativePath)?.delete()
    }
}
