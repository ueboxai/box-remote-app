package ai.uebox.rebox.service

import ai.uebox.rebox.ReboxApp
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 通知上直接点「批准」「拒绝」 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra(EXTRA_CHAT_ID) ?: return
        val toolCallId = intent.getStringExtra(EXTRA_TOOL_CALL_ID) ?: return
        val verdict = intent.getStringExtra(EXTRA_VERDICT) ?: return
        NotificationManagerCompat.from(context).cancel(toolCallId.hashCode())
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReboxApp.instance.remote.approve(chatId, toolCallId, verdict)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_CHAT_ID = "chatId"
        const val EXTRA_TOOL_CALL_ID = "toolCallId"
        const val EXTRA_VERDICT = "verdict"
    }
}
