#!/usr/bin/env python3
"""A local stand-in for github.com and api.github.com, for trying Upside on an emulator.

It serves one repository whose latest release holds ``APK`` and the ``update.json`` that
``upside_manifest.py`` writes for it. Sign-in shows an "Authorize" link like GitHub's page and
checks the PKCE verifier; asset downloads redirect to ``/storage/...`` like GitHub's. With
``--public`` the repository's download links also work without a token, like a public repository's.
``--abi-apks`` adds APKs for single processor types to the release.

Usage::

    tools/fake_github.py build/e2e/sample-universal-debug.apk --repo friends/sample

The sample app reaches it at http://10.0.2.2:8765 from the emulator.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import secrets
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlparse

sys.path.insert(0, str(Path(__file__).resolve().parent))
from upside_manifest import build_manifest  # noqa: E402

MANIFEST_NAME = "update.json"
LOGIN = "friend"


class FakeGitHub:
    """State shared by all requests: the release and the sign-ins in progress."""

    def __init__(self, apk: Path, abi_apks: list[Path], repo: str, changelog: str, public: bool = False):
        self.repo = repo
        self.public = public
        manifest = build_manifest(apk, apk.name, changelog, abi_apks)
        # an asset's position in this list is its ID
        self.assets: list[tuple[str, bytes]] = [
            (MANIFEST_NAME, json.dumps(manifest, indent=2).encode()),
            *((file.name, file.read_bytes()) for file in [apk, *abi_apks]),
        ]
        self.version_name = manifest["versionName"]
        self.codes: dict[str, str] = {}  # authorization code -> PKCE challenge
        self.tokens: set[str] = set()

    def release(self) -> dict:
        return {
            "tag_name": f"v{self.version_name}",
            "assets": [
                {"id": asset_id, "name": name, "size": len(content)}
                for asset_id, (name, content) in enumerate(self.assets)
            ],
        }


def s256(verifier: str) -> str:
    digest = hashlib.sha256(verifier.encode()).digest()
    return base64.urlsafe_b64encode(digest).rstrip(b"=").decode()


def make_handler(github: FakeGitHub) -> type[BaseHTTPRequestHandler]:
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            url = urlparse(self.path)
            query = {key: values[0] for key, values in parse_qs(url.query).items()}

            if url.path == "/login/oauth/authorize":
                return self.authorize_page(query)
            if url.path.startswith("/storage/"):
                name, content = github.assets[int(url.path.removeprefix("/storage/"))]
                print(f"Sending {name}", flush=True)
                return self.send(200, content, "application/octet-stream")
            if github.public and url.path.startswith(f"/{github.repo}/releases/"):
                return self.public_download(url.path.removeprefix(f"/{github.repo}/releases/"))

            if self.headers.get("Authorization", "").removeprefix("Bearer ") not in github.tokens:
                return self.send_json(401, {"message": "Bad credentials"})
            if url.path == "/user":
                return self.send_json(200, {"login": LOGIN})
            if url.path == f"/repos/{github.repo}/releases/latest":
                return self.send_json(200, github.release())
            prefix = f"/repos/{github.repo}/releases/assets/"
            if url.path.startswith(prefix):
                return self.redirect(f"/storage/{url.path.removeprefix(prefix)}")
            return self.send_json(404, {"message": "Not Found"})

        def public_download(self, path: str) -> None:
            """Answer ``latest/download/<asset>`` and ``download/<tag>/<asset>``."""
            release = github.release()
            asset_name = path.rsplit("/", 1)[-1]
            if path.startswith("latest/download/"):
                return self.redirect(f"/{github.repo}/releases/download/{release['tag_name']}/{asset_name}")

            asset_ids = {asset["name"]: asset["id"] for asset in release["assets"]}
            if path != f"download/{release['tag_name']}/{asset_name}" or asset_name not in asset_ids:
                return self.send_json(404, {"message": "Not Found"})
            return self.redirect(f"/storage/{asset_ids[asset_name]}")

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length", 0))
            form = {key: values[0] for key, values in parse_qs(self.rfile.read(length).decode()).items()}
            if urlparse(self.path).path != "/login/oauth/access_token":
                return self.send_json(404, {"message": "Not Found"})

            # refresh tokens are not tracked, so a restarted server still accepts the app's one
            refreshing = form.get("grant_type") == "refresh_token"
            challenge = github.codes.pop(form.get("code", ""), None)
            if not refreshing and (challenge is None or s256(form.get("code_verifier", "")) != challenge):
                return self.send_json(200, {"error": "bad_verification_code"})
            token = secrets.token_hex(16)
            github.tokens.add(token)
            return self.send_json(200, {
                "access_token": token,
                "expires_in": 28800,
                "refresh_token": secrets.token_hex(16),
                "refresh_token_expires_in": 15811200,
            })  # fmt: off

        def authorize_page(self, query: dict[str, str]) -> None:
            code = secrets.token_hex(8)
            github.codes[code] = query.get("code_challenge", "")
            target = f"{query['redirect_uri']}?{urlencode({'code': code, 'state': query.get('state', '')})}"
            page = (
                "<!doctype html><meta name=viewport content='width=device-width'>"
                "<h2>Fake GitHub</h2><p>Authorize the Upside sample?</p>"
                f"<p><a href='{target}' style='font-size:24px'>Authorize</a></p>"
            )
            self.send(200, page.encode(), "text/html")

        def redirect(self, location: str) -> None:
            self.send_response(302)
            self.send_header("Location", location)
            self.send_header("Content-Length", "0")
            self.end_headers()

        def send_json(self, status: int, body: dict) -> None:
            self.send(status, json.dumps(body).encode(), "application/json")

        def send(self, status: int, body: bytes, content_type: str) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    return Handler


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("apk", type=Path, help="the universal APK the latest release offers")
    parser.add_argument(
        "--abi-apks", type=Path, nargs="+", default=[], metavar="APK", help="its APKs for one processor type each"
    )
    parser.add_argument("--repo", default="friends/sample")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--changelog", default="## Changes\n- Something new\n- A fixed bug")
    parser.add_argument("--public", action="store_true", help="serve the release without sign-in")
    args = parser.parse_args()

    github = FakeGitHub(args.apk, args.abi_apks, args.repo, args.changelog, args.public)
    server = ThreadingHTTPServer(("0.0.0.0", args.port), make_handler(github))
    print(f"Fake GitHub on port {args.port}: {args.repo} {github.version_name}", flush=True)
    server.serve_forever()
    return 0


if __name__ == "__main__":
    sys.exit(main())
