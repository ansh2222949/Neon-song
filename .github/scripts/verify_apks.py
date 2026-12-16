"""Verify signed APKs before publication or check downloads from a tagged release."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile


CERTIFICATE = "66fd545e602187c733267b38094fced644d8fbb3a5d88e908e6c402255bc32a0"
BUILD_TOOLS = "36.0.0"


def signer_jar():
    sdk = Path(os.environ["ANDROID_HOME"])
    jar = sdk / "build-tools" / BUILD_TOOLS / "lib" / "apksigner.jar"
    if not jar.is_file():
        subprocess.run(["sdkmanager", f"build-tools;{BUILD_TOOLS}"], check=True)
    if not jar.is_file():
        raise SystemExit(f"Missing {jar}")
    return jar


def verify(apk, jar, revision):
    result = subprocess.run(
        ["java", "-jar", str(jar), "verify", "--print-certs", str(apk)],
        text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
    )
    if result.returncode:
        raise SystemExit(f"{apk.name} signature verification failed\n{result.stdout}")
    signers = re.findall(r"^Signer #(\d+) certificate SHA-256 digest: ([0-9a-f]+)$", result.stdout, re.M)
    if signers != [("1", CERTIFICATE)]:
        raise SystemExit(f"{apk.name} expected one Neon Song signer, found {signers}")
    if revision:
        with ZipFile(apk) as archive:
            vcs = archive.read("META-INF/version-control-info.textproto").decode()
        if f'"{revision}"' not in vcs:
            raise SystemExit(f"{apk.name} was not built from the tagged commit {revision}")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    print(f"{apk.name} verified with Build Tools {BUILD_TOOLS}, signer SHA-256 {CERTIFICATE}")
    return f"{digest}  {apk.name}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--published-commit")
    parser.add_argument("--beta", action="store_true")
    args = parser.parse_args()
    version = json.loads(Path("version.json").read_text(encoding="utf-8"))["version"]
    names = [f"NeonSong-v{version}-beta.apk"] if args.beta else [
        "NeonSong.apk", f"NeonSong-v{version}-android7.apk",
    ]
    directory = Path("final_apk")
    actual = sorted(p.name for p in directory.glob("*.apk"))
    if actual != sorted(names):
        raise SystemExit(f"Expected {names}, found {actual}")
    jar = signer_jar()
    lines = [verify(directory / name, jar, args.published_commit) for name in actual]
    checksums = directory / "SHA256SUMS.txt"
    if args.published_commit:
        if sorted(checksums.read_text(encoding="utf-8").splitlines()) != sorted(lines):
            raise SystemExit("Published checksums do not match the release APKs")
        print(f"All published checksums and commit {args.published_commit} verified")
    else:
        checksums.write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
