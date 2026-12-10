package ai.uebox.rebox.ui.play

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URI

/** 发布出去的试玩：GDBox 的 `<26 位>.gdbox.app`，工作台的 `play-<id>.uebox.ai` */
object Playtest {
    private val hosts = listOf(
        Regex("""[a-z2-7]{26}\.gdbox\.app"""),
        Regex("""play-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\.uebox\.ai"""),
    )
    private val gdboxLink = Regex("""https://[a-z2-7]{26}\.gdbox\.app/?""")

    fun isPlaytestUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        return uri.scheme == "https" && hosts.any { it.matches(host) }
    }

    /** 回复里提到的那一个 GDBox 试玩链接；没有或提到好几个都回 null */
    fun linkIn(text: String): String? =
        gdboxLink.findAll(text).map { it.value.removeSuffix("/") + "/" }.distinct().singleOrNull()

    fun open(context: Context, url: String) {
        context.startActivity(Intent(context, PlayActivity::class.java).setData(Uri.parse(url)))
    }
}
