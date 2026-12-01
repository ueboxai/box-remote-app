package ai.uebox.rebox.service

import ai.uebox.rebox.MainActivity
import ai.uebox.rebox.R
import ai.uebox.rebox.ReboxApp
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService

/**
 * 在后台保住推送连接的前台服务。本身不干活：连接和提醒都在 [ai.uebox.rebox.core.Remote]
 * 和 [Notifier] 里，这里只让系统别把进程收掉。
 */
class LiveService : LifecycleService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val notification = NotificationCompat.Builder(this, Notifier.CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.live_title, ReboxApp.instance.remote.host.value?.name ?: getString(R.string.app_name)))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        runCatching { ServiceCompat.startForeground(this, LIVE_ID, notification, type) }
            .onFailure { stopSelf() }
        return START_STICKY
    }

    companion object {
        private const val LIVE_ID = 1

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, LiveService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveService::class.java))
        }
    }
}
