package app.x360pocket.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract

/** Mede o volume das pastas locais reconhecidas. Outros provedores podem omitir o espaço. */
fun availableSpace(context: Context, uri: Uri): Long = runCatching {
    if (uri.authority != "com.android.externalstorage.documents") return -1L
    val id = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
    val volume = if (id.equals("primary", ignoreCase = true)) {
        @Suppress("DEPRECATION")
        Environment.getExternalStorageDirectory()
    } else if (Build.VERSION.SDK_INT >= 30) {
        context.getSystemService(StorageManager::class.java).storageVolumes
            .firstOrNull { it.uuid.equals(id, ignoreCase = true) }?.directory
    } else null
    volume?.let { StatFs(it.path).availableBytes } ?: -1L
}.getOrDefault(-1L)
