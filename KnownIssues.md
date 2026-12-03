# BlockAds Android — Known Issues & Security Findings

## Resolved Security Findings (v7.3.0)
1. **Unauthenticated Exported `TaskerReceiver`** — Fixed: gated behind opt-in `automationEnabled` toggle (default off) and constant-time `EXTRA_TOKEN` bearer token check with Settings UI management.
2. **Release WebView Debugging & Unvalidated Exported `BrowserActivity`** — Fixed: gated `setWebContentsDebuggingEnabled(BuildConfig.DEBUG)`, allowlisted `http`/`https` schemes in `BrowserActivity`, and disabled file/content access in `BrowserWebView`.
3. **Unrestricted `ElementPickerBridge`** — Fixed: `BrowserViewModel` requires `isElementPickerActive == true`, active host match, length <= 512, and rejects `</style>` injection.
4. **Unrestricted Cloud Backup** — Fixed: `backup_rules.xml` & `data_extraction_rules.xml` exclude sensitive keys, datastore prefs, DBs, and logs; added optional AES-256-GCM passphrase encryption for manual exports.
5. **Local Asset Server Exposure & Comment Reflection (`tunnel/internal/mitm/`)** — Go source hardened (`sanitizeAssetHost`, removed wildcard CORS, enforced UID allowlist on `Gate 3`); takes effect in prebuilt binaries once the `Publish Go Tunnel` CI workflow rebuilds `tunnel.aar`.
6. **Unverified Self-Updater Payload** — Fixed: `GitHubUpdateController` validates size, SHA-256 digest (when provided by release metadata), and APK signing certificate SHA-256 against the installed package before prompting install.
7. **Unbounded Filter ZIP Extraction & `!#include` Downgrade** — Fixed: capped ZIP download (100 MB) and extracted output (250 MB) with cleanup on abort, and blocked HTTPS -> HTTP `!#include` downgrades.

## Resolved Developer & Reliability Issues (v7.4.0)
1. **Missing Go Engine Watchdog (`RootProxyService.kt`)** — Fixed: phone & TV `RootProxyService.startWatchdog()` now probe `goTunnelAdapter.isEngineRunning()` every 10s, tearing down `iptables` rules and posting an actionable notification if the Go engine exits unexpectedly.
2. **Non-Atomic Local Filter Recompilation & ZIP Extraction (`CustomFilterLocalCompiler.kt`, `FilterDownloadManager.kt`)** — Fixed: compilation and ZIP extraction stage to temp files and atomically swap only after full success, preserving cached filters on failure.
3. **Fragile Fallback JSON Parser (`FilterListSeeder.kt`, `CustomFilterManager.kt`)** — Fixed: replaced `split("},")` and regex fallbacks with `kotlinx.serialization` element-level parsing that preserves escaped quotes, slashes, and nested `"stats"`/`"meta"` objects.
4. **Main-Thread `runBlocking` (`MainActivity.kt`)** — Fixed: widget and shortcut intent handlers now read DataStore asynchronously via `lifecycleScope.launch`.
5. **VPN Transport Unwrapping & Underlying Network Mapping (`VpnTunnelBuilder.kt`, `NetworkInfoHelper.kt`, `FirewallManager.kt`)** — Fixed: `setUnderlyingNetworks(null)` now applies cleanly on API 22+ and `FirewallManager` / `NetworkInfoHelper` unwrap `TRANSPORT_VPN` to inspect underlying physical Wi-Fi/Cellular/Ethernet networks (#171, #166, #156, #177).

## Remaining Open Items
6. **API 22 (Android 5.1) Runtime Caveat for Upstream Libraries & Prebuilt Tunnel** — While `minSdk = 22` and 32-bit `armeabi-v7a` APKs compile cleanly with guarded app code and `tools:overrideLibrary` in `AndroidManifest.xml`, the prebuilt `tunnel.aar` (`2026.11.28.e35d3a02`) was compiled with `-androidapi 24` (`libgojni.so` references `__register_atfork` / `stderr` added in API 23 Bionic), and upstream AndroidX/Compose/Navigation3/WorkManager/DataStore libraries declare `minSdkVersion` 23–24. `.github/workflows/update_tunnel.yml` and `scripts/build_tunnel.sh` are updated to `-androidapi 22`, so rebuilding `tunnel.aar` in CI plus testing on a physical API 22 emulator/device is required for native Android 5.1 runtime verification.
