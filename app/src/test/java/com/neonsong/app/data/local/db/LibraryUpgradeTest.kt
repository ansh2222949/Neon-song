package com.neonsong.app.data.local.db

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.repository.SongPlayStatsRepository
import com.neonsong.app.di.DatabaseModule
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LibraryUpgradeTest {
    @Test
    fun opensPopulatedVersion13WithoutResettingDataOrInventingPlays(): Unit = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("neonsong.db", 0, null).use { old ->
            // Frozen DDL from the Neon Song 5.0.7 Room implementation.
            old.execSQL("CREATE TABLE IF NOT EXISTS `artwork_cache` (`cacheKey` TEXT NOT NULL, `url` TEXT NOT NULL, `provider` TEXT NOT NULL, `timestampMillis` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `recommendation_exclusions` (`trackKey` TEXT NOT NULL, `excludedAtMillis` INTEGER NOT NULL, `trackName` TEXT NOT NULL, `artistName` TEXT NOT NULL, PRIMARY KEY(`trackKey`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `saved_playlists` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `mode` TEXT NOT NULL, `tracksJson` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `discoverSignature` TEXT, `customCoverUri` TEXT, `isPinned` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `downloaded_tracks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `artworkUrl` TEXT, `filePath` TEXT NOT NULL, `mediaStoreUri` TEXT, `fileSizeBytes` INTEGER NOT NULL, `formatBadge` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `bitrateKbps` INTEGER, `isLossless` INTEGER NOT NULL, `hasLyrics` INTEGER NOT NULL, `syncedLyrics` TEXT, `plainLyrics` TEXT, `lrcFilePath` TEXT, `downloadedAtMillis` INTEGER NOT NULL)")
            old.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_downloaded_tracks_trackKey` ON `downloaded_tracks` (`trackKey`)")
            old.execSQL("CREATE TABLE IF NOT EXISTS `song_play_stats` (`trackKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `videoId` TEXT, `artworkUrl` TEXT, `totalPlayTimeMs` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastPlayedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`trackKey`))")
            old.execSQL("INSERT INTO saved_playlists VALUES(17,'Road','Old','custom','[]',100,NULL,'content://cover',1)")
            old.execSQL("INSERT INTO song_play_stats VALUES('night|ada','Night','Ada',NULL,NULL,91000,4,2,987)")
            old.execSQL("INSERT INTO artwork_cache VALUES('art','cover','local',7)")
            old.execSQL("INSERT INTO recommendation_exclusions VALUES('x',8,'Title','Artist')")
            old.execSQL("INSERT INTO downloaded_tracks VALUES(4,'dl','Song','Singer','Album',NULL,'music.flac',NULL,312,'FLAC',1000,NULL,1,0,NULL,NULL,NULL,45)")
            old.version = 13
        }
        val db = DatabaseModule.provideAppDatabase(app)
        try {
            val saved = requireNotNull(db.savedPlaylistDao().getById(17))
            assertThat(saved.isPinned).isTrue()
            assertThat(saved.customCoverUri).isEqualTo("content://cover")
            assertThat(db.downloadedTrackDao().findById(4)?.filePath).isEqualTo("music.flac")
            for (table in listOf("artwork_cache", "recommendation_exclusions")) {
                db.openHelper.readableDatabase.query("SELECT * FROM $table").use { assertThat(it.count).isEqualTo(1) }
            }
            val journal = db.librarySyncDao()
            assertThat(journal.history(100)).isEmpty()
            val stats = db.songPlayStatsDao()
            assertThat(stats.find("night|ada")?.playCount).isEqualTo(4)
            SongPlayStatsRepository(stats, db).recordListenedMs("Night", "Ada", null, null, 40000, true)
            assertThat(journal.history(100)).hasSize(1)
            assertThat(stats.find("night|ada")?.totalPlayTimeMs).isEqualTo(131000L)
            journal.link(PlaylistLink(17, "old"))
            db.savedPlaylistDao().deleteById(17)
            assertThat(journal.links()).isEmpty()
        } finally {
            db.close()
        }
    }
}
