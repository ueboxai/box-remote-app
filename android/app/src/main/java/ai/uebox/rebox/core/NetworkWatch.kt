package ai.uebox.rebox.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address

/**
 * 手机现在用的是哪张网。换了一张（Wi‑Fi ↔ 流量、连上另一个 Wi‑Fi、地址变了）值就变，没网是 null。
 *
 * 换网时旧连接不会马上报错，等心跳发现要几十秒；[Remote] 看这个值一变就立刻重连、重新挑路。
 */
class NetworkWatch(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    private val _current = MutableStateFlow(manager.activeNetwork?.let { describe(it, manager.getLinkProperties(it)) })
    val current: StateFlow<String?> = _current

    init {
        // 注册不上（个别 ROM）就一直是启动时那个值，等于没有这个功能，连接照旧靠心跳和退避
        runCatching {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _current.value = describe(network, manager.getLinkProperties(network))
                }

                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    _current.value = describe(network, properties)
                }

                override fun onLost(network: Network) {
                    _current.value = null
                }
            })
        }
    }

    /** 只看网卡和 IPv4 地址：IPv6 的临时地址、DNS 这些常变，不该每次都重连 */
    private fun describe(network: Network, properties: LinkProperties?): String {
        val addresses = properties?.linkAddresses.orEmpty()
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .sorted()
        return listOf(network.networkHandle.toString(), properties?.interfaceName.orEmpty(), addresses.joinToString(",")).joinToString("|")
    }
}
