package app.x360pocket

import android.app.Application
import androidx.room.Room
import app.x360pocket.data.ContentDatabase
import app.x360pocket.data.HistoryDatabase
import app.x360pocket.hub.TransferHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

class X360Application : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processStartedAt = System.currentTimeMillis()

    val database: HistoryDatabase by lazy {
        Room.databaseBuilder(this, HistoryDatabase::class.java, "historico.db").build()
    }

    val contentDatabase: ContentDatabase by lazy {
        Room.databaseBuilder(this, ContentDatabase::class.java, "conteudo.db").build()
    }

    val godStagingDirectory by lazy {
        val directory = cacheDir.resolve("god-conversion")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Pasta temporária GOD indisponível.")
        directory
    }

    internal fun abandonedGodStages(): List<java.io.File> = godStagingDirectory.listFiles().orEmpty().filter {
        it.isDirectory && it.name.matches(Regex("set360x-god-[0-9]+")) && it.lastModified() < processStartedAt
    }

    val transferHub: TransferHub by lazy { TransferHub(this) }

    internal fun pauseTransfers() {
        appScope.launch { transferHub.jobs.value.forEach { transferHub.queue.pause(it.id) } }
    }

    override fun onCreate() {
        super.onCreate()
        // Se o processo morreu no meio de uma operação, o histórico não pode continuar dizendo "em andamento".
        appScope.launch { database.operationDao().markRunningAsInterrupted(System.currentTimeMillis()) }
        appScope.launch { transferHub.load() }
    }
}
