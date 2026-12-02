package ai.uebox.rebox.service

import ai.uebox.rebox.MainActivity
import ai.uebox.rebox.R
import ai.uebox.rebox.core.Alert
import ai.uebox.rebox.core.Remote
import ai.uebox.rebox.data.HostStore
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 后台提醒：审批、提问、一轮跑完。前台时界面自己会显示，不弹系统通知。
 * 开着后台提醒、又有配对过的主机时，起一个前台服务保住推送连接。
 */
class Notifier(
    private val context: Context,
    private val remote: Remote,
    private val store: HostStore,
    private val foreground: StateFlow<Boolean>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager = NotificationManagerCompat.from(context)

    /**
     * 这次在后台期间已经弹过通知的审批、反问。重连后电脑会把还没处理的重发一遍，不能每连一次响一次。
     * 只记真的弹过的：在前台时到的那些没弹过通知，之后退到后台、电脑补发时要弹
     */
    private val notified = mutableSetOf<String>()

    fun start() {
        createChannels()
        scope.launch {
            remote.alerts.collect { alert ->
                val pendingId = when (alert) {
                    is Alert.Approval -> alert.event.toolCallId
                    is Alert.Question -> alert.event.toolCallId
                    else -> null
                }
                when {
                    alert is Alert.Settled -> {
                        notified.remove(alert.toolCallId)
                        show(alert)
                    }
                    foreground.value -> Unit
                    pendingId == null || notified.add(pendingId) -> show(alert)
                }
            }
        }
        // 前台服务只能在界面可见时起（Android 12 起后台不许起），所以开着后台提醒就一直挂着，
        // 不等退到后台再起
        scope.launch {
            combine(foreground, store.backgroundAlerts, remote.host) { fg, bg, host -> Triple(fg, bg, host != null) }
                .distinctUntilChanged()
                .collect { (fg, bg, paired) ->
                    when {
                        !bg || !paired -> LiveService.stop(context)
                        fg -> LiveService.start(context)
                    }
                }
        }
        // 回到前台时把提醒收掉：界面上已经能看到
        scope.launch {
            foreground.collect {
                if (it) {
                    manager.cancelAll()
                    notified.clear()
                }
            }
        }
    }

    private fun createChannels() {
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_ACTION, context.getString(R.string.channel_action), NotificationManager.IMPORTANCE_HIGH),
        )
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, context.getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT),
        )
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_LIVE, context.getString(R.string.channel_live), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
        )
    }

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openChat(chatId: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_CHAT_ID, chatId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun action(chatId: String, toolCallId: String, verdict: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, NotificationActionReceiver::class.java)
                .putExtra(NotificationActionReceiver.EXTRA_CHAT_ID, chatId)
                .putExtra(NotificationActionReceiver.EXTRA_TOOL_CALL_ID, toolCallId)
                .putExtra(NotificationActionReceiver.EXTRA_VERDICT, verdict),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    @Suppress("MissingPermission")
    private fun show(alert: Alert) {
        if (alert is Alert.Settled) {
            manager.cancel(alert.toolCallId.hashCode())
            return
        }
        if (!canPost()) return
        val title = remote.titleOf(alert.chatId) ?: context.getString(R.string.app_name)
        when (alert) {
            is Alert.Approval -> {
                val id = alert.event.toolCallId ?: return
                val notification = NotificationCompat.Builder(context, CHANNEL_ACTION)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.notify_approval))
                    .setContentText("${alert.event.toolName.orEmpty()} · $title")
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    // 重连后电脑会把还在等的补发一遍：同一条只响一次
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .setContentIntent(openChat(alert.chatId, id.hashCode()))
                    .apply {
                        if (remote.host.value?.canOperate == true) {
                            addAction(0, context.getString(R.string.approve), action(alert.chatId, id, "approve", id.hashCode() + 1))
                            addAction(0, context.getString(R.string.reject), action(alert.chatId, id, "reject", id.hashCode() + 2))
                        }
                    }
                    .build()
                manager.notify(id.hashCode(), notification)
            }
            is Alert.Question -> {
                val id = alert.event.toolCallId ?: return
                val question = alert.event.questions.firstOrNull()?.question.orEmpty()
                manager.notify(
                    id.hashCode(),
                    NotificationCompat.Builder(context, CHANNEL_ACTION)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(context.getString(R.string.notify_question))
                        .setContentText(question.ifBlank { title })
                        .setStyle(NotificationCompat.BigTextStyle().bigText(question.ifBlank { title }))
                        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setOnlyAlertOnce(true)
                        .setAutoCancel(true)
                        .setContentIntent(openChat(alert.chatId, id.hashCode()))
                        .build(),
                )
            }
            is Alert.Finished -> {
                manager.notify(
                    alert.chatId.hashCode(),
                    NotificationCompat.Builder(context, CHANNEL_DONE)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(title)
                        .setContentText(
                            if (alert.failed) alert.message ?: context.getString(R.string.notify_failed)
                            else context.getString(R.string.notify_done),
                        )
                        .setAutoCancel(true)
                        .setContentIntent(openChat(alert.chatId, alert.chatId.hashCode()))
                        .build(),
                )
            }
            is Alert.Settled -> Unit
        }
    }

    companion object {
        const val CHANNEL_ACTION = "action"
        const val CHANNEL_DONE = "done"
        const val CHANNEL_LIVE = "live"
    }
}
