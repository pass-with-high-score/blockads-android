# BlockAds Android — Known Issues & Security Findings

## Security Findings (Identified in Audit)
1. **Unauthenticated Exported `TaskerReceiver` (`AndroidManifest.xml:179`, `TaskerReceiver.kt:31`)** — `android:exported="true"` with no permission or token check allows any local app to stop adblocking/firewall, disable HTTPS filtering, or switch proxy routing/profiles.
2. **Release WebView Debugging & Unvalidated Exported `BrowserActivity` (`BrowserActivity.kt:80, 85`, `AndroidManifest.xml:102`)** — `WebView.setWebContentsDebuggingEnabled(true)` is active in release builds; `BrowserActivity` is exported and loads arbitrary `extra_url`/`dataString` without scheme allowlisting; `allowFileAccess` is not explicitly disabled on API 22–29.
3. **Unrestricted `ElementPickerBridge` (`BrowserWebView.kt:90`, `BrowserViewModel.kt:207`)** — `blockadsPickerProxy` is exposed to all visited pages and `ElementRulePicked` inserts CSS rules for arbitrary domains without checking `isElementPickerActive`.
4. **Unrestricted Cloud Backup (`AndroidManifest.xml:31`, `backup_rules.xml`, `data_extraction_rules.xml`)** — `allowBackup="true"` with empty rules permits unencrypted backup/transfer of WireGuard keys, proxy passwords, Tailscale state, and MITM `ca.key`.
5. **Local Asset Server Exposure & Comment Reflection (`local_server.go:122, 218, 250`, `handler.go:154`)** — `local.pwhs.app` serves over plaintext HTTP and non-browser UIDs (`Gate 3` before `Gate 5`), sets `Access-Control-Allow-Origin: *`, and reflects unvalidated `host` inside `/* ... */` comments.
6. **Unverified Self-Updater Payload (`GitHubUpdateController.kt:204, 285`)** — GitHub release APK downloads check byte length only, without SHA-256 digest verification or signing-cert check before launching installer.
7. **Unbounded Filter ZIP Extraction (`FilterDownloadManager.kt:147`)** — No decompressed size cap during filter ZIP extraction (zip-bomb DoS risk).
8. **Plaintext Cleartext Filter URLs on API 22–27 (`CustomFilterLocalCompiler.kt:340`)** — Allows `http://` URLs where Android < 9 permits cleartext traffic by default.

## Developer & Reliability Issues
1. **Missing Go Engine Watchdog (`RootProxyService.kt:375`)** — Watchdog only checks `iptables` chain presence, not whether the Go DNS engine is alive; engine death causes a silent DNS blackout.
2. **Non-Atomic Local Filter Recompilation (`CustomFilterLocalCompiler.kt:139`)** — `recompileOrUpdateLocally` writes directly to `.trie`/`.bloom` targets; failure mid-compile can corrupt active files.
3. **Fragile Fallback JSON Parser (`FilterListSeeder.kt:196`)** — `parseWithFallback` splits on `"},"` which corrupts nested `"stats": { ... }` objects if triggered.
4. **Main-Thread `runBlocking` (`MainActivity.kt:193, 206`)** — Widget and shortcut handlers block the UI thread reading DataStore.
5. **Open Upstream Issues** — Tracked in `ISSUES_REPORT_2026-06-11.md` (#171/#166/#156/#177 network transport detection, #162 kill-switch compatibility, #170 background auto-update).
6. **API 22 (Android 5.1) Runtime Caveat for Upstream Libraries & Prebuilt Tunnel** — While `minSdk = 22` and 32-bit `armeabi-v7a` APKs compile cleanly with guarded app code and `tools:overrideLibrary` in `AndroidManifest.xml`, the prebuilt `tunnel.aar` (`2026.11.28.e35d3a02`) was compiled with `-androidapi 24` (`libgojni.so` references `__register_atfork` / `stderr` added in API 23 Bionic), and upstream AndroidX/Compose/Navigation3/WorkManager/DataStore libraries declare `minSdkVersion` 23–24. `.github/workflows/update_tunnel.yml` and `scripts/build_tunnel.sh` are updated to `-androidapi 22`, so rebuilding `tunnel.aar` in CI plus testing on a physical API 22 emulator/device is required for native Android 5.1 runtime verification.
