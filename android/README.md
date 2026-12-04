# Davis Basement — Native Android App (v1.0.x — built by GitHub Actions)

This Kotlin Android app wraps the live GitHub Pages site (`https://dsolovyo-debug.github.io/davis-basement-workshop/`) so **App and Web stay 100% synced automatically**, while adding:
1. **Native Rear-Camera Capture** (`onShowFileChooser` + `FileProvider`) when tapping **Replace Photo** on any drawer, wall bay, or 3D fixture.
2. **OBD2-Style Built-In In-App Auto-Updater** (`REQUEST_INSTALL_PACKAGES` + `MediaStore.Downloads` + next-launch APK cleanup).
3. **Security Hardening**: `backup_rules.xml` & `data_extraction_rules.xml` exclude WebView localStorage/tokens from cloud backup.

## Handoff Note for Claude
Commit `android/` and `.github/workflows/build-apk.yml` into `dsolovyo-debug/davis-basement-workshop` `main` and verify the `Build Android APK` GitHub Actions workflow turns green before reporting the APK as shipped.
