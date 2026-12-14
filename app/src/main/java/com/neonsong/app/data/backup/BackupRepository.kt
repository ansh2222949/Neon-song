package com.neonsong.app.data.backup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.neonsong.app.data.local.db.SavedPlaylistDao
import com.neonsong.app.data.local.db.SavedPlaylistEntity
import com.neonsong.app.data.local.db.RecommendationExclusionDao
import com.neonsong.app.data.local.db.RecommendationExclusionEntity
import androidx.datastore.preferences.core.floatPreferencesKey
import com.neonsong.app.data.playlist.PlaylistPublicMirror
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private const val SCHEMA_VERSION = 8
private const val BACKUP_TYPE = "neonsong-backup"

@Serializable
data class BackupPrefsSnapshot(
    val strings: Map<String, String> = emptyMap(),
    val booleans: Map<String, Boolean> = emptyMap(),
    val integers: Map<String, Int> = emptyMap(),
    val floats: Map<String, Float> = emptyMap(),
    val longs: Map<String, Long> = emptyMap(),
    val stringSets: Map<String, Set<String>> = emptyMap(),
)

@Serializable
data class BackupPlaylistSnapshot(
    val id: Long,
    val title: String,
    val subtitle: String,
    val mode: String,
    val tracksJson: String,
    val createdAtMillis: Long,
    val discoverSignature: String? = null,
    val customCoverUri: String? = null,
    val isPinned: Boolean = false,
)

/** Explicit recommendation exclusions were added to backup schema v7. */
@Serializable
data class BackupRecommendationExclusionSnapshot(
    val trackKey: String,
    val excludedAtMillis: Long,
    val trackName: String = "",
    val artistName: String = "",
)

@Serializable
data class BackupFile(
    val type: String = BACKUP_TYPE,
    val schemaVersion: Int = SCHEMA_VERSION,
    val createdAt: Long,
    val appVersion: String,
    val prefs: BackupPrefsSnapshot,
    val playlists: List<BackupPlaylistSnapshot>,
    val recommendationExclusions: List<BackupRecommendationExclusionSnapshot> = emptyList(),
)

sealed interface RestoreResult {
    data class Success(val playlistCount: Int, val exclusionCount: Int) : RestoreResult
    data object UnsupportedSchema : RestoreResult
    data object InvalidFile : RestoreResult
    data class Failed(val message: String) : RestoreResult
}

sealed interface BackupCheck {
    data class Valid(val playlistCount: Int) : BackupCheck
    data object UnsupportedSchema : BackupCheck
    data object Invalid : BackupCheck
}

/** Exports only portable settings. Device credentials stay on the original device. */
@Singleton
class BackupRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val playlistDao: SavedPlaylistDao,
    private val recommendationExclusionDao: RecommendationExclusionDao,
    private val playlistPublicMirror: PlaylistPublicMirror,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun checkBackup(content: String): BackupCheck {
        val backup = runCatching { json.decodeFromString<BackupFile>(content) }.getOrNull()
            ?: return BackupCheck.Invalid
        if (backup.type != BACKUP_TYPE) return BackupCheck.Invalid
        if (backup.schemaVersion > SCHEMA_VERSION) return BackupCheck.UnsupportedSchema
        return BackupCheck.Valid(backup.playlists.size)
    }

    suspend fun buildBackup(appVersionName: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val prefs = dataStore.data.first()
        val strings = mutableMapOf<String, String>()
        val booleans = mutableMapOf<String, Boolean>()
        val integers = mutableMapOf<String, Int>()
        val floats = mutableMapOf<String, Float>()
        val longs = mutableMapOf<String, Long>()
        val stringSets = mutableMapOf<String, Set<String>>()
        for (entry in prefs.asMap()) {
            val key = entry.key.name
            if (key !in portableKeys) continue
            when (val value = entry.value) {
                is String -> strings[key] = value
                is Boolean -> booleans[key] = value
                is Int -> integers[key] = value
                is Float -> floats[key] = value
                is Long -> longs[key] = value
                is Set<*> -> stringSets[key] = value.mapNotNull { it as? String }.toSet()
                else -> Unit
            }
        }
        val playlists = playlistDao.getAll().map {
            BackupPlaylistSnapshot(
                id = it.id,
                title = it.title,
                subtitle = it.subtitle,
                mode = it.mode,
                tracksJson = it.tracksJson,
                createdAtMillis = it.createdAtMillis,
                discoverSignature = it.discoverSignature,
                customCoverUri = it.customCoverUri,
                isPinned = it.isPinned,
            )
        }
        val exclusions = recommendationExclusionDao.getAll().map {
            BackupRecommendationExclusionSnapshot(
                trackKey = it.trackKey,
                excludedAtMillis = it.excludedAtMillis,
                trackName = it.trackName,
                artistName = it.artistName,
            )
        }
        val backup = BackupFile(
            createdAt = System.currentTimeMillis(),
            appVersion = appVersionName,
            prefs = BackupPrefsSnapshot(
                strings = strings,
                booleans = booleans,
                integers = integers,
                longs = longs,
                floats = floats,
                stringSets = stringSets,
            ),
            playlists = playlists,
            recommendationExclusions = exclusions,
        )
        json.encodeToString(backup)
    }

    suspend fun restore(
        content: String,
        preserveSignedInSession: Boolean = false,
    ): RestoreResult {
        val backup = try {
            json.decodeFromString<BackupFile>(content)
        } catch (e: Exception) {
            return RestoreResult.InvalidFile
        }
        if (backup.type != BACKUP_TYPE && backup.type != "neonsong-backup") return RestoreResult.InvalidFile
        if (backup.schemaVersion > SCHEMA_VERSION) return RestoreResult.UnsupportedSchema

        val previousPrefs = try { dataStore.data.first() } catch (error: Exception) {
            return RestoreResult.Failed("Could not read current settings")
        }
        val previousPlaylists = try { playlistDao.getAll() } catch (error: Exception) { return RestoreResult.Failed("Could not read playlists") }
        val previousExclusions = try { recommendationExclusionDao.getAll() } catch (error: Exception) { return RestoreResult.Failed("Could not read exclusions") }

        return try {
            dataStore.edit { prefs ->
                // Merge only recognized keys with the expected type, including for old JSON.
                val values = backup.prefs
                values.strings.forEach { (k, v) -> if (k in portableStrings) prefs[stringPreferencesKey(k)] = v }
                values.booleans.forEach { (k, v) -> if (k in portableBooleans) prefs[booleanPreferencesKey(k)] = v }
                values.integers.forEach { (k, v) -> if (k in portableIntegers) prefs[intPreferencesKey(k)] = v }
                values.longs.forEach { (k, v) -> if (k in portableLongs) prefs[longPreferencesKey(k)] = v }
                values.floats.forEach { (k, v) -> if (k in portableFloats) prefs[floatPreferencesKey(k)] = v }
                values.stringSets.forEach { (k, v) -> if (k in portableSets) prefs[stringSetPreferencesKey(k)] = v }
                if (preserveSignedInSession) prefs[booleanPreferencesKey("lw_guest_mode")] = false
            }
            playlistDao.replaceAll(backup.playlists.map { p ->
                SavedPlaylistEntity(
                    id = p.id,
                    title = p.title,
                    subtitle = p.subtitle,
                    mode = p.mode,
                    tracksJson = p.tracksJson,
                    createdAtMillis = p.createdAtMillis,
                    discoverSignature = p.discoverSignature,
                    customCoverUri = p.customCoverUri,
                    isPinned = p.isPinned,
                )
            })
            if (backup.schemaVersion >= 7) {
                recommendationExclusionDao.clear()
                recommendationExclusionDao.upsertAll(
                    backup.recommendationExclusions.map {
                        RecommendationExclusionEntity(
                            trackKey = it.trackKey,
                            excludedAtMillis = it.excludedAtMillis,
                            trackName = it.trackName,
                            artistName = it.artistName,
                        )
                    },
                )
            }
            playlistPublicMirror.writeFromDatabase()
            RestoreResult.Success(backup.playlists.size, backup.recommendationExclusions.size)
        } catch (e: Exception) {
            try {
                // Restore portable settings only. A concurrent sign-out must remain in effect.
                dataStore.edit { prefs ->
                    fun <T> restoreKey(key: Preferences.Key<T>) {
                        val value = previousPrefs[key]
                        if (value == null) prefs.remove(key) else prefs[key] = value
                    }
                    portableStrings.forEach { restoreKey(stringPreferencesKey(it)) }
                    portableBooleans.forEach { restoreKey(booleanPreferencesKey(it)) }
                    portableIntegers.forEach { restoreKey(intPreferencesKey(it)) }
                    portableLongs.forEach { restoreKey(longPreferencesKey(it)) }
                    portableFloats.forEach { restoreKey(floatPreferencesKey(it)) }
                    portableSets.forEach { restoreKey(stringSetPreferencesKey(it)) }
                    if (preserveSignedInSession) restoreKey(booleanPreferencesKey("lw_guest_mode"))
                }
                playlistDao.replaceAll(previousPlaylists)
                recommendationExclusionDao.clear()
                recommendationExclusionDao.upsertAll(previousExclusions)
            } catch (rollbackError: Exception) {
                // Nothing more we can safely do — surface the original failure.
            }
            RestoreResult.Failed(e.message ?: "Restore failed")
        }
    }

}

private val portableStrings = setOf(
    "lw_dolby_atmos_mode", "lw_lyrics_ui_version", "lw_lyrics_text_style",
    "lw_lyrics_animation", "lw_player_face_style", "lw_app_language",
    "lw_download_structure", "lw_yt_music_sections_order", "lw_canvas_style",
    "lw_spatial_immersion_preset", "spatial_tone", "lw_music_haptics_mode",
    "lw_music_haptics_intensity", "lw_lyrics_translation_target_lang", "lw_themeMode",
    "lw_accent", "lw_accentLight", "lw_accentMode",
    "lw_pageBackgroundStyle", "lw_eq_preset", "lw_eq_gains",
)
private val portableBooleans = setOf(
    "lw_dynamic_now_playing", "lw_use_custom_font", "lw_prefer_lossless_streaming",
    "lw_prefer_provider_modules", "lw_music_enhancer", "lw_clarity_atmos_bypass",
    "lw_bit_perfect_enabled", "lw_word_by_word_lyrics", "lw_crossfade_enabled",
    "lw_automix_enabled", "lw_autodj_enabled", "lw_wavy_seekbar_enabled",
    "lw_rotating_background_enabled", "lw_inline_player_lyrics_enabled", "lw_auto_hide_top_bar_4s",
    "lw_reactive_lyrics_bounce_enabled", "lw_neon_gateway_enabled", "lw_download_lyrics",
    "lw_system_effects_mode", "lw_button_now_playing_enabled", "lw_music_video_enabled",
    "lw_general_youtube_videos_enabled", "lw_primary_artist_only", "lw_canvas_enabled",
    "lw_canvas_full_bleed", "lw_canvas_over_cellular", "lw_bauer_crossfeed_enabled",
    "lw_analog_tube_warmth_enabled", "lw_mono_bass_enabled", "lw_automix_adaptive_mode",
    "lw_automix_recovery", "lw_bluetooth_headroom_enabled", "lw_spatial_immersion_enabled",
    "lw_music_haptics_enabled", "lw_smart_route_auto_switch_enabled", "lw_cast_tv_lyrics_enabled",
    "lw_cast_video_mode_enabled", "lw_cast_companion_display_only", "lw_lyrics_translation_enabled",
    "lw_lyrics_pronunciation_enabled", "lw_fullDarkAmoled", "lw_amoled",
    "lw_liquidGlass", "lw_scrobbler_enabled", "lw_scrobbler_now_playing",
    "lw_eq_enabled", "lw_discord_rich_presence",
)
private val portableIntegers = setOf(
    "lw_lossless_quality", "lw_cellular_streaming_quality", "lw_wifi_streaming_quality",
    "lw_download_quality", "lw_clarity_preset", "lw_crossfade_seconds",
    "lw_automix_bars", "lw_automix_duration_seconds", "lw_neon_gateway_quality",
    "lw_automix_curve_type", "lw_scrobbler_percent",
)
private val portableLongs = setOf(
    "lw_lyrics_offset_ms",
)
private val portableFloats = setOf(
    "lw_lyrics_font_scale", "lw_hrtf_head_scale", "lw_vocal_instrument_separation",
    "lw_cornerScale",
)
private val portableSets = setOf(
    "lw_hidden_home_sections", "lw_yt_music_hidden_sections",
)
private val portableKeys = portableStrings + portableBooleans + portableIntegers + portableLongs + portableFloats + portableSets
