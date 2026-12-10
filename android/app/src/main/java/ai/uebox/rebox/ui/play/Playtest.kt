package ai.uebox.rebox.ui.play

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import java.net.URI

/** 发布出去的试玩：GDBox 的 `<26 位>.gdbox.app`，工作台的 `play-<id>.uebox.ai` */
object Playtest {
    private val hosts = listOf(
        Regex("""[a-z2-7]{26}\.gdbox\.app"""),
        Regex("""play-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\.uebox\.ai"""),
    )
    private val gdboxLink = Regex("""https://[a-z2-7]{26}\.gdbox\.app/?""")

    /** 给 WebView 注入脚本用的来源规则，比 [hosts] 宽，只管注入范围 */
    val origins = setOf("https://*.gdbox.app", "https://*.uebox.ai")

    fun isPlaytestUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        return uri.scheme == "https" && hosts.any { it.matches(host) }
    }

    /** 回复里提到的那一个 GDBox 试玩链接；没有或提到好几个都回 null */
    fun linkIn(text: String): String? =
        gdboxLink.findAll(text).map { it.value.removeSuffix("/") + "/" }.distinct().singleOrNull()

    fun open(context: Context, url: String) {
        context.startActivity(
            Intent(context, PlayActivity::class.java).setData(Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** 界面上任何地方点到试玩链接（正文、运行中的回复、团队报告）都在 Rebox 里打开，别的网址照旧交给浏览器 */
@Composable
fun PlaytestLinks(content: @Composable () -> Unit) {
    val system = LocalUriHandler.current
    val context = LocalContext.current
    val handler = remember(system, context) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (Playtest.isPlaytestUrl(uri)) Playtest.open(context, uri) else system.openUri(uri)
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler, content = content)
}
