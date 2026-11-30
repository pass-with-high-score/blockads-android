# BlockAds Android — ToDos

## Completed (v7.2.4)
- [x] Memory footprint optimization & leak elimination (mmap GeoIP DB, unified/bounded `AppIconCache`, `LruCache` bounds for `BrowserAdBlocker` & `FirewallPromptManager`, shared `AppScope`, `VpnEngineCoordinator` watcher cancellation, `TrustedNetworkManager.stop()`, WebView/popup teardown, `BlockAdsApplication.onTrimMemory`)
- [x] Uncensored DNS category (`DnsCategory.UNCENSORED`) with 8 live-verified no-filter resolvers
- [x] Live DNS latency & ping testing across all 47 resolvers + one-tap **Fastest DNS** auto-selection & latency sort
- [x] **Tor Network Connect** card & delegate routing traffic through Tor SOCKS5 (Orbot / InviZible Pro) with automatic anti-loop exclusion in `VpnTunnelBuilder`

## Completed (v7.2.3)
- [x] Perform security engineer vulnerability & exploit audit
- [x] Perform developer code quality, concurrency & API compatibility audit
- [x] Scrape `filterlists.com` and add 34 live-verified filter lists (`137` total) + local compiler fallback for built-ins
- [x] Scrape public DNS directories (AdGuard DNS KB & DNSCrypt resolvers) and add 24 live-verified DNS providers (`40` total)
- [x] Lower `minSdk` to `22` (Android 5.1+) with `armeabi-v7a` 32-bit ABI support and guard API 23+/24+ system calls
- [x] Update `README.md` with end-user feature enhancements and roadmap

## Upcoming — Security & Stability (v7.3.x)
- [ ] Gate `TaskerReceiver` broadcasts behind opt-in toggle and secret token verification
- [ ] Gate `WebView.setWebContentsDebuggingEnabled` to `BuildConfig.DEBUG`, validate `BrowserActivity` URL schemes, disable `allowFileAccess`/`allowContentAccess`, and verify `isElementPickerActive` in `BrowserViewModel`
- [ ] Sanitize hostname reflection and gate `local.pwhs.app` CORS/exposure in `tunnel/internal/mitm/local_server.go`
- [ ] Populate `backup_rules.xml` & `data_extraction_rules.xml` to exclude `ca.key`, WireGuard/proxy secrets, Tailscale keys, and logs; add encrypted `.blockads` backup option
- [ ] Verify APK SHA-256 & signing certificate before launching installer in `GitHubUpdateController`
- [ ] Implement Go engine liveness check in `RootProxyService.startWatchdog()`
- [ ] Make `CustomFilterLocalCompiler.recompileOrUpdateLocally()` atomic via temp files

## Upcoming — End-User Features (v7.4.x – v7.5.x)
- [ ] Interactive DNS Query Log actions (one-tap Allow/Block global & per-app + filter attribution)
- [ ] Flexible pause durations (15m / 30m / 1h / 4h / until Wi-Fi change) & minimal notification mode
- [ ] Allowlist/whitelist filter list subscription support
- [ ] Built-in DNS latency benchmark & domain rule tester
- [ ] Context-aware auto-profiles (Trusted Wi-Fi / Cellular / Roaming)
- [ ] Firewall default-deny for newly installed apps & per-app LAN access toggle
