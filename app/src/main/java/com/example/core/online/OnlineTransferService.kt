package com.example.core.online

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ui.components.formatBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** Keeps running online transfers alive in the background and shows their measured progress. */
class OnlineTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val controller = OnlineController.get(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, PROGRESS_ID, progress(controller.state.value), type)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ogshare:online-transfer")
            .apply { acquire(MAX_WAKE_MS) }
        scope.launch {
            controller.state.conflate().collect { state ->
                if (!state.transferring) return@collect stopSelf()
                getSystemService(NotificationManager::class.java).notify(PROGRESS_ID, progress(state))
                delay(1000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    /** Android limits background data transfer time. The transfer pauses with the process and resumes later. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun progress(state: OnlineSnapshot): android.app.Notification {
        val running = state.session?.peers.orEmpty().flatMap { it.transfers }.filter { !it.status.finished && it.status != OnlineTransferStatus.OFFERED }
        val total = running.sumOf { it.totalBytes }
        val done = running.sumOf { it.doneBytes }
        val speed = running.sumOf { it.bytesPerSecond }
        val text = "${formatBytes(done)} of ${formatBytes(total)}" + if (speed > 0) " · ${formatBytes(speed.toLong())}/s" else ""
        return builder(this, CHANNEL_PROGRESS)
            .setContentTitle(running.singleOrNull()?.let { "${if (it.sending) "Sending" else "Receiving"} ${title(it)}" } ?: "Transferring files")
            .setContentText(text)
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL_PROGRESS = "online_progress"
        private const val CHANNEL_RESULT = "online_result"
        private const val PROGRESS_ID = 4100
        private const val MAX_WAKE_MS = 6L * 60 * 60 * 1000

        private fun title(transfer: OnlineTransferSnapshot): String =
            transfer.fileNames.singleOrNull() ?: "${transfer.fileNames.size} files"

        private fun builder(context: Context, channel: String): NotificationCompat.Builder {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java).createNotificationChannels(
                    listOf(
                        NotificationChannel(CHANNEL_PROGRESS, "Online transfers in progress", NotificationManager.IMPORTANCE_LOW),
                        NotificationChannel(CHANNEL_RESULT, "Finished online transfers", NotificationManager.IMPORTANCE_DEFAULT)
                    )
                )
            }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_online_transfer).setContentIntent(open).setAutoCancel(true)
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, OnlineTransferService::class.java))
            } catch (error: IllegalStateException) {
                // Not allowed from the background. The transfer still runs while the process lives.
                Log.w("OgOnline", "Transfer service not started: ${error.message}")
            }
        }

        /** The system drops this silently when notifications are not allowed. */
        fun notifyFinished(context: Context, peerName: String, transfer: OnlineTransferSnapshot) {
            val text = when (transfer.status) {
                OnlineTransferStatus.COMPLETED -> if (transfer.sending) "Sent to $peerName" else "Received from $peerName"
                OnlineTransferStatus.FAILED -> "Failed: ${transfer.error ?: "the transfer stopped"}"
                else -> return
            }
            context.getSystemService(NotificationManager::class.java)
                .notify(transfer.id.hashCode(), builder(context, CHANNEL_RESULT).setContentTitle(title(transfer)).setContentText(text).build())
        }
    }
}
