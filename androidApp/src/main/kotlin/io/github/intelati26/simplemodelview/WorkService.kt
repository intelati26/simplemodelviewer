package io.github.intelati26.simplemodelview

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The foreground service behind the background work of [BackgroundWork] (the Compare backfill): while a task is listed there it keeps the process alive when the app is put away
 * and shows its line, bar and a Stop button in a notification, as [RenderService] does for videos. It starts when a task is shown and ends itself when none is left; when the app is
 * away as a task ends, a second notification says how it ended.
 */
class WorkService : Service() {
    private var watcher: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        if (intent?.action == ACTION_STOP) AppContainer.work.items.value.firstOrNull { !it.finished }?.onStop?.invoke()          // the Stop button of the notification
        ServiceCompat.startForeground(
            this, NOTE_PROGRESS, progressNote(AppContainer.work.items.value.lastOrNull { !it.finished }),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (watcher == null) watcher = scope.launch {
            var said = emptySet<String>()
            AppContainer.work.items.collect { list ->
                val running = list.lastOrNull { !it.finished }
                if (running != null) { notifier().notify(NOTE_PROGRESS, progressNote(running)); return@collect }
                // none left: say how the last one ended when the app is away, then stop
                val ended = list.lastOrNull { it.finished && it.id !in said }
                if (ended != null) { said = said + ended.id; if (!AppContainer.renders.appVisible) doneNote(ended) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }

    private fun notifier() = getSystemService(NotificationManager::class.java)

    private fun open(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun progressNote(item: BackgroundItem?): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(item?.title ?: "Working")
            .setContentText(item?.detail ?: "Starting")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open())
        if (item != null && item.total > 0) b.setProgress(item.total, item.done, false) else b.setProgress(0, 0, true)
        if (item?.onStop != null) b.addAction(0, "Stop", PendingIntent.getService(this, 2, Intent(this, WorkService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        return b.build()
    }

    private fun doneNote(item: BackgroundItem) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        notifier().notify(NOTE_DONE, NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(item.title).setContentText(item.detail)
            .setAutoCancel(true).setContentIntent(open()).build())
    }

    /** Android ends a data-sync service after six hours away from the screen, and the app with it when the service does not stop: the work is stopped. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppContainer.work.items.value.filter { !it.finished }.forEach { it.onStop?.invoke() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val CHANNEL_PROGRESS = "work"
        private const val CHANNEL_DONE = "work_done"
        private const val NOTE_PROGRESS = 43
        private const val NOTE_DONE = 44

        fun start(context: Context) {
            try { context.startForegroundService(Intent(context, WorkService::class.java)) } catch (_: Exception) { /* the work still runs while the app does */ }
        }

        private fun ensureChannels(context: Context) {
            val n = context.getSystemService(NotificationManager::class.java)
            n.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "Background work", NotificationManager.IMPORTANCE_LOW))
            n.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Background work finished", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}
