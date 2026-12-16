"""Stage the APK built by Gradle and keep the updater and GitHub release in sync."""

import argparse
import json
import os
from pathlib import Path
import re
import shutil
from zipfile import ZipFile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("variant", choices=["standard", "android7", "beta"])
    args = parser.parse_args()
    outputs = Path("app/build/outputs/apk/release")
    metadata = json.loads((outputs / "output-metadata.json").read_text(encoding="utf-8"))
    if metadata["applicationId"] != "com.neonsong.app" or metadata["variantName"] != "release":
        raise SystemExit("Expected the main Neon Song release package")
    artifact, = metadata["elements"]
    version = artifact["versionName"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise SystemExit("Invalid APK version")
    tag = f"v{version}"
    manifest = json.loads(Path("version.json").read_text(encoding="utf-8"))
    if version != manifest["version"] or artifact["versionCode"] != manifest["versionCode"]:
        raise SystemExit("Update version.json to match the signed APK")
    if os.environ.get("RAW_TAG", tag) != tag:
        raise SystemExit("Requested release tag does not match the APK")
    if not manifest["downloadUrl"].endswith(f"/download/{tag}/NeonSong.apk") or not manifest["releaseUrl"].endswith(f"/tag/{tag}"):
        raise SystemExit("Updater URLs point to a different release")
    apk = outputs / "app-release.apk"
    with ZipFile(apk) as archive:
        names = set(archive.namelist())
        for abi in ("arm64-v8a", "armeabi-v7a", "x86_64"):
            if f"lib/{abi}/libneonsong_media.so" not in names:
                raise SystemExit(f"Missing Rust media library for {abi}")
        if any(p.endswith(("/libneonsong_vault.so", ".keystore", ".jks")) for p in names):
            raise SystemExit("Unexpected key material or legacy vault in APK")
    staging = Path("final_apk")
    staging.mkdir(exist_ok=True)
    name = "NeonSong.apk" if args.variant == "standard" else f"NeonSong-{tag}-{args.variant}.apk"
    shutil.copyfile(apk, staging / name)
    if args.variant == "standard":
        notes = os.environ.get("NOTES", "").strip() or manifest["changelog"].replace("• ", "- ")
        Path("release_body.md").write_text(
            f"## What's new in {version}\n\n{notes}\n\n"
            "## Choose your download\n\n"
            "- Android 10 and newer — `NeonSong.apk`\n"
            f"- Android 7 to 9 — `NeonSong-{tag}-android7.apk`\n\n"
            "Moving from 5.0.3 or an earlier signing key requires a fresh install. "
            "Export your settings and playlists, copy music files to a safe location and "
            "verify the backup before uninstalling. Restore after installation. "
            "The SHA-256 checksums for both APKs are in `SHA256SUMS.txt`.\n",
            encoding="utf-8",
        )
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
            print(f"version={version}", file=out)
    print(f"Staged {name} for {tag} (code {artifact['versionCode']})")


if __name__ == "__main__":
    main()
