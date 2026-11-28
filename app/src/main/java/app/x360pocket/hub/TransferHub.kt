package app.x360pocket.hub

import app.x360pocket.transfer.JobSnapshot
import app.x360pocket.transfer.TransferListener
import app.x360pocket.transfer.TransferQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Dono único da fila de transferências (vive enquanto o processo viver) e ponte para a interface:
 * a fila notifica na própria thread; aqui os estados viram um StateFlow.
 * Sem serviço em primeiro plano ainda: com o app fechado pelo sistema a fila para (parciais são retomáveis).
 */
class TransferHub {
    private val latest = ConcurrentHashMap<Long, JobSnapshot>()
    private val _jobs = MutableStateFlow<List<JobSnapshot>>(emptyList())
    val jobs: StateFlow<List<JobSnapshot>> = _jobs.asStateFlow()

    val queue: TransferQueue = TransferQueue(
        TransferQueue.Config.defaults(),
        TransferListener { s ->
            latest[s.id] = s
            _jobs.value = latest.values.sortedBy { it.id }
        },
    )
}
