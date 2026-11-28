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

class X360Application : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: HistoryDatabase by lazy {
        Room.databaseBuilder(this, HistoryDatabase::class.java, "historico.db").build()
    }

    val contentDatabase: ContentDatabase by lazy {
        Room.databaseBuilder(this, ContentDatabase::class.java, "conteudo.db").build()
    }

    val transferHub: TransferHub by lazy { TransferHub() }

    override fun onCreate() {
        super.onCreate()
        // Se o processo morreu no meio de uma operação, o histórico não pode continuar dizendo "em andamento".
        appScope.launch { database.operationDao().markRunningAsInterrupted(System.currentTimeMillis()) }
    }
}
