package com.neonsong.app.di

import android.content.Context
import com.neonsong.app.data.local.CredentialCipher
import com.neonsong.app.data.local.ProtectedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private val cipher = CredentialCipher()
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "neonsong_prefs",
    produceMigrations = { listOf(cipher) },
    // Recover from a torn/corrupt preferences file instead of entering a
    // permanent startup crash loop. User playlists/downloads live in Room and
    // public storage, so they are not touched by this settings-only reset.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Module
@InstallIn(SingletonComponent::class)
object DataStoreModule {

    @Provides
    @Singleton
    fun providePreferencesDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        ProtectedPreferences(context.dataStore, cipher)
}
