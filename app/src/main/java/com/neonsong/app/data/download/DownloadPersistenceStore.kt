package com.neonsong.app.data.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.neonsong.app.data.local.db.DownloadedTrackDao
import com.neonsong.app.data.local.db.DownloadedTrackEntity
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.local.DownloadFolderStructure
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.sanitizeDownloadFolderName
import com.neonsong.app.util.ArtistHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

internal class DownloadPersistenceStore(
    private val context: Context,
    private val innerTube: InnerTubeMusicApi,
    private val audioTagWriter: AudioTagWriter,
    private val downloadedTrackDao: DownloadedTrackDao,
    private val settingsPreferences: SettingsPreferences,
) {
    private fun makeDownloadKey(title: String, artist: String): String =
        TrackDownloadManager.makeDownloadKey(title, artist)

    /** Active download subfolder under Music/ (sanitized single segment). */
    internal suspend fun currentDownloadDirName(): String {
        val folder = try {
            settingsPreferences.settings.first().downloadFolder
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return PUBLIC_DIR_NAME
        }
        return runCatching { sanitizeDownloadFolderName(folder) }.getOrDefault(PUBLIC_DIR_NAME)
    }

    /** All dirs to search for existing files: active folder first, then the
     *  legacy default so tracks downloaded before a folder change still resolve. */
    internal fun downloadSearchDirs(preferred: String): List<File> {
        val dirs = mutableListOf<File>()
        dirs.add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), preferred))
        if (preferred != LEGACY_PUBLIC_DIR_NAME) {
            dirs.add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), LEGACY_PUBLIC_DIR_NAME))
        }
        return dirs
    }

    /** Strips featured/collaborating artists for folder names:
     *  "A feat. B", "A, B", "A & B", "A x B" -> "A". */
    private fun primaryArtistName(artist: String): String {
        var name = artist.trim()
        name = name.split(Regex("(?i)\\s+(feat\\.?|ft\\.?|featuring|with)\\s+.*$"))
            .firstOrNull()?.trim().orEmpty().ifBlank { name }
        name = name.split(',', ';', '&', '/', '、', '×')
            .firstOrNull()?.trim().orEmpty().ifBlank { name }
        name = name.split(Regex("(?i)\\s+x\\s+"))
            .firstOrNull()?.trim().orEmpty().ifBlank { name }
        return name.ifBlank { artist.trim() }
    }

    /**
     * Relative subfolder under Music/<dir>/ for a track, "" = flat.
     * Singles = missing/blank/"Singles" album (no release-type metadata exists
     * to distinguish EPs, so Artist/Album and Artist/Album+Singles coincide).
     */
    internal fun downloadSubpath(
        artist: String,
        albumArtist: String? = null,
        album: String? = null,
        year: String? = null,
        structure: DownloadFolderStructure = DownloadFolderStructure.FLAT,
        useAlbumArtist: Boolean = true,
        primaryOnly: Boolean = true,
    ): String {
        if (structure == DownloadFolderStructure.FLAT) return ""
        var folderArtist = (if (useAlbumArtist) albumArtist?.takeIf { it.isNotBlank() } else null)
            ?: artist
        if (primaryOnly) folderArtist = primaryArtistName(folderArtist)
        folderArtist = sanitizeFilename(folderArtist.trim()).trim().ifBlank { "Unknown Artist" }
        val rawAlbum = album?.trim().orEmpty()
        val isSingle = rawAlbum.isBlank() || rawAlbum.equals("Singles", ignoreCase = true)
        val albumSeg = sanitizeFilename(rawAlbum).trim().ifBlank { "Singles" }
        val yearSeg = year?.filter { it.isDigit() }?.take(4)?.takeIf { it.length == 4 }
        val yearAlbumSeg = if (yearSeg != null && !isSingle) "[$yearSeg] $albumSeg" else albumSeg
        val segments = when (structure) {
            DownloadFolderStructure.FLAT -> emptyList()
            DownloadFolderStructure.ARTIST_ALBUM,
            DownloadFolderStructure.ARTIST_ALBUM_SINGLES ->
                if (isSingle) listOf(folderArtist, "Singles") else listOf(folderArtist, albumSeg)
            DownloadFolderStructure.ARTIST_YEAR_ALBUM ->
                if (isSingle) listOf(folderArtist, "Singles") else listOf(folderArtist, yearAlbumSeg)
            DownloadFolderStructure.ALBUM_ONLY ->
                listOf(if (isSingle) "Singles" else albumSeg)
            DownloadFolderStructure.YEAR_ALBUM ->
                listOf(if (isSingle) "Singles" else yearAlbumSeg)
            DownloadFolderStructure.ARTIST_ALBUM_SINGLES_FLAT ->
                if (isSingle) listOf(folderArtist) else listOf(folderArtist, albumSeg)
        }
        return segments.filter { it.isNotBlank() }.joinToString("/")
    }

    internal fun openPublicOutputStream(
        filename: String,
        mimeType: String,
        title: String,
        artist: String,
        album: String?,
        year: String? = null,
        durationMs: Long = 0L,
        dirName: String = PUBLIC_DIR_NAME,
        subpath: String = "",
        treeUri: Uri? = null,
    ): Triple<java.io.OutputStream, Uri?, File?> {
        val resolver = context.contentResolver
        val safeDir = sanitizeDownloadFolderName(dirName)
        val safeSubpath = subpath.split('/').map { sanitizeFilename(it.trim()) }
            .filter { it.isNotBlank() }.joinToString("/")
        val audioRelativePath = if (safeSubpath.isNotBlank()) {
            "${Environment.DIRECTORY_MUSIC}/$safeDir/$safeSubpath"
        } else {
            "${Environment.DIRECTORY_MUSIC}/$safeDir"
        }

        // Custom SAF folder (SD card etc.): write straight into the user's
        // chosen tree, honoring the same artist/album subfolders. Any failure
        // throws so the download surfaces an error instead of silently
        // landing in internal storage.
        if (treeUri != null) {
            val segments = safeSubpath.split('/').filter { it.isNotBlank() }
            val audioMime = when {
                mimeType.contains("mp4") || mimeType.contains("m4a") || mimeType.contains("aac") -> "audio/mp4"
                mimeType.contains("flac") -> "audio/flac"
                mimeType.contains("mp3") || mimeType.contains("mpeg") -> "audio/mpeg"
                mimeType.contains("webm") -> "audio/webm"
                mimeType.contains("ogg") || mimeType.contains("opus") -> "audio/ogg"
                mimeType.contains("wav") -> "audio/x-wav"
                else -> "audio/mp4"
            }
            val safUri = SafTreeFiles.createFile(context, treeUri, segments, filename, audioMime)
                ?: throw IOException("Custom download folder unavailable — reselect it in Downloads → Download location")
            val stream = SafTreeFiles.openWriteStream(context, safUri)
                ?: throw IOException("Could not write to the custom download folder")
            return Triple(stream, safUri, null)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android MediaStore Audio only accepts standard audio MIME types
            val audioMime = when {
                mimeType.contains("mp4") || mimeType.contains("m4a") || mimeType.contains("aac") -> "audio/mp4"
                mimeType.contains("flac") -> "audio/flac"
                mimeType.contains("mp3") || mimeType.contains("mpeg") -> "audio/mpeg"
                mimeType.contains("webm") -> "audio/webm"
                mimeType.contains("ogg") || mimeType.contains("opus") -> "audio/ogg"
                mimeType.contains("wav") -> "audio/x-wav"
                else -> "audio/mp4"
            }

            // Remove any pre-existing entry with the same filename IN THE SAME
            // FOLDER to avoid Android appending (1), (2), etc. Scoped to the
            // relative path so identically-named tracks in other album folders survive.
            runCatching {
                resolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Audio.Media._ID),
                    "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
                    arrayOf(filename, "$audioRelativePath/"),
                    null,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val oldUri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
                        runCatching { resolver.delete(oldUri, null, null) }
                    }
                }
            }

            val audioContentValues = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, filename)
                put(MediaStore.Audio.Media.MIME_TYPE, audioMime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, audioRelativePath)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM_ARTIST, artist)
                if (!album.isNullOrBlank()) put(MediaStore.Audio.Media.ALBUM, album)
                val yearInt = year?.filter { it.isDigit() }?.take(4)?.toIntOrNull()
                if (yearInt != null && yearInt > 0) {
                    put(MediaStore.Audio.Media.YEAR, yearInt)
                }
                if (durationMs > 0) put(MediaStore.Audio.Media.DURATION, durationMs)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val audioUri = runCatching { resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, audioContentValues) }.getOrNull()
            if (audioUri != null) {
                val stream = resolver.openOutputStream(audioUri, "wt")
                    ?: resolver.openOutputStream(audioUri)
                if (stream != null) return Triple(stream, audioUri, null)
            }

            // Fallback 1: MediaStore.Downloads (pure download columns only)
            val downloadsRelativePath = if (safeSubpath.isNotBlank()) {
                "${Environment.DIRECTORY_DOWNLOADS}/$safeDir/Music/$safeSubpath"
            } else {
                "${Environment.DIRECTORY_DOWNLOADS}/$safeDir/Music"
            }
            val downloadContentValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, if (mimeType.isNotBlank()) mimeType else "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, downloadsRelativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val downloadUri = runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloadContentValues) }.getOrNull()
            if (downloadUri != null) {
                val stream = resolver.openOutputStream(downloadUri, "wt")
                    ?: resolver.openOutputStream(downloadUri)
                if (stream != null) return Triple(stream, downloadUri, null)
            }

            // Fallback 2: Direct public / external app music directory
            val fallbackBase = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                ?: File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), safeDir).apply { if (!exists()) mkdirs() }
            val fallbackDir = if (safeSubpath.isNotBlank()) File(fallbackBase, safeSubpath) else fallbackBase
            if (!fallbackDir.exists()) fallbackDir.mkdirs()
            val fallbackFile = File(fallbackDir, filename)
            val stream = FileOutputStream(fallbackFile)
            return Triple(stream, null, fallbackFile)
        } else {
            // Android 9 and below
            val musicBase = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), safeDir)
            val musicDir = if (safeSubpath.isNotBlank()) File(musicBase, safeSubpath) else musicBase
            if (!musicDir.exists()) musicDir.mkdirs()
            val file = File(musicDir, filename)
            val stream = FileOutputStream(file)
            return Triple(stream, null, file)
        }
    }


    internal fun finalizePublicFile(uri: Uri?) {
        // IS_PENDING only exists on MediaStore Uris — SAF document Uris are
        // already visible once the stream closes.
        if (uri != null && uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            runCatching { context.contentResolver.update(uri, contentValues, null, null) }
        }
    }

    internal fun writePublicCompanionFile(
        filename: String,
        content: String,
        mimeType: String,
        dirName: String = PUBLIC_DIR_NAME,
        subpath: String = "",
        treeUri: Uri? = null,
    ): String? {
        val safeDir = sanitizeDownloadFolderName(dirName)
        val safeSubpath = subpath.split('/').map { sanitizeFilename(it.trim()) }
            .filter { it.isNotBlank() }.joinToString("/")
        // Custom SAF folder: keep the .lrc next to its track in the same
        // tree. Lyrics are optional, so failures degrade to null.
        if (treeUri != null) {
            return runCatching {
                val segments = safeSubpath.split('/').filter { it.isNotBlank() }
                val fileUri = SafTreeFiles.createFile(context, treeUri, segments, filename, mimeType)
                    ?: return@runCatching null
                val stream = context.contentResolver.openOutputStream(fileUri, "wt")
                    ?: return@runCatching null
                stream.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                    os.flush()
                }
                fileUri.toString()
            }.getOrNull()
        }
        // Mirror the audio subfolder so .lrc sits next to its track. Note the
        // audio lives under Music/ while companions live under Downloads/.
        val lrcRelativePath = if (safeSubpath.isNotBlank()) {
            "${Environment.DIRECTORY_DOWNLOADS}/$safeDir/Music/$safeSubpath"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$safeDir/Music"
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver

                // Remove pre-existing companion file with the same name IN THE
                // SAME FOLDER to prevent (1).lrc duplicates.
                runCatching {
                    resolver.query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        arrayOf(MediaStore.Downloads._ID),
                        "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?",
                        arrayOf(filename, "$lrcRelativePath/"),
                        null,
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idCol)
                            val oldUri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
                            runCatching { resolver.delete(oldUri, null, null) }
                        }
                    }
                }

                val contentValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, filename)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, lrcRelativePath)
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                val uri = runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues) }.getOrNull()
                if (uri != null) {
                    resolver.openOutputStream(uri, "wt")?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                        os.flush()
                    }
                    uri.toString()
                } else {
                    val fallbackBase = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                        ?: File(context.filesDir, "lyrics").apply { if (!exists()) mkdirs() }
                    val fallbackDir = if (safeSubpath.isNotBlank()) File(fallbackBase, safeSubpath) else fallbackBase
                    if (!fallbackDir.exists()) fallbackDir.mkdirs()
                    val file = File(fallbackDir, filename)
                    file.writeText(content, Charsets.UTF_8)
                    file.absolutePath
                }
            } else {
                val musicBase = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), safeDir)
                val musicDir = if (safeSubpath.isNotBlank()) File(musicBase, safeSubpath) else musicBase
                if (!musicDir.exists()) musicDir.mkdirs()
                val file = File(musicDir, filename)
                file.writeText(content, Charsets.UTF_8)
                file.absolutePath
            }
        } catch (e: Exception) {
            null
        }
    }

    internal suspend fun deleteDownloadedTrack(track: DownloadedTrackEntity) = withContext(Dispatchers.IO) {
        downloadedTrackDao.delete(track)
        // Delete physical audio file
        if (!track.mediaStoreUri.isNullOrBlank()) {
            runCatching { context.contentResolver.delete(Uri.parse(track.mediaStoreUri), null, null) }
        }
        if (track.filePath.isNotBlank()) {
            runCatching {
                val f = File(track.filePath)
                if (f.exists()) f.delete()
            }
        }
        // Delete companion .lrc file if present
        if (!track.lrcFilePath.isNullOrBlank()) {
            if (track.lrcFilePath.startsWith("content://")) {
                runCatching { context.contentResolver.delete(Uri.parse(track.lrcFilePath), null, null) }
            } else {
                runCatching {
                    val lf = File(track.lrcFilePath)
                    if (lf.exists()) lf.delete()
                }
            }
        }
    }

    internal suspend fun deleteAllStoredTracks() {
        val tracks = downloadedTrackDao.getAllList()
        val failed = ArrayList<DownloadedTrackEntity>(tracks.size)
        for (track in tracks) {
            currentCoroutineContext().ensureActive()
            if (deleteRecordedDownload(track)) {
                downloadedTrackDao.delete(track)
            } else {
                failed += track
            }
        }
        if (failed.isNotEmpty()) {
            throw IOException("Failed to delete ${failed.size} downloaded track(s)")
        }
    }

    private fun deleteRecordedDownload(track: DownloadedTrackEntity): Boolean {
        val uriDeleted = deleteContentUriIfRecorded(track.mediaStoreUri)
        val audioDeleted = deleteFileIfRecorded(track.filePath)
        val lyricsDeleted = deleteFileIfRecorded(track.lrcFilePath)
        if (!uriDeleted || !audioDeleted || !lyricsDeleted) {
            android.util.Log.w(
                "TrackDownloadManager",
                "Kept download row for ${track.title} by ${track.artist}; deletion can be retried",
            )
        }
        return uriDeleted && audioDeleted && lyricsDeleted
    }

    private fun deleteFileIfRecorded(path: String?): Boolean {
        if (path.isNullOrBlank()) return true
        if (path.startsWith("content://")) return deleteContentUriIfRecorded(path)
        val file = File(path)
        if (!file.exists()) return true
        return try {
            file.delete() || !file.exists()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (security: SecurityException) {
            android.util.Log.w("TrackDownloadManager", "Couldn't delete download file $path", security)
            false
        }
    }

    private fun deleteContentUriIfRecorded(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return true
        val uri = try {
            Uri.parse(uriString)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: FileNotFoundException) {
            return true
        } catch (security: SecurityException) {
            android.util.Log.w("TrackDownloadManager", "Couldn't delete download uri $uriString", security)
            return false
        } catch (error: Exception) {
            android.util.Log.w("TrackDownloadManager", "Download uri delete failed for $uriString", error)
        }
        return !contentUriStillPresent(uri)
    }

    /** True when the provider can still open the URI, so the row must stay retryable. */
    private fun contentUriStillPresent(uri: Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: FileNotFoundException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: SecurityException) {
        true
    } catch (_: Exception) {
        true
    }

    /**
     * One-time self-heal for libraries corrupted before counter-string
     * hardening ("15 ml listens", "Track 16", ... as artist, one album fanned
     * out into N single-track albums). Runs offline-first inside
     * [syncDownloadsFromStorage]: groups by album to restore the dominant real
     * artist without network, then best-effort re-resolves leftovers via
     * InnerTube. Never deletes user files, only fixes DB rows (and best-effort
     * file tags). Safe to run on every sync; no-ops when clean.
     */
    internal suspend fun repairCorruptedDownloadMetadata() = withContext(Dispatchers.IO) {
        val all = runCatching { downloadedTrackDao.getAllList() }.getOrNull().orEmpty()
        if (all.isEmpty()) return@withContext
        val corrupted = all.filter { ArtistHelper.isPlayCountOrStat(it.artist) }
        if (corrupted.isEmpty()) return@withContext

        // Offline pass: within each album, adopt the dominant non-stat artist.
        // This reunites "one album -> N artists/albums" without any network.
        val byAlbum = all.groupBy { it.album.trim().lowercase() }
        var fixedOffline = 0
        for (corrupt in corrupted.toList()) {
            val albumKey = corrupt.album.trim().lowercase()
            if (albumKey.isBlank() || albumKey == "singles") continue
            val siblings = byAlbum[albumKey].orEmpty()
            val dominant = siblings.map { it.artist.trim() }
                .filter { it.isNotBlank() && !ArtistHelper.isPlayCountOrStat(it) }
                .groupBy { it.lowercase() }
                .maxByOrNull { it.value.size }
                ?.value?.firstOrNull()
            if (dominant.isNullOrBlank()) continue
            val newKey = makeDownloadKey(corrupt.title, dominant)
            val clash = runCatching { downloadedTrackDao.findByTrackKey(newKey) }.getOrNull()
            try {
                if (clash != null && clash.id != corrupt.id) {
                    // Good row already holds the correct key; drop the dupe.
                    runCatching { downloadedTrackDao.delete(corrupt) }
                } else {
                    runCatching {
                        downloadedTrackDao.insert(
                            corrupt.copy(artist = dominant, trackKey = newKey),
                        )
                    }
                    // Best-effort file retag so external players / re-imports
                    // don't resurrect the counter string.
                    runCatching {
                        val f = File(corrupt.filePath)
                        if (f.exists() && f.isFile) {
                            audioTagWriter.embedMetadata(
                                audioFile = f,
                                title = corrupt.title,
                                artist = dominant,
                                album = corrupt.album.takeIf { it.isNotBlank() },
                                artworkUrl = corrupt.artworkUrl,
                                artworkFallbackUrl = null,
                                lyrics = corrupt.syncedLyrics ?: corrupt.plainLyrics,
                                year = null,
                            )
                        }
                    }
                }
                fixedOffline++
            } catch (_: Exception) { }
        }

        // Network pass for leftovers (no dominant sibling, or Singles/blank album).
        val remaining = runCatching { downloadedTrackDao.getAllList() }.getOrNull().orEmpty()
            .filter { ArtistHelper.isPlayCountOrStat(it.artist) }
            .take(25)
        for (corrupt in remaining) {
            try {
                val albumHint = corrupt.album.trim()
                    .takeUnless { ArtistHelper.isPlayCountOrStat(it) }.orEmpty()
                val match = runCatching {
                    if (albumHint.isNotBlank()) {
                        innerTube.findBestMatchOrNull(corrupt.title, albumHint, prefetchStreams = false)
                    } else {
                        innerTube.findBestMatchOrNull(corrupt.title, "", prefetchStreams = false)
                    }
                }.getOrNull() ?: continue
                val cleanArtist = match.artist.trim()
                    .takeUnless { ArtistHelper.isPlayCountOrStat(it) }
                    ?.takeIf { it.isNotBlank() } ?: continue
                val cleanAlbum = match.album?.trim()
                    ?.takeUnless { ArtistHelper.isPlayCountOrStat(it) }
                    ?.takeIf { it.isNotBlank() } ?: corrupt.album
                // Don't adopt a different song's metadata: title must still match.
                if (!match.title.equals(corrupt.title, ignoreCase = true) &&
                    match.title.lowercase().none { it in corrupt.title.lowercase() } &&
                    corrupt.title.lowercase().none { it in match.title.lowercase() }
                ) continue
                val newKey = makeDownloadKey(corrupt.title, cleanArtist)
                val clash = runCatching { downloadedTrackDao.findByTrackKey(newKey) }.getOrNull()
                if (clash != null && clash.id != corrupt.id) {
                    runCatching { downloadedTrackDao.delete(corrupt) }
                } else {
                    runCatching {
                        downloadedTrackDao.insert(
                            corrupt.copy(artist = cleanArtist, album = cleanAlbum, trackKey = newKey),
                        )
                    }
                    runCatching {
                        val f = File(corrupt.filePath)
                        if (f.exists() && f.isFile) {
                            audioTagWriter.embedMetadata(
                                audioFile = f,
                                title = corrupt.title,
                                artist = cleanArtist,
                                album = cleanAlbum.takeIf { it.isNotBlank() },
                                artworkUrl = corrupt.artworkUrl,
                                artworkFallbackUrl = match.artworkUrl,
                                lyrics = corrupt.syncedLyrics ?: corrupt.plainLyrics,
                                year = null,
                            )
                        }
                    }
                }
            } catch (_: Exception) { }
        }
    }

    internal suspend fun syncDownloadsFromStorage() = withContext(Dispatchers.IO) {
        runCatching { repairCorruptedDownloadMetadata() }
        val existingEntities = downloadedTrackDao.getAllList().toMutableList()
        val existingPaths = existingEntities.map { it.filePath }.toMutableSet()
        val existingUris = existingEntities.mapNotNull { it.mediaStoreUri }.toMutableSet()
        val existingKeys = existingEntities.map { makeDownloadKey(it.title, it.artist) }.toMutableSet()
        val dirName = currentDownloadDirName()

        // 1. Scan download directories on device (active folder + legacy default, incl. subfolders)
        val musicDirs = downloadSearchDirs(dirName).filter { it.exists() && it.isDirectory }
        val seenDirs = mutableSetOf<String>()
        val audioExtensions = setOf("flac", "m4a", "mp3", "opus", "ogg", "webm")
        for (musicDir in musicDirs) {
            if (!seenDirs.add(musicDir.absolutePath)) continue
            val audioFiles = musicDir.walkTopDown().maxDepth(6)
                .filter { file -> file.isFile && file.extension.lowercase() in audioExtensions }
                .toList()

            for (file in audioFiles) {
                if (file.absolutePath in existingPaths) continue

                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    val rawTitle = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.ifBlank { null } ?: file.nameWithoutExtension.substringAfter(" - ").ifBlank { file.nameWithoutExtension }
                    val rawArtist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?.ifBlank { null } ?: file.nameWithoutExtension.substringBefore(" - ").ifBlank { "Unknown Artist" }
                    val rawAlbum = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
                    // Never import counter strings as metadata; fall back to
                    // filename/folder rather than "15 ml listens".
                    val title = rawTitle.trim().takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
                    var artist = rawArtist.trim().takeUnless { ArtistHelper.isPlayCountOrStat(it) }
                    if (artist.isNullOrBlank()) {
                        val parentName = file.parentFile?.name.orEmpty()
                        artist = parentName.takeUnless {
                            it.isBlank() || it.equals("Singles", ignoreCase = true) ||
                                it.equals(dirName, ignoreCase = true) ||
                                it.equals("Music", ignoreCase = true) ||
                                ArtistHelper.isPlayCountOrStat(it)
                        } ?: file.nameWithoutExtension.substringBefore(" - ")
                            .takeUnless { ArtistHelper.isPlayCountOrStat(it) }
                        ?: "Unknown Artist"
                    }
                    artist = artist!!.trim().ifBlank { "Unknown Artist" }
                    val trackKey = makeDownloadKey(title, artist)
                    if (trackKey in existingKeys) continue

                    val album = rawAlbum.trim().takeUnless { ArtistHelper.isPlayCountOrStat(it) }.orEmpty()
                    val durStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    val durMs = durStr?.toLongOrNull() ?: 0L
                    val bitRateStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    val bitrateKbps = bitRateStr?.toIntOrNull()?.let { it / 1000 }

                    val ext = file.extension.lowercase()
                    val badge = when (ext) {
                        "flac" -> "FLAC"
                        "m4a", "mp4", "aac" -> "M4A AAC"
                        "mp3" -> "320k MP3"
                        "opus", "ogg" -> "OPUS"
                        else -> "AUDIO"
                    }

                    val lrcFile = File(file.parentFile ?: musicDir, file.nameWithoutExtension + ".lrc")
                    val hasLyrics = lrcFile.exists() && lrcFile.length() > 0
                    val lrcText = if (hasLyrics) runCatching { lrcFile.readText() }.getOrNull() else null

                    val entity = DownloadedTrackEntity(
                        trackKey = trackKey,
                        title = title,
                        artist = artist,
                        album = album,
                        filePath = file.absolutePath,
                        fileSizeBytes = file.length(),
                        formatBadge = badge,
                        durationMs = durMs,
                        bitrateKbps = bitrateKbps,
                        isLossless = ext == "flac",
                        hasLyrics = hasLyrics,
                        syncedLyrics = if (lrcText?.contains("[") == true) lrcText else null,
                        plainLyrics = if (lrcText?.contains("[") != true) lrcText else null,
                        lrcFilePath = if (hasLyrics) lrcFile.absolutePath else null,
                        downloadedAtMillis = file.lastModified(),
                    )
                    downloadedTrackDao.insert(entity)
                    existingPaths.add(file.absolutePath)
                    existingKeys.add(trackKey)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (oom: OutOfMemoryError) {
                    // One corrupt/huge file's metadata must not abort the
                    // whole sync or kill the process — skip it.
                    android.util.Log.e("TrackDownloadManager", "Skipping file after OOM: ${file.name}", oom)
                } catch (e: Exception) {
                    android.util.Log.e("TrackDownloadManager", "Failed to import file: ${file.name}", e)
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }

        // 2. Query MediaStore for items in the download folders (active + legacy)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.RELATIVE_PATH,
                MediaStore.Audio.Media.DATE_ADDED,
            )
            val selection: String
            val selectionArgs: Array<String>
            if (dirName != LEGACY_PUBLIC_DIR_NAME) {
                selection = "(${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?)"
                selectionArgs = arrayOf("Music/$dirName%", "Music/$LEGACY_PUBLIC_DIR_NAME%")
            } else {
                selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
                selectionArgs = arrayOf("Music/$dirName%")
            }

            runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    null,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
                        if (uri.toString() in existingUris) continue

                        val rawTitle = cursor.getString(titleCol) ?: "Unknown Track"
                        val rawArtist = cursor.getString(artistCol) ?: "Unknown Artist"
                        val rawAlbum = cursor.getString(albumCol).orEmpty()
                        val title = rawTitle.trim().takeIf { it.isNotBlank() } ?: "Unknown Track"
                        val artist = rawArtist.trim()
                            .takeUnless { ArtistHelper.isPlayCountOrStat(it) }
                            ?.takeIf { it.isNotBlank() } ?: "Unknown Artist"
                        val trackKey = makeDownloadKey(title, artist)
                        if (trackKey in existingKeys) continue

                        val album = rawAlbum.trim()
                            .takeUnless { ArtistHelper.isPlayCountOrStat(it) }.orEmpty()
                        val durMs = cursor.getLong(durCol)
                        val size = cursor.getLong(sizeCol)
                        val mime = cursor.getString(mimeCol).orEmpty().lowercase()
                        val date = cursor.getLong(dateCol) * 1000L

                        val isFlac = mime.contains("flac")
                        val isM4a = mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac")
                        val isMp3 = mime.contains("mp3") || mime.contains("mpeg")
                        val isOpus = mime.contains("opus") || mime.contains("ogg")

                        val badge = when {
                            isFlac -> "FLAC"
                            isM4a -> "M4A AAC"
                            isMp3 -> "320k MP3"
                            isOpus -> "OPUS"
                            else -> "AUDIO"
                        }

                        val entity = DownloadedTrackEntity(
                            trackKey = trackKey,
                            title = title,
                            artist = artist,
                            album = album,
                            filePath = uri.toString(),
                            mediaStoreUri = uri.toString(),
                            fileSizeBytes = size,
                            formatBadge = badge,
                            durationMs = durMs,
                            isLossless = isFlac,
                            downloadedAtMillis = if (date > 0) date else System.currentTimeMillis(),
                        )
                downloadedTrackDao.insert(entity)
                        existingUris.add(uri.toString())
                        existingKeys.add(trackKey)
                    }
                }
            }
        }
    }

    internal fun sanitizeFilename(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "track" }

    private companion object {
        const val PUBLIC_DIR_NAME = TrackDownloadManager.PUBLIC_DIR_NAME
        const val LEGACY_PUBLIC_DIR_NAME = TrackDownloadManager.LEGACY_PUBLIC_DIR_NAME
    }
}
