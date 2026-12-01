package ai.uebox.rebox

import ai.uebox.rebox.data.PairingLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingLinkTest {
    @Test
    fun lanLink() {
        val link = PairingLink.parse("http://192.168.1.5:17880/?code=abcd2345")!!
        assertEquals("http://192.168.1.5:17880", link.baseUrl)
        assertEquals("ABCD2345", link.code)
        assertNull(link.relayHostId)
    }

    @Test
    fun relayLink() {
        val link = PairingLink.parse(
            "https://token.example.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=BwcHBwcH&code=ZXCV5678",
        )!!
        assertEquals("https://token.example.com", link.baseUrl)
        assertEquals("host_abcdefghijklmnopqrstuvwxyz", link.relayHostId)
        assertEquals("BwcHBwcH", link.relayKey)
        assertEquals("ZXCV5678", link.code)
    }

    @Test
    fun lanLinkCarriesOtherAddresses() {
        val link = PairingLink.parse("http://192.168.31.88:17880/?code=ABCD2345&lan=10.0.0.5:17880,bad,172.19.32.1:17880")!!
        assertEquals(
            listOf("http://192.168.31.88:17880", "http://10.0.0.5:17880", "http://172.19.32.1:17880"),
            link.lan,
        )
    }

    @Test
    fun relayLinkCarriesLanAddresses() {
        val link = PairingLink.parse(
            "https://relay.example.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=KEY&code=ZXCV5678&lan=192.168.31.88:17880",
        )!!
        assertEquals("host_abcdefghijklmnopqrstuvwxyz", link.relayHostId)
        assertEquals(listOf("http://192.168.31.88:17880"), link.lan)
    }

    @Test
    fun findsLinkInsideText() {
        val link = PairingLink.find("打开这个：http://10.0.0.2:17880/?code=QWER2345 谢谢")
        assertEquals("QWER2345", link?.code)
    }

    @Test
    fun rejectsOtherLinks() {
        assertNull(PairingLink.parse("https://example.com/"))
        assertNull(PairingLink.parse("https://x.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#code=ABCD2345"))
        assertNull(PairingLink.parse("ftp://1.2.3.4/?code=ABCD2345"))
    }

    @Test
    fun relayLinkCarriesOtherRelays() {
        val link = PairingLink.parse(
            "https://token.uebox.ai/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=KEY&code=ZXCV5678" +
                "&relays=https://relay.ue5box.com,javascript:alert(1),https://token.uebox.ai/",
        )!!
        assertEquals("https://token.uebox.ai", link.baseUrl)
        assertEquals(listOf("https://relay.ue5box.com"), link.relays)
    }
}
