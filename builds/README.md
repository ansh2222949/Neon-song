# Android APK builds

The [5.0.3 update](https://github.com/ansh2222949/Neon-song/releases/tag/v5.0.3) uses version code `29` and package `com.neonsong.app`. Use `NeonSong.apk` on Android 10 or newer and `NeonSong-v5.0.3-android7.apk` on Android 7 to 9.

Follow the [toolchain setup](../README.md#build-from-source) first. Gradle builds native media libraries from pinned Rust dependencies. Run `cargo fetch --locked --manifest-path media/neonsong-media/Cargo.toml` before the first build and after a lockfile change.

Starting with 5.0.4 (code `30`), local and GitHub builds use a new signing key for `com.neonsong.app`. The previous key was lost. Android requires a fresh install when moving from the 5.0.3 certificate. Export a backup in **Settings → Data & Storage → Backup**, copy it and any downloads to a safe location, and verify both the backup and the new APK before uninstalling. Restore the backup after installation and sign in again. The backup contains portable settings and playlists. Keep separate copies of music files.

## Check a download

In the directory containing the APK, compare the result of `sha256sum NeonSong.apk` or `Get-FileHash .\NeonSong.apk -Algorithm SHA256` with the release’s `SHA256SUMS.txt`. The file hash changes with each build. Use the signer fingerprint for the matching version.

Use Android SDK Build Tools to check the signing certificate.

```bash
apksigner verify --print-certs NeonSong.apk
```

Expected signer SHA-256 from 5.0.4 onward

```text
66fd545e602187c733267b38094fced644d8fbb3a5d88e908e6c402255bc32a0
```

The previous 5.0.3 APK uses `78deb8ecb9caf81d3b5a6af69f8af7d9f1c9ed1292a2ba9c9820c470c74b9c65`. Keep the new keystore backed up separately from its password. GitHub Actions can use a saved secret but cannot return the keystore for recovery.

## Local debug APK

```bash
./gradlew :app:assembleDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. It uses `com.neonsong.app.debug`, a separate debug key, and its own data directory.

## Release builds

Use the same source revision and Gradle tasks on the laptop and GitHub Actions. Run `./gradlew :app:verifyReleaseSigner :app:assembleRelease` for the optimized APK. CI publishes optimized APKs only. All release variants must match the certificate in `app/build.gradle.kts`. A different signer can prevent an in-place update from an older APK.

Set `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` in ignored local settings. For GitHub use `SIGNING_KEY` (base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS` and `KEY_PASSWORD`. The workflows verify every staged APK before upload. Pull requests use a separate debug build without signing secrets.

## Publishing

1. Bump `versionName` and `versionCode` in `app/build.gradle.kts`. Match both in `version.json` and update the changelog and tagged download URLs.
2. Run `./gradlew :app:testDebugUnitTest :app:verifyReleaseSigner :app:assembleRelease`. To build the legacy APK, save the standard APK first and run `./gradlew :app:assembleRelease -PminSdk=24`.
3. With signing configured in GitHub Actions, a push to `main` runs the [build workflow](../.github/workflows/build.yml). It stages both APKs, checks the metadata, native libraries and signing certificates, then publishes a new tag and release with checksums. The [manual release workflow](../.github/workflows/release.yml) targets an existing version tag.

### Local signing

Keep the keystore on the release machine. Run `python .github/scripts/stage_apk.py standard` after the standard build and `python .github/scripts/stage_apk.py android7` after the legacy build. Verify both APKs with `apksigner`. From `final_apk` run `sha256sum *.apk > SHA256SUMS.txt` with a Unix shell.

Create a GitHub release for the tested commit with the tag from `version.json`. Use the generated `release_body.md` for notes. Upload only the two APKs and `SHA256SUMS.txt`. When `SIGNING_KEY` is absent, the build workflow runs tests and checks the published files for that commit. If you publish after the test run, start **Build Neon Song APK** again on the release commit to verify the checksums and certificates.

## Provider configuration

Local and CI builds use the same API defaults. Add personal credentials in Settings under Provider Modules and Addons. Optional provider keys enable TIDAL metadata, Musixmatch lyrics and a personal Neon Song lyrics service. Configure a streaming add-on separately with its own HTTPS endpoint and signing key. Keys stay on the device and are excluded from settings backups.

Remove old provider secrets from CI and revoke exposed credentials at their issuer. Existing APKs, Git history and earlier backups may still contain old credentials. Never upload the signing keystore or account backups as build artifacts.

APK files, generated build outputs, local databases, diagnostic dumps, backup snapshots, and internal audit reports are excluded from Git by the root `.gitignore`. See [the documentation index](../docs/README.md) for public project documentation.
