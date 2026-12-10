package ai.uebox.rebox.ui.chat

import ai.uebox.rebox.data.ChatMessage
import ai.uebox.rebox.R
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent

private const val UUID_PATTERN = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
private val gameUrl = Regex("https://play-($UUID_PATTERN)\\.uebox\\.ai/v/$UUID_PATTERN/index\\.html")
private val revisionLine = Regex("源码 ([0-9a-f]{12,64})")

internal class PlaytestReceipt private constructor(val url: String, val revision: String?) {
    fun open(context: Context) {
        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                .build()
                .launchUrl(context, Uri.parse(url))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.playtest_no_browser, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        fun from(chatId: String?, message: ChatMessage): PlaytestReceipt? {
            if (message.role != "assistant" || chatId?.startsWith("workstation-") != true) return null
            val lines = message.text.trim().lines().map { it.trim() }
            // Earlier workstation releases emitted the same permalink without a revision.
            if (lines.size !in 2..3 || lines.first() != "公网试玩已就绪。") return null
            val match = gameUrl.matchEntire(lines.last()) ?: return null
            if (chatId != "workstation-" + match.groupValues[1]) return null
            val revision = if (lines.size == 3) {
                revisionLine.matchEntire(lines[1])?.groupValues?.get(1) ?: return null
            } else null
            return PlaytestReceipt(match.value, revision)
        }
    }
}
