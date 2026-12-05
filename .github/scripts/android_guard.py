#!/usr/bin/env python3
"""Davis Basement Android safety guard (Claude, 2026-12-05).

Runs inside "Sync from Google Drive" after an Android zip from Drive is unpacked into
android/ and before anything is committed. Checks that fixes Google Play and the
review rounds depend on are still there. A failure stops the job; main is unchanged.
The Gradle compile itself is checked afterwards by the "Build Android APK" run.
"""
from __future__ import annotations
import pathlib, re, sys

A = pathlib.Path("android")
fails: list[str] = []
def check(ok: bool, msg: str) -> None:
    print(("ok:   " if ok else "FAIL: ") + msg)
    if not ok: fails.append(msg)
def read(p: str) -> str:
    f = A / p
    return f.read_text(encoding="utf-8") if f.exists() else ""

gradle = read("app/build.gradle.kts")
manifest = read("app/src/main/AndroidManifest.xml")
debug_manifest = read("app/src/debug/AndroidManifest.xml")
activity = "".join(p.read_text(encoding="utf-8") for p in A.glob("app/src/main/java/**/*.kt"))
backup = read("app/src/main/res/xml/backup_rules.xml") + read("app/src/main/res/xml/data_extraction_rules.xml")

m = re.search(r"targetSdk\s*=\s*(\d+)", gradle)
check(bool(m) and int(m.group(1)) >= 36, "targetSdk >= 36 (Google Play rule for new apps since 2026-08-31)")
check("ciVersionCode" in gradle, "versionCode comes from the CI run number (-PciVersionCode)")
check("ANDROID_KEYSTORE_FILE" in gradle, "release signing reads the permanent key from CI secrets")
check('android:allowBackup="false"' in manifest, "allowBackup=false (GitHub token stays off cloud backups)")
check("app_webview" in backup, "backup/data-extraction rules exclude app_webview/ (WebView storage holds the token)")
check("REQUEST_INSTALL_PACKAGES" not in manifest, "REQUEST_INSTALL_PACKAGES not in the main manifest (Play rejects it)")
check("REQUEST_INSTALL_PACKAGES" in debug_manifest or not debug_manifest, "self-updater permission only in the debug (sideload) build")
check(bool(re.search(r"BuildConfig\.DEBUG", activity)), "GitHub self-updater runs only in debug builds")
check("WindowInsetsCompat" in activity, "edge-to-edge inset padding (Android 16 / API 36)")
check("build (" in activity, "updater compares the '(build N)' number, not the 'latest' tag")

bad = [p for p in A.rglob("*") if p.is_file() and p.suffix.lower() in {".jks", ".keystore", ".p12", ".pem", ".pfx"}]
check(not bad, "no signing keys or certificates in android/" + (f" (found {', '.join(map(str, bad))})" if bad else ""))
secret_re = re.compile(r"(ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_\-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY)")
hits = [str(p) for p in A.rglob("*") if p.is_file() and p.stat().st_size < 2_000_000 and secret_re.search(p.read_text(errors="ignore"))]
check(not hits, "no secrets in android/" + (f" (found in {', '.join(hits)})" if hits else ""))

if fails:
    print(f"\nAndroid safety guard FAILED ({len(fails)}). Nothing was committed.")
    sys.exit(1)
print("\nAndroid safety guard passed.")
