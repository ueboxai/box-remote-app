package ai.uebox.rebox.net

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 经中转的帧加密，见 docs/PROTOCOL.md 第 6.3 节：
 * AES-256-GCM，12 字节随机 IV，附加数据是主机 id，帧 = base64url(IV ‖ 密文 ‖ tag)。
 */
class RelayCrypto(keyBase64Url: String, private val hostId: String) {
    private val key = SecretKeySpec(decode(keyBase64Url), "AES")
    private val random = SecureRandom()

    fun seal(plain: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(hostId.toByteArray())
        val body = cipher.doFinal(plain.toByteArray())
        return encode(iv + body)
    }

    /** 解不开回 null */
    fun open(frame: String): String? = runCatching {
        val raw = decode(frame)
        if (raw.size <= IV_BYTES + TAG_BITS / 8) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
        cipher.updateAAD(hostId.toByteArray())
        String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES))
    }.getOrNull()

    companion object {
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    }
}
