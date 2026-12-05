#!/usr/bin/env python3
"""Pure-GitHub Google Drive -> Repo sync script for davis-basement-workshop.
Authenticates read-only using GDRIVE_SERVICE_ACCOUNT_JSON (Google Cloud Service Account).
"""
from __future__ import annotations

import io
import json
import os
import pathlib
import re
import sys
import zipfile
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaIoBaseDownload

CONFIG = {
  "mode": "newest_file",
  "folder_id": "1FjOs2PN_cEeYj9VN-avqVz4o86iCLaJF",
  "pattern": "^(\\d{4}-\\d{2}-\\d{2}_Davis_Basement_index_v[\\d.]+\\.html|index\\.html)$",
  "dest_path": "index.html"
}

# Android drops (Claude 2026-12-05): Gemini stages 'YYYY-MM-DD_Davis_Basement_Android_App_vX.Y.Z[_tag].zip'
# in 01 Code. The highest version is unpacked into android/ only when it is newer than
# android/DRIVE_VERSION. Only android/** and privacy-policy.html are taken from the zip;
# .github/ is never touched (workflow files are changed by Claude directly).
ANDROID = {
  "pattern": r"^\d{4}-\d{2}-\d{2}_Davis_Basement_Android_App_v[\d.]+(_[A-Za-z0-9]+)?\.zip$",
  "state_file": "android/DRIVE_VERSION",
  "allowed_prefixes": ("android/",),
  "allowed_files": ("privacy-policy.html",),
  "blocked_suffixes": (".jks", ".keystore", ".p12", ".pem", ".pfx"),
}


def _version_key(f):
    """Highest version in the file name wins; Drive modifiedTime only breaks ties (Claude 2026-11-30).
    'Newest modified' alone let an older copy win whenever it was touched in Drive."""
    m = re.search(r"[_-]v(\d+(?:\.\d+)*)", f["name"])
    ver = tuple(int(x) for x in m.group(1).split(".")) if m else ()
    return (ver, f["modifiedTime"])


def _inside(root, target):
    """Refuse a Drive file name that would write outside its destination folder."""
    t = target.resolve()
    if t != root and root not in t.parents:
        raise RuntimeError(f"Unsafe destination path: {target}")
    return t


def get_drive_service():
    raw = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON", "").strip()
    if not raw:
        raise RuntimeError("Missing GDRIVE_SERVICE_ACCOUNT_JSON secret in GitHub repository settings.")
    info = json.loads(raw)
    creds = service_account.Credentials.from_service_account_info(
        info, scopes=["https://www.googleapis.com/auth/drive.readonly"]
    )
    return build("drive", "v3", credentials=creds, cache_discovery=False)


def list_folder_files(service, folder_id: str) -> list[dict]:
    items = []
    page_token = None
    q = f"'{folder_id}' in parents and trashed = false and mimeType != 'application/vnd.google-apps.folder'"
    while True:
        resp = service.files().list(
            q=q,
            fields="nextPageToken, files(id, name, modifiedTime, mimeType)",
            pageSize=100,
            pageToken=page_token,
        ).execute()
        items.extend(resp.get("files", []))
        page_token = resp.get("nextPageToken")
        if not page_token:
            break
    return items


def download_file(service, file_id: str, dest: pathlib.Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = service.files().get_media(fileId=file_id)
    buf = io.BytesIO()
    downloader = MediaIoBaseDownload(buf, req)
    done = False
    while not done:
        _, done = downloader.next_chunk()
    dest.write_bytes(buf.getvalue())


def _ver(name: str) -> tuple:
    m = re.search(r"[_-]v(\d+(?:\.\d+)*)", name)
    return tuple(int(x) for x in m.group(1).split(".")) if m else ()


def sync_android(service, repo_root: pathlib.Path) -> bool:
    pat = re.compile(ANDROID["pattern"], re.IGNORECASE)
    zips = [f for f in list_folder_files(service, CONFIG["folder_id"]) if pat.match(f["name"])]
    if not zips:
        print("Android: no app zip in Drive")
        return False
    newest = max(zips, key=_version_key)
    state = repo_root / ANDROID["state_file"]
    current = tuple(int(x) for x in state.read_text().strip().split(".")) if state.exists() else ()
    if _ver(newest["name"]) <= current:
        print(f"Android: {newest['name']} is not newer than {'.'.join(map(str, current))} - nothing to do")
        return False
    tmp = pathlib.Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "android_drop.zip"
    download_file(service, newest["id"], tmp)
    with zipfile.ZipFile(tmp) as z:
        for info in z.infolist():
            name = info.filename
            if info.is_dir():
                continue
            if name.startswith("/") or ".." in pathlib.PurePosixPath(name).parts:
                raise RuntimeError(f"Unsafe path in zip: {name}")
            if name.lower().endswith(ANDROID["blocked_suffixes"]):
                raise RuntimeError(f"Signing key or certificate in the zip, refusing: {name}")
            if not (name.startswith(ANDROID["allowed_prefixes"]) or name in ANDROID["allowed_files"]):
                print(f"Android: skipping {name} (outside android/)")
                continue
            target = _inside(repo_root, repo_root / name)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(z.read(info))
    state.write_text(".".join(map(str, _ver(newest["name"]))) + "\n")
    print(f"Android: unpacked {newest['name']}")
    return True


def main() -> int:
    repo_root = pathlib.Path(".").resolve()
    service = get_drive_service()

    if CONFIG["mode"] == "folder_map":
        for m in CONFIG["mappings"]:
            files = list_folder_files(service, m["folder_id"])
            dest_dir = repo_root / m["dest_dir"]
            for f in files:
                if f["mimeType"].startswith("application/vnd.google-apps."):
                    continue
                target = _inside(repo_root, dest_dir / f["name"])
                print(f"Syncing {f['name']} -> {target}")
                download_file(service, f["id"], target)
    elif CONFIG["mode"] == "newest_file":
        pat = re.compile(CONFIG["pattern"], re.IGNORECASE)
        files = [
            f for f in list_folder_files(service, CONFIG["folder_id"])
            if pat.match(f["name"]) and not f["mimeType"].startswith("application/vnd.google-apps.")
        ]
        if not files:
            raise RuntimeError("No matching source file found in Drive folder.")
        newest = max(files, key=_version_key)
        target = repo_root / CONFIG["dest_path"]
        print(f"Syncing newest {newest['name']} -> {target}")
        download_file(service, newest["id"], target)

    changed = sync_android(service, repo_root)
    out = os.environ.get("GITHUB_OUTPUT")
    if out:
        with open(out, "a") as fh:
            fh.write(f"android_changed={'true' if changed else 'false'}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
