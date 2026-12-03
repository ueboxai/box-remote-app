package ai.uebox.rebox

import ai.uebox.rebox.core.UpdateManifest
import ai.uebox.rebox.core.isNewer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun comparesVersionsNumerically() {
        assertTrue(isNewer("0.3.0", "0.2.0"))
        assertTrue(isNewer("0.10.0", "0.9.9"))
        assertTrue(isNewer("1.0", "0.99.99"))
        assertTrue(isNewer("v0.2.1", "0.2.0"))
        assertFalse(isNewer("0.2.0", "0.2.0"))
        assertFalse(isNewer("0.2.0", "0.2"))
        assertFalse(isNewer("0.1.9", "0.2.0"))
        assertFalse(isNewer("0.2.0-beta", "0.2.0"))
    }

    /** 和官网 rebox/dl/manifest.json 的实际内容一致 */
    @Test
    fun parsesSiteManifest() {
        val manifest = Json { ignoreUnknownKeys = true }.decodeFromString<UpdateManifest>(
            """
            {
              "version": "0.2.0",
              "date": "2026-12-03",
              "files": {
                "android": {
                  "name": "rebox-0.2.0.apk",
                  "size": 3180597,
                  "url": "https://dl.uebox.ai/rebox/dl/latest/rebox.apk",
                  "versioned": "https://dl.uebox.ai/rebox/dl/0.2.0/rebox-0.2.0.apk"
                }
              }
            }
            """,
        )
        assertEquals("0.2.0", manifest.version)
        assertEquals(3180597L, manifest.files["android"]?.size)
        assertEquals("https://dl.uebox.ai/rebox/dl/0.2.0/rebox-0.2.0.apk", manifest.files["android"]?.versioned)
    }
}
