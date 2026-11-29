package app.x360pocket.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import app.x360pocket.MainActivity
import app.x360pocket.R
import app.x360pocket.X360Application
import app.x360pocket.transfer.JobSnapshot
import app.x360pocket.transfer.JobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Mantém somente a fila ativa em primeiro plano, enquanto a interface pode ficar oculta. */
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hub get() = (application as X360Application).transferHub
    private val manager get() = getSystemService(NotificationManager::class.java)
    private var idle: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotification = 0L
    private var lastJob = -1L
    private var lastState: JobState? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Transferências", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION, notification(null, 0))
        scope.launch {
            hub.jobs.collect { jobs ->
                val active = jobs.filter { !it.state.isTerminal && it.state != JobState.PAUSED }
                if (active.isEmpty()) {
                    wakeLock?.takeIf { it.isHeld }?.release()
                    wakeLock = null
                    if (idle?.isActive != true) idle = launch { delay(if (lastJob < 0) 10_000 else 2_000); stopSelf() }
                } else {
                    idle?.cancel()
                    if (wakeLock?.isHeld != true) {
                        wakeLock = getSystemService(PowerManager::class.java)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Set360x:transfer").also { it.acquire() }
                    }
                    val job = active.firstOrNull { it.state == JobState.RUNNING } ?: active.first()
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (job.id != lastJob || job.state != lastState || now - lastNotification >= 1_000) {
                        manager.notify(NOTIFICATION, notification(job, active.size))
                        lastNotification = now
                        lastJob = job.id
                        lastState = job.state
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra("job", -1) ?: -1
        if (id >= 0) scope.launch(Dispatchers.IO) {
            when (intent?.action) {
                "pause" -> hub.queue.pause(id)
                "cancel" -> hub.queue.cancel(id)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as X360Application).pauseTransfers()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(job: JobSnapshot?, count: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.nav_swap_horiz)
            .setContentTitle(if (count > 1) "Set360x · $count transferências" else "Transferência Set360x")
            .setContentText(job?.currentItem ?: job?.label ?: "Preparando a fila")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
        if (job != null) {
            val percent = if (job.totalBytes > 0) (100.0 * job.doneBytes / job.totalBytes).toInt().coerceIn(0, 100) else 0
            builder.setProgress(100, percent, job.totalBytes <= 0)
            for ((action, label) in listOf("pause" to "Pausar", "cancel" to "Cancelar")) {
                val intent = Intent(this, TransferService::class.java).setAction(action).putExtra("job", job.id)
                val pending = PendingIntent.getService(this, job.id.toInt(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(Notification.Action.Builder(null, label, pending).build())
            }
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL = "transfers"
        private const val NOTIFICATION = 360
        fun start(context: Context) {
            context.startForegroundService(Intent(context, TransferService::class.java))
        }
    }
}
