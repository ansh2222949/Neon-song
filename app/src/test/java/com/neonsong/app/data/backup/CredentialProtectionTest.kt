package com.neonsong.app.data.backup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.CredentialCipher
import com.neonsong.app.data.local.ProtectedPreferences
import com.neonsong.app.data.local.ProviderAccess
import com.neonsong.app.data.local.ProviderKeys
import com.neonsong.app.data.local.db.SavedPlaylistDao
import com.neonsong.app.data.local.db.RecommendationExclusionDao
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test
import javax.crypto.KeyGenerator

class CredentialProtectionTest {
    private class Store(initial: Preferences) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test
    fun migrationAndBackupKeepSessionsPrivate() = runBlocking {
        val key = KeyGenerator.getInstance("AES").generateKey()
        val cipher = CredentialCipher { key }
        val fields = listOf("ytm_cookies", "spotify_access_token", "spotify_refresh_token", "spotify_pending_login",
            "lw_sessionkey", "lw_apisecret", "lw_apikey", "lw_addon_url",
            "lw_addon_signing_key", "lw_neon_gateway_custom_url")
        val legacy = mutablePreferencesOf()
        for (field in fields) legacy[stringPreferencesKey(field)] = "private-$field"
        val language = stringPreferencesKey("lw_app_language")
        legacy[language] = "hi"
        assertThat(cipher.shouldMigrate(legacy)).isTrue()
        val raw = Store(cipher.migrate(legacy))
        val store = ProtectedPreferences(raw, cipher)
        assertThat(cipher.shouldMigrate(raw.data.value)).isFalse()
        ProviderAccess.save(store, ProviderKeys("private-tidal", "private-mxm", "https://lyrics.invalid", "private-token"))
        assertThat(raw.data.value.asMap().values.joinToString()).doesNotContain("private-")
        assertThat(ProviderAccess(store).current().lyricsToken).isEqualTo("private-token")
        store.edit { it[stringPreferencesKey("future_secret")] = "private-other" }
        val playlists = mockk<SavedPlaylistDao>(relaxed = true)
        val exclusions = mockk<RecommendationExclusionDao>(relaxed = true)
        coEvery { playlists.getAll() } returns emptyList()
        coEvery { exclusions.getAll() } returns emptyList()
        val repo = BackupRepository(store, playlists, exclusions, mockk(relaxed = true))
        val exported = repo.buildBackup("test")
        assertThat(exported).doesNotContain("private-")
        assertThat(exported).doesNotContain("lyrics.invalid")
        val file = Json.decodeFromString<BackupFile>(exported)
        assertThat(file.prefs.strings).containsExactly("lw_app_language", "hi")
        val imported = file.copy(prefs = BackupPrefsSnapshot(
            strings = fields.associateWith { "injected" } + mapOf("lw_app_language" to "en", "private_tidal" to "injected"),
            booleans = mapOf("lw_app_language" to false),
        ))
        assertThat(repo.restore(Json.encodeToString(imported))).isInstanceOf(RestoreResult.Success::class.java)
        val restored = store.data.first()
        for (field in fields) assertThat(restored[stringPreferencesKey(field)]).isEqualTo("private-$field")
        assertThat(restored[language]).isEqualTo("en")
        assertThat(ProviderAccess(store).current().tidal).isEqualTo("private-tidal")
        ProviderAccess.save(store, ProviderKeys())
        assertThat(raw.data.value.asMap().keys.map { it.name }).doesNotContain("protected_v1_private_tidal")
    }

    @Test
    fun ciphertextCannotBeSwappedBetweenAccounts() = runBlocking {
        val key = KeyGenerator.getInstance("AES").generateKey()
        val cipher = CredentialCipher { key }
        val cookieKey = stringPreferencesKey("ytm_cookies")
        val tokenKey = stringPreferencesKey("spotify_access_token")
        val prefs = mutablePreferencesOf(cookieKey to "cookie", tokenKey to "token")
        val encrypted = cipher.encrypt(prefs).toMutablePreferences()
        encrypted[stringPreferencesKey("protected_v1_ytm_cookies")] =
            checkNotNull(encrypted[stringPreferencesKey("protected_v1_spotify_access_token")])
        val after = cipher.decrypt(encrypted)
        assertThat(after[cookieKey]).isNull()
        assertThat(after[tokenKey]).isEqualTo("token")
    }

    @Test
    fun unreadableCredentialsDoNotPreventLoadingUnrelatedSettings() {
        val key = KeyGenerator.getInstance("AES").generateKey()
        val privateKey = stringPreferencesKey("spotify_pending_login")
        val language = stringPreferencesKey("lw_app_language")
        val raw = CredentialCipher { key }.encrypt(mutablePreferencesOf(privateKey to "one-use", language to "hi"))
        val decoded = CredentialCipher { throw java.security.InvalidKeyException() }.decrypt(raw)
        assertThat(decoded[privateKey]).isNull()
        assertThat(decoded[language]).isEqualTo("hi")
    }

    @Test
    fun invalidEndpointsCannotReceivePrivateTokens() {
        assertThat(ProviderKeys(lyricsToken = "token").valid).isFalse()
        for (url in listOf("http://example.org", "https://user@example.org", "https://example.org/?a=b")) {
            assertThat(ProviderKeys(lyricsUrl = url, lyricsToken = "token").valid).isFalse()
        }
    }
}
