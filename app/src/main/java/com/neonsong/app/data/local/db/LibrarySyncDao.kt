package com.neonsong.app.data.local.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(
    tableName = "playlist_links",
    foreignKeys = [ForeignKey(
        entity = SavedPlaylistEntity::class,
        parentColumns = ["id"],
        childColumns = ["playlistId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("remoteId", unique = true)],
)
data class PlaylistLink(@PrimaryKey val playlistId: Long, val remoteId: String)

@Entity(tableName = "listen_events")
data class ListenEvent(
    @PrimaryKey val eventKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val playedAtMillis: Long,
) {
    companion object {
        // The desktop compares each normalized field and the UTC second separately.
        fun of(title: String, artist: String, album: String, duration: Long, timestamp: Long): ListenEvent {
            val name = title.trim().lowercase()
            val by = artist.trim().lowercase()
            val key = "${timestamp / 1000}:${name.length}:$name$by"
            return ListenEvent(key, title, artist, album, duration, timestamp)
        }
    }
}

@Dao
interface LibrarySyncDao {
    @Insert
    suspend fun link(value: PlaylistLink)

    @Query("SELECT * FROM playlist_links")
    suspend fun links(): List<PlaylistLink>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun record(events: List<ListenEvent>): List<Long>

    @Query("SELECT * FROM listen_events ORDER BY playedAtMillis DESC LIMIT :limit")
    suspend fun history(limit: Int): List<ListenEvent>
}

internal val librarySyncMigration = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE playlist_links (
                playlistId INTEGER NOT NULL PRIMARY KEY, remoteId TEXT NOT NULL,
                FOREIGN KEY(playlistId) REFERENCES saved_playlists(id) ON DELETE CASCADE
            )""",
        )
        db.execSQL("CREATE UNIQUE INDEX index_playlist_links_remoteId ON playlist_links(remoteId)")
        db.execSQL(
            """CREATE TABLE listen_events (
                eventKey TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL,
                album TEXT NOT NULL, durationMs INTEGER NOT NULL, playedAtMillis INTEGER NOT NULL
            )""",
        )
    }
}
