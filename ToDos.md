# BlockAds Android — ToDos

## Completed (v7.4.0 — Workstream 2 Reliability & Bug Fixes)
- [x] Implement Go engine liveness check (`isEngineRunning()`) in `RootProxyService.startWatchdog()` (phone & TV) with immediate `iptables` teardown + stopped notification on engine exit
- [x] Make `CustomFilterLocalCompiler.recompileOrUpdateLocally()` and `FilterDownloadManager.downloadAndExtractZip()` atomic via temp `.tmp`/`.part` files (un-`@Ignore`d `FilterDownloadManagerTest`)
- [x] Replace regex/naive splitting in `FilterListSeeder.parseWithFallback()` and `CustomFilterManager.parseInfoJson()` with `kotlinx.serialization.json.Json` (un-`@Ignore`d `FilterJsonParsingTest`)
- [x] Remove main-thread `runBlocking` from `MainActivity` widget/shortcut handlers using `lifecycleScope.launch`
- [x] Harden physical network / transport detection (`NetworkInfoHelper.resolvePhysicalCapabilities`, `FirewallManager` `TRANSPORT_VPN` unwrap, API 22+ `VpnTunnelBuilder.setUnderlyingNetworks(null)`)

## Completed (v7.3.0 — Workstream 1 Security Hardening)
- [x] Gate `TaskerReceiver` broadcasts behind opt-in `automationEnabled` toggle and constant-time bearer token (`EXTRA_TOKEN`) verification + Settings UI (`AutomationSecurityDialog`)
- [x] Gate `WebView.setWebContentsDebuggingEnabled` to `BuildConfig.DEBUG`, restrict `BrowserActivity` intents to `http://`/`https://`, disable `allowFileAccess`/`allowContentAccess`, and verify `isElementPickerActive` + active host + selector safety in `BrowserViewModel`
- [x] Sanitize `host` reflection and gate `local.pwhs.app` CORS/UID exposure in `tunnel/internal/mitm/local_server.go` & `handler.go` (pending CI `tunnel.aar` rebuild)
- [x] Exclude `file/certs`, `file/datastore`, `database/.`, and debug logs in `backup_rules.xml` & `data_extraction_rules.xml`, and add optional AES-256-GCM encrypted backup export/import (`BackupCryptoHelper` + `EncryptedBackupDialog`)
- [x] Verify APK SHA-256 digest (when present in GitHub release metadata) & signing certificate match before launching installer in `GitHubUpdateController`
- [x] Cap filter ZIP download & uncompressed extraction size (`100 MB` / `250 MB`) in `FilterDownloadManager` and block HTTPS -> HTTP `!#include` downgrade in `CustomFilterLocalCompiler`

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

## Release map (major version per workstream)

| Release | Workstream | Status |
| --- | --- | --- |
| v8.0.0 | WS1 — Interactive DNS query log actions & filter attribution (+ port firewall) | Released |
| v9.0.0 | WS2 — Flexible pause durations & minimal notification mode | Planned |
| v10.0.0 | WS3 — Allowlist / whitelist filter list subscriptions | Planned |
| v11.0.0 | WS4 — DNS latency benchmark & domain rule tester | Planned |
| v12.0.0 | WS5 — Context-aware auto-profiles (Trusted Wi-Fi / Cellular / Roaming) | Planned |
| v13.0.0 | WS6 — Firewall default-deny for new installs & per-app LAN access | Planned |

## Completed (v8.0.0 — WS1 Log Actions & Port Firewall)
- [x] Audit of the interactive log actions: one-tap block, whitelist, wildcard whitelist, per-app allow/block, app firewall toggle and blocked-by filter attribution all present in `DomainDetailBottomSheet` (`DomainDetailBottomSheet` + `LogViewModel`)
- [x] Per-app inbound/outbound port rules with deny-by-default, presets for 7 OS profiles, and live ruleset re-application (`service/portrules`, `ui/firewall/ports`)
- [x] Fixed a regression where `AdBlockVpnService` resolved `PortRuleDao`/`PortFirewallManager` from Koin without the test modules defining them

## Remaining workstreams (detail)
- [ ] WS2: Flexible pause durations (15m / 30m / 1h / 4h / until Wi-Fi change) & minimal notification mode
- [ ] WS3: Allowlist/whitelist filter list subscription support
- [ ] WS4: Built-in DNS latency benchmark & domain rule tester
- [ ] WS5: Context-aware auto-profiles (Trusted Wi-Fi / Cellular / Roaming)
- [ ] WS6: Firewall default-deny for newly installed apps & per-app LAN access toggle
