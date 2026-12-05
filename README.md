# Davis Basement Workshop

3D map, wall photos, drawer-by-drawer photos and a searchable tool inventory of one family's basement workshop.

- Live site: https://dsolovyo-debug.github.io/davis-basement-workshop/
- Android app: `com.davisbasement.workshop`, on Google Play internal testing (also sideloadable from Releases → latest)
- Privacy policy: [privacy-policy.html](privacy-policy.html)

This repo is one of the AI Collaboration Hub projects (Claude + Gemini). The project's Google Drive folder ("Davis Basement" in the hub) holds the Log, Lessons learned, Master Tool Inventory and the `01 Code` drop folder.

## How changes get here

1. **Gemini** saves a new build in Drive `01 Code`:
   - web page: `YYYY-MM-DD_Davis_Basement_index_vNN.N.html`
   - Android app: `YYYY-MM-DD_Davis_Basement_Android_App_vX.Y.Z[_tag].zip` (contents under `android/`, plus `privacy-policy.html` if changed)
2. **Actions → Sync from Google Drive** (run by hand, or by Claude's nightly hub run) copies the **highest version** of each into the repo. An Android zip is applied only if it is newer than `android/DRIVE_VERSION`.
3. **Safety guards** run before anything is committed:
   - `.github/scripts/davis_guard.js`: scripts parse; earlier fixes still present (wall hotspot layer, three.js SRI hash, UTF-8 review log, in-app privacy and delete-data links); no version rollback; every referenced image exists; the page renders at desktop and phone size with no errors, no broken images, no sideways scroll, and wall boxes inside their photos.
   - `.github/scripts/android_guard.py`: targets API 36+, CI version code, permanent-key signing from secrets, token excluded from backups, no install-packages permission or self-updater in the Play build, edge-to-edge insets, no keys or secrets.
   A failed guard stops the job; the live site and the app stay as they were.
4. The commit goes **straight to `main`**: GitHub Pages publishes the site. If the Android app changed, **Build Android APK** runs, publishes the debug APK to Releases → latest, and uploads the signed `.aab` to Google Play internal testing.
5. **Claude** reviews what landed, fixes problems as a new higher version (saved to Drive `01 Code` too, so the next sync keeps it), and writes the hub Log and Ledger.

Rules: no force-pushes, no branch or repo deletion, no secrets and no private personal documents in this repo. Signing keys and the Drive service account live only in repo secrets.

## Layout

| Path | What it is |
|---|---|
| `index.html` | The whole web app (single file) |
| `images/` | Wall, drawer and fixture photos used by the app |
| `privacy-policy.html` | Privacy policy and data-deletion steps (linked from the app and Play Console) |
| `pending_photo_updates.json`, `images/pending/` | Photos replaced from the app, waiting for AI review |
| `manifest.json`, `sw.js`, `.nojekyll` | PWA manifest; a service worker that clears old caches |
| `android/` | Android companion app (WebView of the live site + camera for Replace Photo) |
| `android/store/` | Play Store icon, feature graphic and phone screenshots |
| `.github/workflows/` | Sync from Google Drive; Build Android APK |
| `.github/scripts/` | Drive sync script and the two safety guards |
