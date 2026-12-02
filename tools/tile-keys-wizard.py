#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = []
# ///
"""Fetch your tiles' auth keys from Tile's cloud, once, and save them locally.

This is the ONLY part of Linoleum that talks to the internet, and it only does
so when you run it (ADR-0002). It logs in to Tile's official API exactly like
the `pytile` library (used by Home Assistant), downloads each tile's ID and
16-byte auth key, and writes them to

    ~/.local/share/linoleum/tiles.txt    (mode 0600, one tile per line, ADR-0006)

Nothing else is stored: not your email, not your password, not the session.

Run:  uv run tools/tile-keys-wizard.py
"""
from __future__ import annotations

import base64
import getpass
import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

API = "https://production.tile-api.com/api/v1"
HEADERS = {
    # Same identity pytile uses.
    "User-Agent": "Tile/4774 CFNetwork/1312 Darwin/21.0.0",
    "tile_api_version": "1.0",
    "tile_app_id": "ios-tile-production",
    "tile_app_version": "2.89.1.4774",
}
OUT = Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local/share")) / "linoleum" / "tiles.txt"


class Api:
    def __init__(self) -> None:
        self.client_uuid = str(uuid.uuid4())
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
        )

    def call(self, method: str, path: str, form: dict[str, str] | None = None) -> dict:
        data = urllib.parse.urlencode(form).encode() if form is not None else None
        req = urllib.request.Request(f"{API}/{path}", data=data, method=method)
        for k, v in {**HEADERS, "tile_client_uuid": self.client_uuid}.items():
            req.add_header(k, v)
        if data is not None:
            req.add_header("Content-Type", "application/x-www-form-urlencoded")
        with self.opener.open(req, timeout=20) as resp:
            return json.load(resp)


def b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def to_line(name: str, tile_id: str, key: bytes, tdt: bytes | None, model: str | None, fw: str | None) -> str:
    q = {"v": "1", "name": name, "id": tile_id.lower(), "key": b64url(key)}
    if tdt:
        q["tdt"] = b64url(tdt)
    if model:
        q["model"] = model
    if fw:
        q["fw"] = fw
    return "linoleum:tile?" + urllib.parse.urlencode(q, quote_via=urllib.parse.quote)


def line_id(line: str) -> str | None:
    if not line.startswith("linoleum:tile?"):
        return None
    return urllib.parse.parse_qs(line.split("?", 1)[1]).get("id", [None])[0]


def ask_yes(prompt: str, default: bool = True) -> bool:
    ans = input(f"{prompt} [{'Y/n' if default else 'y/N'}] ").strip().lower()
    return default if not ans else ans.startswith("y")


def main() -> int:
    print(__doc__.split("\n\n")[0])
    print("\nThis will contact production.tile-api.com once. Your password is sent only to Tile.\n")
    email = input("Tile account email: ").strip()
    password = getpass.getpass("Tile account password (not shown): ")

    api = Api()
    try:
        api.call("PUT", f"clients/{api.client_uuid}",
                 {"app_id": HEADERS["tile_app_id"], "app_version": HEADERS["tile_app_version"], "locale": "en-US"})
        api.call("POST", f"clients/{api.client_uuid}/sessions", {"email": email, "password": password})
    except urllib.error.HTTPError as e:
        print(f"\nLogin failed: HTTP {e.code}. Check your email/password." if e.code in (401, 403)
              else f"\nLogin failed: HTTP {e.code} {e.reason}", file=sys.stderr)
        return 1
    finally:
        password = ""  # noqa: F841 — drop our reference

    states = api.call("GET", "tiles/tile_states").get("result", [])
    print(f"\nYour account has {len(states)} tile(s). Fetching details…\n")

    found = []
    for st in states:
        tid = st.get("tile_id")
        try:
            r = api.call("GET", f"tiles/{tid}")["result"]
        except urllib.error.HTTPError as e:
            print(f"  skip {tid}: HTTP {e.code}" + (" (Tile Label, no Bluetooth)" if e.code == 412 else ""))
            continue
        key_b64 = r.get("auth_key")
        if not key_b64:
            print(f"  skip {tid}: no auth key returned")
            continue
        key = base64.b64decode(key_b64)
        if len(key) != 16:
            print(f"  skip {tid}: auth key is {len(key)} bytes, expected 16")
            continue
        fw = r.get("firmware") or {}
        tdt = base64.b64decode(fw["expected_tdt_cmd_config"]) if fw.get("expected_tdt_cmd_config") else None
        name = r.get("name") or tid
        model = (r.get("product") or r.get("archetype") or None)
        found.append((name, tid, key, tdt, model, r.get("firmware_version")))
        dead = " (marked dead)" if r.get("is_dead") else ""
        print(f"  {len(found)}. {name}  id={tid}  model={model}  fw={r.get('firmware_version')}"
              f"  key=OK{dead}")

    if not found:
        print("\nNo tiles with auth keys found.")
        return 1

    while True:
        picks = input("\nWhich tiles to save? (e.g. 1,3 — Enter for all) ").strip()
        if not picks:
            chosen = found
            break
        try:
            nums = [int(i) for i in picks.replace(" ", "").split(",") if i]
        except ValueError:
            nums = []
        if nums and all(1 <= n <= len(found) for n in nums):
            chosen = [found[n - 1] for n in dict.fromkeys(nums)]
            break
        print(f"Please enter numbers between 1 and {len(found)}, separated by commas.")

    OUT.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    existing = OUT.read_text().splitlines() if OUT.exists() else []
    new_ids = {t[1].lower() for t in chosen}
    kept = [l for l in existing if line_id(l) not in new_ids]
    lines = kept + [to_line(*t) for t in chosen]
    # Write a private temp file, then atomically replace: secrets are never readable by others,
    # even if tiles.txt already existed with looser permissions or the write fails half-way.
    tmp = OUT.with_name(f".{OUT.name}.{os.getpid()}.tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write("\n".join(lines) + "\n")
        os.replace(tmp, OUT)
    finally:
        if tmp.exists():
            tmp.unlink()

    print(f"\nSaved {len(chosen)} tile(s) to {OUT} (readable only by you).")
    print("These lines contain secret keys — treat the file like a password.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        print("\nCancelled.")
        sys.exit(130)
