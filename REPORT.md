# Reel Saver Security & QA Audit Report (`v2.4.0`)

## Summary
This audit hardened **Reel Saver** across manifest/backup settings, HTTPS-only networking, WebView isolation, URL/filename validation, local redacted diagnostics, request cancellation, delete confirmations, `FLAG_SECURE` on the Profiles tab, and CI security scanning.

> **Build environment note:** This machine does not have JDK 17 or the Android SDK installed, so compilation, unit tests, and Android Lint were **not** executed locally. All XML and Kotlin files passed static XML/syntax/bracket checks here; **GitHub Actions** will run `gitleaks`, `testDebugUnitTest`, `lintDebug`, and `assembleRelease` on push.

---

## Findings & Fixes

| Severity | Area | File | Issue | Fix |
|---|---|---|---|---|
| **High** | Backups | `AndroidManifest.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml` | Default backup behavior could allow app data to be backed up or transferred off-device. | Set `android:allowBackup="false"` and excluded all domains in both backup & data-extraction rules. |
| **High** | Media URL validation | `ReelParser.kt`, `ReelDownloader.kt` | Downloaded media URLs were not verified against an HTTPS + trusted Meta CDN allow-list. | Added `isAllowedMediaUrl()` allowing only `https://` URLs under `cdninstagram.com`, `fbcdn.net`, `instagram.com`, or `ig.me` before downloading. |
| **High** | WebView isolation | `ProfileScreen.kt`, `WebViewFetcher.kt` | Login WebView did not restrict navigation hosts and kept default file/content access settings. | Added `shouldOverrideUrlLoading()` enforcing HTTPS + `isAllowedWebViewHost()`, disabled `allowFileAccess` and `allowContentAccess`, and set `MIXED_CONTENT_NEVER_ALLOW`. |
| **High** | Logout cleanup | `ProfileScreen.kt` | Logout cleared cookies only, leaving WebView cache/history/form data/WebStorage. | `fullLogout()` now clears cookies, `WebStorage`, cache, history, form data, and cancels active jobs. |
| **Medium** | Network security | `res/xml/network_security_config.xml`, `ReelDownloader.kt` | No explicit `network_security_config.xml`; HTTP/HTTPS cross-protocol redirects were enabled. | Added `network_security_config.xml` (HTTPS only, system trust anchors), set `followSslRedirects(false)`, and added an 8 MB response size cap. |
| **Medium** | File name sanitization | `ReelParser.kt`, `ReelDownloader.kt` | Dynamic shortcode/username went straight into MediaStore file names. | Added `sanitizeFileName()` stripping path traversal (`..`), slashes, and special characters, with max length cap. |
| **Medium** | Sensitive screen capture | `MainActivity.kt` | Logged-in Profiles tab appeared in recent-apps screenshots. | Added `FLAG_SECURE` while the **Profiles** tab is active. |
| **Medium** | Error & crash diagnostics | `Diagnostics.kt`, `MainActivity.kt`, `ReelParser.kt` | No local diagnostics screen or crash capture; risk of leaking tokens/signatures in copied errors. | Added `scrubSecrets()`, local-only crash handler, debug-only logger, and a **Diagnostics** card in Settings with Copy & Clear. |
| **Medium** | Input length cap | `ReelParser.kt` | Very large shared text had no length cap. | Capped `extractUrl()` input to 4,096 characters and added `ig.me` support. |
| **Low** | Concurrency & UX | `ProfileScreen.kt`, `MainActivity.kt` | Tab switches in Profiles did not cancel prior requests; Downloads delete had no confirmation. | Added `activeJob?.cancel()` on new profile tasks/logout and an `AlertDialog` delete confirmation in Downloads. |
| **Low** | CI hygiene | `.github/workflows/build.yml` | No secret scan, no lint report artifact, no APK checksum. | Added `gitleaks-action`, `lintDebug` report upload, and `ReelSaver.apk.sha256` checksum attached to GitHub Releases. |

---

## Remaining Items (Requires Your Action)

1. **Permanent Release Signing Key (High for distribution):** Currently `app/build.gradle.kts` still signs release builds with the debug key. To switch to a permanent key without ever committing it:
   - Generate a `.jks` keystore on your computer with `keytool`.
   - Back it up safely in a password manager / offline drive.
   - Store the base64 keystore and passwords in **GitHub → Settings → Secrets and variables → Actions** and wire them into `build.yml`.
2. **Rotate Your GitHub Token:** Since you've been pushing from your terminal with a personal access token, rotate it periodically and use a fine-grained token limited only to `buildswebs/ReelSaver`. Enable 2FA on GitHub.
3. **Optional Future Enhancements:**
   - WorkManager foreground service for very long batch downloads when the app is minimized.
   - Biometric app lock (`androidx.biometric`) for Profiles/Downloads.
   - SplashScreen API (`androidx.core:core-splashscreen`) + Baseline Profile.
   - Pin GitHub Actions in `build.yml` to full commit SHAs.
   - Emulator smoke test job in CI and OWASP dependency check.

---

## Honest Play Store & Play Protect Assessment

- **Google Play Store:** An app that downloads content from Instagram (and uses Instagram's private web endpoints / WebView login) is **very likely to be rejected** under Google Play's policies on third-party service scraping and intellectual property. Using Instagram's name or branding can also create trademark issues.
- **Recommended distribution:** Direct APK install via **GitHub Releases** (what you are already doing).
- **Play Protect warnings:** Because the APK is sideloaded and signed with a debug key, Android may show *"App installed from unknown source"* or a Play Protect prompt. Using a permanent release signing key and verifying the `ReelSaver.apk.sha256` checksum reduces confusion.
- **Privacy summary:** Reel Saver has **no backend server**, collects **no analytics**, never sees or stores your Instagram password, and keeps all history/diagnostics strictly on your phone.

---

## How to Download the New APK
1. Push the updates to `main`.
2. Open **https://github.com/buildswebs/ReelSaver/actions** and wait for both **secret-scan** and **build** to turn green.
3. Open **https://github.com/buildswebs/ReelSaver/releases/tag/latest** and download `ReelSaver.apk` (and `ReelSaver.apk.sha256` if you want to verify integrity).
