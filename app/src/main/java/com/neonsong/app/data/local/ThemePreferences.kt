package com.neonsong.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class AccentMode(val storageValue: String) {
    MANUAL("manual"),
    DYNAMIC("dynamic"),
    MONOCHROME("monochrome");

    companion object {
        fun fromStorage(value: String?): AccentMode =
            entries.firstOrNull { it.storageValue == value } ?: DYNAMIC
    }
}

enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    AMOLED("amoled");

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: AMOLED
    }
}

enum class PageBackgroundStyle(val storageValue: String, val label: String, val description: String) {
    NORMAL("normal", "Normal", "Clean solid surfaces across pages"),
    GRADIENT("gradient", "Gradient", "Smooth multi-stop theme gradient across pages"),
    SONG_REACTIVE("song_reactive", "Now Playing", "Living backdrop adapting to the playing song");

    companion object {
        fun fromStorage(value: String?): PageBackgroundStyle =
            entries.firstOrNull { it.storageValue == value } ?: GRADIENT
    }
}

data class ThemePrefs(
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val accentColor: String = "#00E5FF",
    val accentLight: String = "#80F4FF",
    val accentMode: AccentMode = AccentMode.DYNAMIC,
    val amoled: Boolean = true,
    /** iOS-style liquid-glass materials. Enabled by default for modern glass UI. */
    val liquidGlass: Boolean = true,
    /** Corner-radius scale multiplier (0.6x .. 1.4x) driving [NeonCornerTokens] and [Shapes]. */
    val cornerScale: Float = 1.4f,
    val fullDarkAmoled: Boolean = true,
    val pageBackgroundStyle: PageBackgroundStyle = PageBackgroundStyle.GRADIENT,
)

@Singleton
class ThemePreferences @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("lw_themeMode")
        val ACCENT_COLOR = stringPreferencesKey("lw_accent")
        val ACCENT_LIGHT = stringPreferencesKey("lw_accentLight")
        val ACCENT_MODE = stringPreferencesKey("lw_accentMode")
        val FULL_DARK_AMOLED = booleanPreferencesKey("lw_fullDarkAmoled")
        val AMOLED = booleanPreferencesKey("lw_amoled")
        val LIQUID_GLASS = booleanPreferencesKey("lw_liquidGlass")
        val CORNER_SCALE = floatPreferencesKey("lw_cornerScale")
        val PAGE_BACKGROUND_STYLE = stringPreferencesKey("lw_pageBackgroundStyle")
    }

    val prefs: Flow<ThemePrefs> = dataStore.data
        .recoverPreferences("ThemePreferences")
        .map { p ->
            ThemePrefs(
                themeMode = ThemeMode.fromStorage(p.readSafely(Keys.THEME_MODE)),
                accentColor = p.readSafely(Keys.ACCENT_COLOR) ?: "#00E5FF",
                accentLight = p.readSafely(Keys.ACCENT_LIGHT) ?: "#80F4FF",
                accentMode = AccentMode.fromStorage(p.readSafely(Keys.ACCENT_MODE)),
                fullDarkAmoled = p.readSafely(Keys.FULL_DARK_AMOLED) ?: true,
                amoled = p.readSafely(Keys.AMOLED) ?: true,
                liquidGlass = p.readSafely(Keys.LIQUID_GLASS) ?: true,
                cornerScale = com.neonsong.app.ui.theme.clampCornerScale(
                    p.readSafely(Keys.CORNER_SCALE) ?: 1.4f,
                ),
                pageBackgroundStyle = PageBackgroundStyle.fromStorage(p.readSafely(Keys.PAGE_BACKGROUND_STYLE)),
            )
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit {
            it[Keys.THEME_MODE] = mode.storageValue
            if (mode == ThemeMode.AMOLED) {
                it[Keys.AMOLED] = true
            } else if (mode == ThemeMode.LIGHT || mode == ThemeMode.DARK) {
                it[Keys.AMOLED] = false
            }
        }
    }

    suspend fun setManualAccent(color: String, light: String) {
        dataStore.edit {
            it[Keys.ACCENT_COLOR] = color
            it[Keys.ACCENT_LIGHT] = light
            it[Keys.ACCENT_MODE] = AccentMode.MANUAL.storageValue
        }
    }

    suspend fun setMode(mode: AccentMode) {
        dataStore.edit { it[Keys.ACCENT_MODE] = mode.storageValue }
    }

    suspend fun setAmoled(enabled: Boolean) {
        dataStore.edit {
            it[Keys.AMOLED] = enabled
            if (!enabled && it[Keys.THEME_MODE] == ThemeMode.AMOLED.storageValue) {
                it[Keys.THEME_MODE] = ThemeMode.DARK.storageValue
            }
        }
    }

    suspend fun setFullDarkAmoled(enabled: Boolean) {
        dataStore.edit { it[Keys.FULL_DARK_AMOLED] = enabled }
    }

    suspend fun setLiquidGlass(enabled: Boolean) {
        dataStore.edit { it[Keys.LIQUID_GLASS] = enabled }
    }

    suspend fun setCornerScale(scale: Float) {
        dataStore.edit {
            it[Keys.CORNER_SCALE] = com.neonsong.app.ui.theme.clampCornerScale(scale)
        }
    }

    suspend fun setPageBackgroundStyle(style: PageBackgroundStyle) {
        dataStore.edit { it[Keys.PAGE_BACKGROUND_STYLE] = style.storageValue }
    }
}
