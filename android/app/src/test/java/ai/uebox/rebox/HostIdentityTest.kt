package ai.uebox.rebox

import ai.uebox.rebox.data.Host
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 重新扫码时认出是同一台电脑 */
class HostIdentityTest {
    private fun host(name: String, product: String?, relay: String? = null) =
        Host(id = "x", name = name, baseUrl = "http://192.168.1.5:17880", relayHostId = relay, product = product)

    @Test
    fun `relay hosts match by relay host id`() {
        assertTrue(host("A", "GDBox", "h1").sameComputer(host("A", "GDBox", "h1")))
        assertFalse(host("A", "GDBox", "h1").sameComputer(host("A", "GDBox", "h2")))
    }

    @Test
    fun `same computer name but different product is a different host`() {
        assertFalse(host("DESKTOP-1", "GDBox", "h1").sameComputer(host("DESKTOP-1", "UEBox", "h2")))
        assertFalse(host("DESKTOP-1", "GDBox").sameComputer(host("DESKTOP-1", "UEBox")))
    }

    @Test
    fun `lan only hosts match by product and computer name`() {
        assertTrue(host("DESKTOP-1", "GDBox").sameComputer(host("desktop-1", "GDBox")))
        assertTrue(host("DESKTOP-1", "GDBox").sameComputer(host("DESKTOP-1", "GDBox", "h1")))
        assertFalse(host("DESKTOP-1", "GDBox").sameComputer(host("DESKTOP-2", "GDBox")))
    }
}
