#!/usr/bin/env python3
"""Write the ``update.json`` release asset that Upside clients read.

Reads the package name, version and minSdk from the APK with ``aapt2`` and the signing
certificate with ``apksigner``, both from the newest Android SDK build-tools.

Usage::

    upside_manifest.py app-release.apk --changelog-file notes.md --apk-name mast-1.10.0.apk -o update.json

Copy this file into each app repository; it has no dependencies beyond Python 3.9 and the SDK.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

SCHEMA = 1


def find_build_tool(name: str) -> str:
    """Path of ``name`` in the newest installed build-tools, or ``name`` if it is on PATH."""
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        build_tools = Path(sdk) / "build-tools"
        versions = sorted(
            (path for path in build_tools.glob("*") if (path / name).exists()),
            key=lambda path: [int(part) if part.isdigit() else part for part in re.split(r"[.-]", path.name)],
        )  # fmt: off
        if versions:
            return str(versions[-1] / name)
    return name


def read_badging(apk: Path) -> dict[str, str | int]:
    """Package name, version code, version name and minSdk of ``apk``."""
    output = subprocess.run(
        [find_build_tool("aapt2"), "dump", "badging", str(apk)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout

    package = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", output)
    min_sdk = re.search(r"(?:minSdkVersion|sdkVersion):'(\d+)'", output)
    if not package or not min_sdk:
        raise SystemExit(f"could not read the package details of {apk} with aapt2")
    return {
        "applicationId": package.group(1),
        "versionCode": int(package.group(2)),
        "versionName": package.group(3),
        "minSdk": int(min_sdk.group(1)),
    }


def read_signer_sha256(apk: Path) -> str:
    """SHA-256 digest of the certificate that signed ``apk``, lowercase hex."""
    output = subprocess.run(
        [find_build_tool("apksigner"), "verify", "--print-certs", str(apk)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout

    digests = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F:]+)", output)
    if len(digests) != 1:
        raise SystemExit(f"expected exactly one signer in {apk}, found {len(digests)}")
    return digests[0].replace(":", "").lower()


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda: file.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_manifest(apk: Path, apk_name: str, changelog: str) -> dict:
    badging = read_badging(apk)
    return {
        "schema": SCHEMA,
        **badging,
        "apk": {"name": apk_name, "size": apk.stat().st_size, "sha256": file_sha256(apk)},
        "signerSha256": read_signer_sha256(apk),
        "changelog": changelog,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("apk", type=Path, help="signed release APK")
    parser.add_argument("--apk-name", help="file name of the APK asset on the release (default: the APK's name)")
    parser.add_argument("--changelog-file", type=Path, help="markdown release notes")
    parser.add_argument("--changelog", default="", help="markdown release notes, if no file is given")
    parser.add_argument("-o", "--output", type=Path, help="where to write update.json (default: stdout)")
    args = parser.parse_args(argv)

    changelog = args.changelog_file.read_text(encoding="utf-8") if args.changelog_file else args.changelog
    manifest = build_manifest(args.apk, args.apk_name or args.apk.name, changelog.strip())
    text = json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"

    if args.output:
        args.output.write_text(text, encoding="utf-8")
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
