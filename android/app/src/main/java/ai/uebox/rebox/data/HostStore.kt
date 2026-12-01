package ai.uebox.rebox.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

private val Context.store by preferencesDataStore("rebox")

/**
 * 配对过的主机和设置。令牌、中转密钥用 Android Keystore 里的密钥加密后再存，
 * 卸载或清数据就一起没了，导不出去。
 */
class HostStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val hostsKey = stringPreferencesKey("hosts")
    private val activeKey = stringPreferencesKey("active")
    private val backgroundKey = booleanPreferencesKey("background")

    val hosts: Flow<List<Host>> = context.store.data.map(::decodeHosts)
    val activeHostId: Flow<String?> = context.store.data.map { it[activeKey] }
    val backgroundAlerts: Flow<Boolean> = context.store.data.map { it[backgroundKey] ?: true }

    private fun decodeHosts(prefs: Preferences): List<Host> =
        prefs[hostsKey]?.let { runCatching { json.decodeFromString<List<Host>>(it) }.getOrNull() } ?: emptyList()

    suspend fun save(host: Host, secrets: HostSecrets) {
        context.store.edit { prefs ->
            val list = decodeHosts(prefs).filterNot { it.id == host.id } + host
            prefs[hostsKey] = json.encodeToString(list)
            prefs[activeKey] = host.id
            prefs[stringPreferencesKey("token:${host.id}")] = Sealed.seal(secrets.token)
            val relay = stringPreferencesKey("relay:${host.id}")
            if (secrets.relayKey != null) prefs[relay] = Sealed.seal(secrets.relayKey) else prefs.remove(relay)
        }
    }

    suspend fun secrets(hostId: String): HostSecrets? {
        val prefs = context.store.data.first()
        val token = prefs[stringPreferencesKey("token:$hostId")]?.let(Sealed::open) ?: return null
        val relay = prefs[stringPreferencesKey("relay:$hostId")]?.let(Sealed::open)
        return HostSecrets(token, relay)
    }

    suspend fun setActive(hostId: String) = context.store.edit { it[activeKey] = hostId }

    suspend fun setBackgroundAlerts(enabled: Boolean) = context.store.edit { it[backgroundKey] = enabled }

    suspend fun remove(hostId: String) {
        context.store.edit { prefs ->
            val list = decodeHosts(prefs).filterNot { it.id == hostId }
            prefs[hostsKey] = json.encodeToString(list)
            prefs.remove(stringPreferencesKey("token:$hostId"))
            prefs.remove(stringPreferencesKey("relay:$hostId"))
            if (prefs[activeKey] == hostId) {
                list.firstOrNull()?.let { prefs[activeKey] = it.id } ?: prefs.remove(activeKey)
            }
        }
    }
}

/** Android Keystore 里的一把 AES 密钥，只在本机能用 */
private object Sealed {
    private const val ALIAS = "rebox-secrets"

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    fun seal(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val body = cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(cipher.iv + body, Base64.NO_WRAP)
    }

    fun open(sealed: String): String? = runCatching {
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        String(cipher.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()
}
