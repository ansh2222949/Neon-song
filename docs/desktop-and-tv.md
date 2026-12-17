# Desktop and TV migration plan

Reviewed 17 December 2026 against Neon Song 8ef3458 and the local working tree.
The full tracked inventories contain 898 Neon files, 1,626 [LastWave Native](https://github.com/Clash-Projects/LastWave-Native/tree/fcba20c8) files and 446 [Desktop](https://github.com/Clash-Projects/LastWave-Desktop/tree/be91f4a) files. Review concentrates on the affected paths, their dependencies, histories and tests.

## Reference points

| Project | Relevant history and boundaries |
| --- | --- |
| Native 5.4.0 (9a3037c3) | 7c4f3d20 LAN remote, 467fa481 library exchange, c198ae8e pagination. TV starts at ce827c28 with transport 0ccefc87, focus bc5313e7, library 64cfbeef, player db6de99f and queue a05e93b0, merged in e0a1b212. Package com.lastwave.app, conditional TV sources, Room 17 on inspected main with separate history, recommendations and podcast progress. |
| Desktop 3.2.0 (df861b6) | c445643 TLS host, c5b1749 asynchronous controls, 85641de merge, 76ef84c validation, c84d653 frozen export pages. Tauri/Svelte, com.lastwave.lastwave-desktop, Rust/Axum, SQLite saved_playlists with companion_id and local_plays. See [routes](https://github.com/Clash-Projects/LastWave-Desktop/blob/be91f4a/src-tauri/src/companion.rs) and [exchange](https://github.com/Clash-Projects/LastWave-Desktop/blob/be91f4a/src-tauri/src/companion_library.rs). |
| Neon Song | com.neonsong.app, Compose and Hilt, Room 13 (five tables), protected DataStore, Media3, C++ and Rust. Keep AGP 9.5, existing Compose BOM, Room 2.7.1 and OkHttp 4.12. Native main uses AGP 9.1.1, newer Compose/Room 2.8.5, Wear and Sentry. None of those changes is needed. |

The Native and Neon GPL-3.0 license files match. Retain LICENSE and NOTICE.md. Desktop has no root license in the inspected tree. Use published behavior and wire fields only. Write original Kotlin, resources and tests. No upstream code, assets, credentials, patches or binaries are imported.

## Sequence and compatibility

1. Add an outbound-only HTTPS client. Trust the certificate fingerprint in the user-approved LW1 code, isolate requests from account cookies, encrypt the device list with Android Keystore, bind to LAN and stop on revocation. Discovery is advisory. Desktop 3.2 provides a QR/text invite with a private IPv4 address and a two-minute single-use ticket. It has no DNS-SD broadcaster. Allow optional DNS-SD for compatible hosts. No subnet probing.
2. Poll versioned state only while the remote is visible. Support seek, volume, transport, search, queue add and selection by session and version. Stop on disconnect and back off on network loss. Desktop has one active phone credential, no remote revoke route, queue removal/reorder or track handoff. A future Neon host must implement the same v1 contract.
3. Migrate Room 13 to 14 additively. Link local playlist IDs to UUIDs, log individual listens going forward, preserve every old table and aggregate. Never reconstruct a timeline from counts. Upload only portable metadata after explicit sync. Validate complete paginated responses before transactional import. Keep local order, titles and metadata, append missing video IDs, merge likes, deduplicate listens by normalized title, artist and second. No deletion propagation. Publish playlist changes through the existing mirror and observer path.
4. Add isolated TV debug and release variants with their own application IDs and landscape Leanback launcher. Share Neon theme, playback, queue, search, audio preferences and library. Preserve mobile tasks, launcher, native packages, services and signing checks.
5. Verify populated v13 upgrade, idempotence, invalid payload rejection, authenticated protocol and lifecycle, mobile regression tests, TV navigation and both APKs. Inspect merged manifests and native contents. Distinguish simulated peers and devices from live interoperability and physical TV coverage.

## Pair and sync

1. Connect to the same private network. In LastWave Desktop enable **Allow LAN remote control**, choose **Show pairing QR code**, then expand **Enter the code manually**. Protect the entire code like a password.
2. In Neon Song go to **Settings → Services & modules → Desktop sync**. On TV select **Desktop sync** from the side rail. Enter the code, verify the address and press **Authorize**. A successful new pairing replaces Desktop's previous phone. The Android client accepts the manual LW1 code. It has no camera permission or QR reader.
3. Enable **Allow library sync** on the computer only if you want to exchange data. Press **Sync both ways** on Android. Portable tracks require a YouTube video ID. Local file references, artwork URLs, downloads, account data, preferences and provider credentials stay off the wire. Room 13 has no per-play timeline. From version 14 onward the app logs a listen on track transition if completed or heard for at least 30 seconds. Local duration is time heard. Existing playlist track rows have no duration, so those export with zero seconds.
4. The remote updates roughly once per second during playback and every two seconds when paused. Losing connectivity triggers retries up to 30 seconds apart while the screen is visible. **Disconnect** stops polling and keeps the saved computer. **Forget** removes the saved device locally. Use **Revoke pairing** in Desktop to invalidate its grant. A changed address or certificate needs a new invite.

## Compatibility notes for a Neon Song Desktop host

Implement the [Desktop routes](https://github.com/Clash-Projects/LastWave-Desktop/blob/df861b6/src-tauri/src/companion.rs) over TLS with the DNS SAN `lastwave-companion.local`. The client resolves this name only to the literal private IPv4 address in the accepted invite. LW1 uses a SHA-256 hash of the DER leaf certificate and a single-use ticket, each encoded as unpadded URL-safe Base64. The client accepts a 43-character URL-safe bearer grant from POST `/v1/pair`. Require it for state, command, search and library requests. An optional DNS-SD advertisement under `_neonsong._tcp.` or `_lastwave._tcp.` supplies a display name only. No advertisement authorizes a request.

The client posts batches of up to 500 items, requesting export on the last POST. It follows GET cursors, combines split playlists by UUID and limits a download to 48 MiB, 200,000 records and 256 continuation cursors. An earlier batch may already be committed on Desktop when a later exchange fails. Retrying is additive. A changed local playlist aborts the local merge. Existing local names, order and duplicates survive. Incoming additions use video ID as identity. Equal names alone do not identify playlists. Remote listens appear in **Recent listens** without changing local skip counts or being scrobbled again. Removing an item on one side does not remove it on the other.

## Builds and verification

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:testTvDebugUnitTest --tests "com.neonsong.app.tv.*" :app:assembleTvDebug
```

Phone tasks and application IDs stay unchanged. The TV source set lives under `app/src/tv`. The independent `tvDebug` and `tvRelease` builds use `com.neonsong.app.tv.debug` and `com.neonsong.app.tv`. The TV release uses the same signer verification as mobile. TV playlist backups go to Downloads/Neon Song TV. Use a D-pad to select a section, move right to enter it and press Back to return to navigation. Shoulder buttons skip tracks and Start toggles playback.

TV Home offers quick play and catalog picks. Search accepts text or a system speech recognizer. Save results as a playlist, select songs for playback, add to the queue or reorder a custom list. Now playing includes likes, seeking and offline downloads through Neon Song's existing download manager. Saved files appear in Library. The TV queue supports moving and removing songs, shuffle, repeat and clearing upcoming tracks. Lyrics support seeking when timestamps are available. Sound & color shares the app's playback preferences and equalizer.

The TV interface has no dedicated account sign-in, Jam, casting management, video, recognition, updater, statistics or advanced artist and album browsing screens. Its preferences and database are local to its package. It does not share the phone's data directory. Restoring a playlist backup creates fresh desktop links because the legacy backup format has no remote identities. After a restore, syncing with an existing host can create a second playlist with the same name.

For a live check, pair a spare desktop profile, add distinct test playlists and listens to both sides, sync twice and compare identities and counts. Change a queue on Desktop before selecting a stale row. Verify a refresh, stop the host, reconnect it and then revoke pairing. Check navigation, seeking, focus, lyrics and EQ on a TV with speakers or headphones. Keep production credentials and backups out of test fixtures.

### Verification on 17 December 2026

The working tree included the owner's in-progress changes. Both debug APKs built and passed signature verification. The phone retained its regular launcher and the TV build exposed a Leanback launcher with optional touch. Kotlin compilation also passed for both variants in a separate export without the pre-existing changes.

- **Mobile** passed 928 tests with zero skips. The populated Room 13 fixture kept its five existing tables and rows when opened as version 14. The library test exercised upload, paginated import, a repeated merge, a malformed last page and a local edit during sync. The local TLS server tested certificate rejection, pairing, authenticated playback and absence of cookies. Controlled peers simulated interruption, reconnection, disconnect and revocation.
- **TV** passed four TV-specific tests covering media keys, seek limits, offline controls and duplicate download prevention. Download tests used a simulated transfer manager.
- **Device checks** used separate debug packages on an Android 17 phone. Verified guest navigation and the desktop screen. Landscape D-pad input reached Search, Library, Sound & color and Desktop sync. Inspected screenshots and corrected the rail fit and misplaced empty states. This check preceded the final TV download addition. Removed the temporary apps after testing.
- **Regression coverage** included USB signal routing, external audio effects, Discord, Liquid Glass, motion and player selection. An existing randomized player selection test failed once and passed on rerun. An early Windows TLS test failed when the test server closed a socket too soon. The fixture now waits for the peer to finish.
- **Remaining checks** include live LastWave Desktop pairing and exchange, physical TV navigation, actual media playback, file transfers, catalog responses, provider sign-ins, hardware DAC output and signed release packages. No production database was accessed. Both APKs contain the existing native audio, SoXR and USB libraries for all four ABIs. The Rust media library is present on ARM32, ARM64 and x86-64 only.

## Changed files

### Room upgrade and playback history

- [AppDatabase.kt](../app/src/main/java/com/neonsong/app/data/local/db/AppDatabase.kt)
- [LibrarySyncDao.kt](../app/src/main/java/com/neonsong/app/data/local/db/LibrarySyncDao.kt) (new)
- [SongPlayStatsRepository.kt](../app/src/main/java/com/neonsong/app/data/repository/SongPlayStatsRepository.kt)
- [DatabaseModule.kt](../app/src/main/java/com/neonsong/app/di/DatabaseModule.kt)
- [LibraryUpgradeTest.kt](../app/src/test/java/com/neonsong/app/data/local/db/LibraryUpgradeTest.kt) (new)

### Pairing, nearby names and remote protocol

- [ProtectedPreferences.kt](../app/src/main/java/com/neonsong/app/data/local/ProtectedPreferences.kt)
- [PairedComputers.kt](../app/src/main/java/com/neonsong/app/data/desktop/PairedComputers.kt) (new)
- [DesktopSession.kt](../app/src/main/java/com/neonsong/app/data/desktop/DesktopSession.kt) (new)
- [DesktopMonitor.kt](../app/src/main/java/com/neonsong/app/data/desktop/DesktopMonitor.kt) (new)
- [DesktopConnection.kt](../app/src/main/java/com/neonsong/app/data/desktop/DesktopConnection.kt) (new)
- [NearbyDesktops.kt](../app/src/main/java/com/neonsong/app/data/desktop/NearbyDesktops.kt) (new)
- [DesktopTlsTest.kt](../app/src/test/java/com/neonsong/app/data/desktop/DesktopTlsTest.kt) (new)

### Library synchronization

- [DesktopLibrary.kt](../app/src/main/java/com/neonsong/app/data/desktop/DesktopLibrary.kt) (new)
- [LibraryExchange.kt](../app/src/main/java/com/neonsong/app/data/desktop/LibraryExchange.kt) (new)
- [SavedPlaylistEntity.kt](../app/src/main/java/com/neonsong/app/data/local/db/SavedPlaylistEntity.kt)
- [PlaylistRepository.kt](../app/src/main/java/com/neonsong/app/data/playlist/PlaylistRepository.kt)
- [LibraryRoundTripTest.kt](../app/src/test/java/com/neonsong/app/data/desktop/LibraryRoundTripTest.kt) (new)
- [DesktopProtocolTest.kt](../app/src/test/java/com/neonsong/app/data/desktop/DesktopProtocolTest.kt) (new)

### Mobile settings and remote UI

- [DesktopRemoteViewModel.kt](../app/src/main/java/com/neonsong/app/ui/desktop/DesktopRemoteViewModel.kt) (new)
- [DesktopRemoteScreen.kt](../app/src/main/java/com/neonsong/app/ui/desktop/DesktopRemoteScreen.kt) (new)
- [NavGraph.kt](../app/src/main/java/com/neonsong/app/ui/navigation/NavGraph.kt)
- [Screen.kt](../app/src/main/java/com/neonsong/app/ui/navigation/Screen.kt)
- [SettingsScreen.kt](../app/src/main/java/com/neonsong/app/ui/settings/SettingsScreen.kt)
- [SettingsSearchIndex.kt](../app/src/main/java/com/neonsong/app/ui/settings/SettingsSearchIndex.kt)

### Android TV

- [build.gradle.kts](../app/build.gradle.kts)
- [FileExportHelper.kt](../app/src/main/java/com/neonsong/app/util/FileExportHelper.kt)
- [AndroidManifest.xml](../app/src/tv/AndroidManifest.xml) (new)
- [television_banner.xml](../app/src/tv/res/drawable/television_banner.xml) (new)
- [television_wordmark.xml](../app/src/tv/res/drawable/television_wordmark.xml) (new)
- [LivingRoomActivity.kt](../app/src/tv/java/com/neonsong/app/tv/LivingRoomActivity.kt) (new)
- [TelevisionHome.kt](../app/src/tv/java/com/neonsong/app/tv/TelevisionHome.kt) (new)
- [TelevisionLibrary.kt](../app/src/tv/java/com/neonsong/app/tv/TelevisionLibrary.kt) (new)
- [TelevisionDownloads.kt](../app/src/tv/java/com/neonsong/app/tv/TelevisionDownloads.kt) (new)
- [ListeningPanel.kt](../app/src/tv/java/com/neonsong/app/tv/ListeningPanel.kt) (new)
- [SoundOptions.kt](../app/src/tv/java/com/neonsong/app/tv/SoundOptions.kt) (new)
- [RemoteKeysTest.kt](../app/src/testTvDebug/java/com/neonsong/app/tv/RemoteKeysTest.kt) (new)
- [TelevisionDownloadsTest.kt](../app/src/testTvDebug/java/com/neonsong/app/tv/TelevisionDownloadsTest.kt) (new)

### Documentation

- [desktop-and-tv.md](../docs/desktop-and-tv.md) (new)
- [NOTICE.md](../NOTICE.md)
