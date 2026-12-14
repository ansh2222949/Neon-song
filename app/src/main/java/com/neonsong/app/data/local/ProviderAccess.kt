package com.neonsong.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

/** Optional credentials are configured on the device and never supplied by CI. */
class ProviderKeys(
    val tidal: String = "",
    val musixmatch: String = "",
    val lyricsUrl: String = "",
    val lyricsToken: String = "",
) {
    val valid: Boolean get() {
        if (listOf(tidal, musixmatch, lyricsToken).any { value -> value.any { it.code !in 33..126 } }) return false
        if (lyricsUrl.isBlank()) return lyricsToken.isBlank()
        val url = lyricsUrl.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.query == null && url.fragment == null && lyricsToken.isNotBlank()
    }
}

class ProviderAccess internal constructor(private val load: suspend () -> ProviderKeys = { ProviderKeys() }) {
    @Inject constructor(store: DataStore<Preferences>) : this({
        val prefs = store.data.first()
        ProviderKeys(prefs[tidal].orEmpty(), prefs[mxm].orEmpty(), prefs[url].orEmpty(), prefs[token].orEmpty())
    })

    suspend fun current(): ProviderKeys = load()

    companion object {
        private val tidal = stringPreferencesKey("private_tidal")
        private val mxm = stringPreferencesKey("private_mxm")
        private val url = stringPreferencesKey("private_lyrics_url")
        private val token = stringPreferencesKey("private_lyrics_token")

        suspend fun save(store: DataStore<Preferences>, keys: ProviderKeys) {
            require(keys.valid)
            store.edit { prefs ->
                for ((key, value) in listOf(
                    Pair(tidal, keys.tidal), Pair(mxm, keys.musixmatch),
                    Pair(url, keys.lyricsUrl), Pair(token, keys.lyricsToken),
                )) {
                    if (value.isEmpty()) prefs.remove(key) else prefs[key] = value
                }
            }
        }
    }
}
