package ai.uebox.rebox.data

import java.net.URI

/**
 * 桌面端给的配对链接。两种：
 * - 局域网：`http://192.168.1.5:17880/?code=ABCD2345`
 * - 中转：`https://relay.example.com/relay/h/<主机 id>/#k=<密钥>&code=ABCD2345`
 */
data class PairingLink(
    val baseUrl: String,
    val code: String,
    val relayHostId: String? = null,
    val relayKey: String? = null,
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
                PairingLink(origin, code.uppercase(), relay.groupValues[1], key)
            } else {
                val code = query(uri.rawQuery)["code"]?.takeIf { CODE.matches(it) } ?: return null
                PairingLink(origin, code.uppercase())
            }
        }

        private fun query(raw: String?): Map<String, String> =
            raw.orEmpty().split('&').mapNotNull { part ->
                val at = part.indexOf('=')
                if (at <= 0) null
                else part.substring(0, at) to java.net.URLDecoder.decode(part.substring(at + 1), "UTF-8")
            }.toMap()
    }
}
