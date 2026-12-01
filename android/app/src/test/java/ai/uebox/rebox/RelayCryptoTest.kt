package ai.uebox.rebox

import ai.uebox.rebox.net.RelayCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelayCryptoTest {
    private val key = "BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc"
    private val hostId = "host_abcdefghijklmnopqrstuvwxyz"

    /** 桌面端（Node 的 aes-256-gcm）封出来的一帧 */
    private val fromDesktop =
        "djWQ-9wBW0k44AEI0NVIA6nWP2yPOqpgWhckMZKom6xNvKpi_cn4FH3biPboeO6Lz0bGs-SXh7f215Z8rdQ8o1I"

    @Test
    fun opensDesktopFrame() {
        assertEquals("""{"kind":"hello","nonce":"n1","seq":1}""", RelayCrypto(key, hostId).open(fromDesktop))
    }

    @Test
    fun roundTrip() {
        val crypto = RelayCrypto(key, hostId)
        assertEquals("hi", crypto.open(crypto.seal("hi")))
    }

    @Test
    fun rejectsOtherHostOrTampering() {
        assertNull(RelayCrypto(key, "host_zzzzzzzzzzzzzzzzzzzzzzzz").open(fromDesktop))
        val tampered = fromDesktop.dropLast(2) + "AA"
        assertNull(RelayCrypto(key, hostId).open(tampered))
    }
}
