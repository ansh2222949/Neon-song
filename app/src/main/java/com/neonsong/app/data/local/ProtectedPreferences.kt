package com.neonsong.app.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the underlying Preferences DataStore sees ciphertext. Keep legacy keys readable during migration. */
internal class CredentialCipher(private val key: () -> SecretKey = { deviceKey }) : DataMigration<Preferences> {
    private val fields = listOf(
        "ytm_cookies", "spotify_access_token", "spotify_refresh_token", "spotify_pending_login",
        "lw_apikey", "lw_apisecret", "lw_sessionkey", "lw_addon_url",
        "lw_addon_signing_key", "lw_neon_gateway_custom_url",
        "private_tidal", "private_mxm", "private_lyrics_url", "private_lyrics_token",
        "desktop_devices_v1", "tv_devices_v1", "tv_phone_grant_v1",
    ).associate { stringPreferencesKey(it) to stringPreferencesKey("protected_v1_$it") }

    override suspend fun shouldMigrate(currentData: Preferences) = fields.keys.any { it in currentData }
    override suspend fun migrate(currentData: Preferences): Preferences = encrypt(currentData)
    override suspend fun cleanUp() = Unit

    fun encrypt(data: Preferences, previous: Preferences? = null, original: Preferences? = null): Preferences {
        val result = data.toMutablePreferences()
        for ((plain, encrypted) in fields) {
            val value = result.remove(plain) ?: continue
            val old = previous?.get(encrypted)
            if (old != null && original?.get(plain) == value) {
                result[encrypted] = old
                continue
            }
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.ENCRYPT_MODE, key())
            aes.updateAAD(plain.name.toByteArray())
            check(aes.iv.size == 12)
            result[encrypted] = Base64.getEncoder().encodeToString(aes.iv + aes.doFinal(value.toByteArray()))
        }
        return result.toPreferences()
    }

    fun decrypt(data: Preferences): Preferences {
        val result = data.toMutablePreferences()
        for ((plain, encrypted) in fields) {
            val encoded = result.remove(encrypted) ?: continue
            val bytes = try {
                Base64.getDecoder().decode(encoded)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (bytes.size < 12 + 16) continue
            val decrypted = try {
                val aes = Cipher.getInstance("AES/GCM/NoPadding")
                aes.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
                aes.updateAAD(plain.name.toByteArray())
                aes.doFinal(bytes, 12, bytes.size - 12)
            } catch (_: java.security.GeneralSecurityException) {
                // Includes invalid keys and failed GCM authentication. Never return unverified bytes.
                continue
            } catch (_: IllegalArgumentException) {
                continue
            }
            try { result[plain] = decrypted.decodeToString() } finally { decrypted.fill(0) }
        }
        return result.toPreferences()
    }

    private companion object {
        const val ALIAS = "neonsong.accounts.v1"
        val deviceKey by lazy {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }
    }
}

internal class ProtectedPreferences(
    private val store: DataStore<Preferences>,
    private val cipher: CredentialCipher,
) : DataStore<Preferences> {
    // Multiple UI flows subscribe to the same snapshot. Decrypt once per committed revision.
    private var cached: Pair<Preferences, Preferences>? = null
    @Synchronized private fun decoded(raw: Preferences): Preferences {
        cached?.let { if (it.first === raw) return it.second }
        return cipher.decrypt(raw).also { cached = raw to it }
    }

    override val data: Flow<Preferences> = store.data.map(::decoded).flowOn(Dispatchers.IO)

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        val saved = store.updateData { raw ->
            val before = kotlinx.coroutines.withContext(Dispatchers.IO) { decoded(raw) }
            val updated = transform(before)
            kotlinx.coroutines.withContext(Dispatchers.IO) { cipher.encrypt(updated, raw, before) }
        }
        return kotlinx.coroutines.withContext(Dispatchers.IO) { decoded(saved) }
    }
}
