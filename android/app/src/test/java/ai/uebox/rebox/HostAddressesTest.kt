package ai.uebox.rebox

import ai.uebox.rebox.data.Host
import org.junit.Assert.assertEquals
import org.junit.Test

class HostAddressesTest {
    private fun host(lan: List<String>, reported: List<String>, relay: Boolean = true) = Host(
        id = "h1",
        name = "PC",
        baseUrl = if (relay) "https://relay.example.com" else "http://192.168.1.5:17880",
        relayHostId = "host_abc".takeIf { relay },
        lan = lan,
        lanReported = reported,
    )

    @Test
    fun whatTheComputerReportsComesFirstAndPairedAddressesStay() {
        // 配对时带来的地址里有用户手改进去的（域名、VPN 的内网段地址），电脑自己报不出来，不能被换掉
        val paired = listOf("http://192.168.1.5:17880", "http://10.147.20.5:17880", "https://box.example.com")
        assertEquals(
            listOf("http://192.168.1.9:17880") + paired,
            host(paired, reported = listOf("http://192.168.1.9:17880")).lanUrls,
        )
    }

    @Test
    fun noDuplicates() {
        assertEquals(
            listOf("http://192.168.1.5:17880"),
            host(listOf("http://192.168.1.5:17880"), reported = listOf("http://192.168.1.5:17880")).lanUrls,
        )
    }

    @Test
    fun oldRecordsOnlyHaveTheBaseUrl() {
        assertEquals(listOf("http://192.168.1.5:17880"), host(emptyList(), emptyList(), relay = false).lanUrls)
        assertEquals(
            listOf("http://192.168.1.9:17880", "http://192.168.1.5:17880"),
            host(emptyList(), listOf("http://192.168.1.9:17880"), relay = false).lanUrls,
        )
        assertEquals(emptyList<String>(), host(emptyList(), emptyList()).lanUrls)
    }
}
