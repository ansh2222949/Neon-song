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
