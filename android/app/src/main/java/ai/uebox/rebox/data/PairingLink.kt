package ai.uebox.rebox.data

import java.net.URI

/**
 * 桌面端给的配对链接（docs/PROTOCOL.md 第 2 节）。两种：
 * - 局域网：`http://192.168.1.5:17880/?code=ABCD2345&lan=10.0.0.8:17880`
 * - 中转：`https://relay.example.com/relay/h/<主机 id>/#k=<密钥>&code=ABCD2345&lan=192.168.1.5:17880`
 *
 * `lan` 是电脑的其他局域网地址，连接时都试一遍，通了就不走中转。
 * `relays` 是电脑同时连着的其余中转（如 `https://relay.ue5box.com`），手机挑通得快的那台。
 */
data class PairingLink(
    val baseUrl: String,
    val code: String,
    val relayHostId: String? = null,
    val relayKey: String? = null,
    /** 局域网候选地址，`http://地址:端口`。局域网链接的第一个就是链接本身 */
    val lan: List<String> = emptyList(),
    /** 其余中转的地址（不含 [baseUrl]） */
    val relays: List<String> = emptyList(),
) {
    companion object {
        private val RELAY_PATH = Regex("^/relay/h/([A-Za-z0-9_-]{22,64})/?$")
        private val CODE = Regex("^[A-Za-z0-9]{4,16}$")

        /** 从一段文字里找出配对链接。找不到回 null */
        fun find(text: String): PairingLink? =
            Regex("""https?://\S+""").findAll(text).firstNotNullOfOrNull { parse(it.value) }

        fun parse(raw: String): PairingLink? {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host ?: return null
            val origin = buildString {
                append(scheme).append("://").append(host)
                if (uri.port != -1) append(':').append(uri.port)
            }
            val relay = RELAY_PATH.find(uri.rawPath ?: "")
            return if (relay != null) {
                val params = query(uri.rawFragment)
                val key = params["k"]?.takeIf { it.isNotBlank() } ?: return null
                val code = params["code"]?.takeIf { CODE.matches(it) } ?: return null
                PairingLink(
                    origin,
                    code.uppercase(),
                    relay.groupValues[1],
                    key,
                    lanList(params["lan"]),
                    relayList(params["relays"]) - origin,
                )
            } else {
                val params = query(uri.rawQuery)
                val code = params["code"]?.takeIf { CODE.matches(it) } ?: return null
                val lan = (listOf(origin) + lanList(params["lan"])).distinct()
                PairingLink(origin, code.uppercase(), lan = lan)
            }
        }

        private val LAN_ENTRY = Regex("""^[A-Za-z0-9.\-]+:\d{1,5}$""")

        private fun lanList(raw: String?): List<String> =
            raw.orEmpty().split(',').map { it.trim() }.filter { LAN_ENTRY.matches(it) }.map { "http://$it" }.distinct()

        private val ORIGIN = Regex("""^https?://[A-Za-z0-9.\-]+(:\d{1,5})?$""")

        private fun relayList(raw: String?): List<String> =
            raw.orEmpty().split(',').map { it.trim().trimEnd('/') }.filter { ORIGIN.matches(it) }.distinct()

        private fun query(raw: String?): Map<String, String> =
            raw.orEmpty().split('&').mapNotNull { part ->
                val at = part.indexOf('=')
                if (at <= 0) null
                else part.substring(0, at) to java.net.URLDecoder.decode(part.substring(at + 1), "UTF-8")
            }.toMap()
    }
}
