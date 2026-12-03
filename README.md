<div align="center">      
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="128" height="128">
  <h1>BlockAds</h1>
  <p><strong>BlockAds</strong> is a free, open-source ad blocker for Android.</p>
<p>It blocks ads, trackers, and malware system-wide using local VPN-based DNS filtering — no root required, no data collection.</p>
<p>Built with Jetpack Compose and Material 3 for a modern, premium experience.</p>
<p><em>A fork of <a href="https://github.com/pass-with-high-score/blockads-android">pass-with-high-score/blockads-android</a>, baselined at v7.2.2 and further developed by <a href="https://github.com/yashiscool123">yashiscool123</a>.</em></p>
  <br><br>
  <a href="https://github.com/pass-with-high-score/blockads-android/releases">
    <img src="https://img.shields.io/github/v/release/pass-with-high-score/blockads-android?filter=v*">
  </a>
  <a href="https://github.com/pass-with-high-score/blockads-android/releases">
    <img src="https://img.shields.io/github/downloads/pass-with-high-score/blockads-android/total">
  </a>
  <br><br>
  <h4>Download</h4>
  <a href="https://f-droid.org/packages/app.pwhs.blockads">
    <img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" height="80" alt="Get it on F-Droid">
  </a>
  <a href="https://github.com/pass-with-high-score/blockads-android/releases">
    <img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" height="80">
  </a>
  <br><br>
    <a href="https://apt.izzysoft.de/packages/app.pwhs.blockads">
    <img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroidButtonGreyBorder_nofont.png" height="54" alt="Get it at IzzyOnDroid">
  </a>
</div> 

---  

## Screenshots

<div align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="200">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="200">
</div>

---

## Features

* Dual Routing Modes: System-wide ad blocking via VPN (no root needed) OR Root Proxy Mode (via iptables)
* Privacy-first Optional Crash Reporting & Manual Local Logs Export
* Comprehensive Onboarding Flow (Permissions, Battery Optimization, Opt-in telemetry)
* WireGuard Profile Import
* HTTPS Filtering with userspace TCP/IP stack — per-app MITM, cosmetic CSS, JS scriptlets
* CA cert install verification (auto-refresh after returning from Settings)
* 284-domain curated passthrough list keeps banking, payments and gov apps working
* 135+ built-in filter lists curated (StevenBlack, AdGuard DNS, EasyList, OISD, HaGeZi, 1Hosts, GoodbyeAds, and regional/security feeds)
* Region-aware defaults — auto-enables filters for your language
* Real-time DNS query logs with search & filtering
* Security protection — blocks phishing, malware, and malvertising domains
* Dark / Light / System theme with Material 3 dynamic colors
* 7 accent color options + Material You dynamic theming
* Quick Settings tile & home screen widget
* Custom block/allow rules and whitelisting
* Per-app filtering (bypass VPN for selected apps)
* Encrypted DNS (DoH, DoH/3, DoT, DoQ, ODoH, and DNS Stamps) with 47 built-in providers (AdGuard, Cloudflare, Quad9, Mullvad, Control D, CleanBrowsing, NextDNS, DNS.SB, UncensoredDNS, Digitale Gesellschaft, Njalla, LibreDNS, FFMUC, Applied Privacy, Quad101, dnsforge.de, and more), live latency benchmarking, and one-tap **Fastest DNS** selection
* Dedicated **Uncensored** DNS category for zero-filter, censorship-resistant resolvers
* **Tor Network Connect** via SOCKS5 (`127.0.0.1:9050` / Orbot / InviZible Pro) with automatic Tor daemon VPN-bypass prevention
* HTTP/3 (QUIC) and direct DoH/DoH3 blocked by default: UDP 443 and known DoH endpoints are closed for every app, with or without HTTPS filtering, so nothing resolves or fetches around the filter; apps that need HTTP/3 can be exempted one by one (Settings → HTTPS Filtering → Exception apps)
* Fail-closed tunnel: no traffic leaves the device before the filter is up, IPv6 stays inside the tunnel whenever the network can carry it, and the Android Auto style app bypass is an explicit opt-in toggle instead of the default
* Auto-update filter lists on schedule (6h / 12h / 24h / 48h)
* Export / Import settings backup
* Auto-reconnect on boot
* Multi-language support (English, Vietnamese, Japanese, Korean, Chinese, Thai, Spanish)
* 100% local — all data stays on your device

---

## Roadmap & Planned Enhancements

The following roadmap reflects end-user feedback, security hardening priorities, and developer-driven architectural improvements:

### Phase 1 — Security Hardening & Reliability (v7.3.0 – v7.4.0)
* [x] **Automation Intent Security (v7.3.0)**: Gate `TaskerReceiver` broadcasts behind a user opt-in toggle and constant-time bearer token verification so third-party apps cannot silently disable protection or switch proxy profiles.
* [x] **In-App Browser Hardening (v7.3.0)**: Restrict `WebView.setWebContentsDebuggingEnabled` to debug builds only, validate intent URL schemes (`http://`/`https://` only) in `BrowserActivity`, disable `allowFileAccess`/`allowContentAccess`, and gate `ElementPickerBridge` callbacks on active picker state.
* [x] **Backup & Secret Hygiene (v7.3.0)**: Configure `backup_rules.xml` and `data_extraction_rules.xml` to exclude sensitive WireGuard keys, proxy credentials, Tailscale state, and the local MITM CA private key (`ca.key`) from unencrypted cloud backups; add optional AES-256-GCM encrypted backup export/import.
* [x] **Updater, ZIP & Filter Hardening (v7.3.0)**: Verify APK SHA-256 & signing certificate match in `GitHubUpdateController`, enforce ZIP download/extracted caps in `FilterDownloadManager`, block `!#include` HTTPS downgrades, and harden Go MITM local server headers/UID gating.
* [x] **Root Proxy Engine Watchdog (v7.4.0)**: Add active Go engine liveness probing in `RootProxyService` (phone & TV) so `iptables` rules are torn down immediately if the engine exits unexpectedly, preventing silent DNS blackouts.
* [x] **Atomic Filter Updates, Safe JSON Parsing & Async Startup (v7.4.0)**: Stage local recompiles and ZIP extractions atomically, replace brittle regex/split JSON fallbacks with `kotlinx.serialization`, remove main-thread `runBlocking` from widget/shortcut intents, and unwrap `TRANSPORT_VPN` to physical networks on API 22+.
* [x] **API 22+ & ARMv7 Compatibility**: Maintain full Android 5.1+ (API 22+) and 32-bit `armeabi-v7a` support across services, workers, and network monitors.

### Phase 2 — End-User Core Experience & Controls (v7.4.x)
* [ ] **Interactive Query Log Actions & Attribution**: Tap any DNS query log entry to see exactly which filter list(s) blocked it, and one-tap **Allow / Block globally or per-app** directly from the log sheet.
* [ ] **Per-App Domain Rules & App Exclusion**: Allow/block specific domains per application without disabling protection globally, plus quick per-app adblock bypass (`addDisallowedApplication` / UID exclusion).
* [ ] **Pause Timer Choices & Quick Re-Enable**: Extend the notification/tile pause options beyond 1 hour (15m / 30m / 1h / 4h / until Wi-Fi change) with a live countdown.
* [ ] **Whitelist Filter List Subscriptions**: Native support for subscribing to `allowlist` / `@@||` exception lists alongside blocklists so false positives can be managed automatically.
* [ ] **Filter Health & Latency Testing**: Built-in DNS provider latency benchmark (ping/DoH/DoQ RTT) and custom DNS/domain rule tester before saving changes.

### Phase 3 — Profiles, Automation & Network Intelligence (v7.5.x)
* [ ] **Context-Aware Auto-Profiles**: Automatically switch DNS provider, WireGuard/proxy profile, and filter aggressiveness based on Trusted Wi-Fi SSID, cellular network, or roaming state.
* [ ] **Firewall Default-Deny & LAN Isolation**: Optional "Block internet for newly installed apps" prompt, roaming-only block toggle, and per-app LAN (`RFC1918`) access restriction.
* [ ] **Bandwidth & Battery Insights**: Minimal notification mode (hide live counters to reduce wakeups), per-app blocked request trends, and estimated data/battery saved.
* [ ] **Shizuku / ADB Mode & Multi-Tunnel WireGuard**: Support non-root ADB/Shizuku setup where applicable and multiple concurrent or app-scoped WireGuard split-tunnels.

### Phase 4 — Optional Identity & Fingerprint Hardening (proposed)

Blocking an ad removes one request, but the resolver still sees who asked what, and a page can still recognise the device. Everything below is **opt-in** and off by default; the unchecked items are not implemented yet, so the list doubles as the reviewable direction of travel.

* [ ] **Per-query identity masking**: randomize the DNS transaction ID and source port per upstream query, apply 0x20 case randomization to the query name, and pad with EDNS0 to a fixed block size, so a resolver cannot correlate repeated lookups by packet shape, ID sequence or timing.
* [ ] **EDNS Client Subnet scrubbing**: strip ECS options from forwarded queries so an upstream resolver (and whoever it forwards to) cannot derive the device's subnet or coarse location.
* [ ] **Rotating encrypted transports**: reuse one long-lived DoH/ODoH session but rotate the relay and resolver on a schedule, so no single upstream accumulates a browsing pattern; expose it as a "Resolve via relay" switch next to the existing ODoH option.
* [ ] **CNAME uncloaking**: walk the answer chain and block first-party subdomains that CNAME to known tracker hosts — name matching alone cannot see these.
* [ ] **Local DNS response cache**: serve repeated lookups from memory with a short TTL to cut latency, battery use and the number of queries leaving the device.
* [x] **Fail-closed by default**: the tunnel is built with `setBlocking(true)`, so nothing leaks while the engine starts or after it dies; IPv6 is routed whenever the device has IPv6 connectivity, and `allowBypass()` — the wireless Android Auto escape hatch — is reachable only through the "Allow Apps to Bypass VPN" toggle.
* [x] **Block QUIC and DoH3 by default**: HTTP/3 filtering is on out of the box and now applies to every app, not just browsers under HTTPS filtering; DoH bypass blocking is on by default too, and both share a per-app exception list (`filter_exempt_apps`, edited at Settings → HTTPS Filtering → Exception apps) resolved to UIDs and handed to the engine.
* [ ] **Browser header fingerprint masking**: randomize User-Agent, Client Hints and `Accept-Language` per site in the in-app browser, trim Referer, and strip `utm_*` / `fbclid` parameters before the request leaves the device.
* [ ] **Hostname and local-discovery leaks**: randomize the device hostname announced over mDNS/LLMNR and the DHCP client identifier, so the model and the owner's chosen name are not broadcast on every Wi-Fi network joined.
* [ ] **Canvas / WebGL / audio noise** for the in-app browser, applied per session and per site, so scripted fingerprinting cannot build a stable device ID across visits.
* [ ] **Traffic shaping for HTTPS Filtering**: pad MITM'd TLS records and add jitter so record sizes and burst timing do not fingerprint the page being loaded.
* [x] **Retention-first defaults**: one policy (`DnsLogRetention`) decides when DNS logs are pruned, and the periodic cleanup worker, the daily maintenance pass and both log screens all use its cutoff — the previous 14-day fallback in the daily pass is gone; the default window is 7 days instead of "keep everything", and an explicit "never" choice is now honoured by every prune path.

---  

## Community

Join our community:  
[![Reddit](https://img.shields.io/badge/Reddit-Join%20Community-orange?logo=reddit)](https://www.reddit.com/r/BlockAds/)
[![Telegram Channel](https://img.shields.io/badge/Telegram-Channel-blue?logo=telegram)](https://t.me/blockads_android)
[![Telegram](https://img.shields.io/badge/Telegram-Join%20Chat-blue?logo=telegram)](https://t.me/blockads_android_chat)

## Sponsor

If you enjoy BlockAds, consider supporting the project! Your sponsorship helps us maintain and
improve the app.

[![Sponsor](https://img.shields.io/badge/Sponsor-❤️-red?logo=github-sponsors)](https://github.com/sponsors/yashiscool123)

## Build Instructions

### Requirements

* [Android Studio](https://developer.android.com/studio) Ladybug or newer
* JDK 17 or higher
* Android SDK 36 (min SDK 22, including 32-bit `armeabi-v7a`)
* *(Optional - only needed if modifying Go tunnel)* [Go](https://go.dev/doc/install) 1.23+ and [gomobile](https://pkg.go.dev/golang.org/x/mobile/cmd/gomobile)

### Steps

> [!TIP]
> Historical versions of the Go binary (`tunnel.aar`) were committed in the past before being moved to GitHub Releases. To avoid downloading ~1.2GB of old binaries, **use blobless clone (`--filter=blob:limit=1m`)** to download only ~20MB.

1. Clone the repository:
   ```bash
   git clone --filter=blob:limit=1m https://github.com/pass-with-high-score/blockads-android.git
   cd blockads-android
   ```
   *(Or for a shallow clone: `git clone --depth=1 https://github.com/pass-with-high-score/blockads-android.git`)*

2. **(Optional)** Build the Go tunnel AAR/JAR from source (with Android 15 16KB page size support):
   ```bash
   ./scripts/build_tunnel.sh
   # Or
   ./gradlew -Ptunnel.source=local buildGoTunnel
   ```
   *Note: This is completely optional. Gradle automatically resolves a prebuilt, checksum-pinned `tunnel.aar` from GitHub Releases by default. You do not need Go or NDK unless you are modifying Go code in `tunnel/`. See [docs/TUNNEL.md](docs/TUNNEL.md).*

3. Open the project in Android Studio

4. Sync Gradle and run the app on a device or emulator

5. Build from command line:
   ```bash
   ./gradlew assembleDebug
   ./gradlew bundleRelease   # requires signing key
   ```

---  

## How It Works

BlockAds routes DNS queries locally either through a VpnService (Vpn Mode) or via iptables redirection (Root Proxy Mode). These queries are matched against loaded filter lists using a memory-efficient Trie data structure. Matching queries are blocked locally, while all other traffic passes through normally — no data leaves your device.

When HTTPS Filtering is enabled, a userspace TCP/IP stack (gVisor netstack via tun2socks) terminates each TCP/UDP flow in Go, looks up the owning app UID via Android's `ConnectivityManager.getConnectionOwnerUid()`, and only MITMs flows from selected browsers. Cert-pinned apps and the 284-domain curated passthrough list bypass MITM cleanly. Cosmetic CSS rules and EasyList `##+js(…)` / AdGuard `#%#//scriptlet(…)` scriptlets are injected into HTML responses via a tiny in-memory local asset host.

---  

## License

This project is licensed under the **GNU General Public License v3.0**.  
You are free to use, modify, and distribute it under the terms of the license.  
See the full [LICENSE](LICENSE) file for details.

---  

## Credits

### Baseline project

This repository is **baselined from** [pass-with-high-score/blockads-android](https://github.com/pass-with-high-score/blockads-android), created and maintained by [Nguyen Quang Minh](https://github.com/nqmgaming).

Our sincere thanks to the upstream owner for allowing this project to be forked and baselined at upstream **v7.2.2**. The original architecture, design, and code that this work started from are theirs, and the credit for that foundation belongs to them and the upstream community.

### Further development

Everything built **on top of** the v7.2.2 baseline — the enhancements, fixes, and new features added since — comes from the knowledge, innovation, and hands-on experience of this repository's owner and developer, [**yashiscool123**](https://github.com/yashiscool123).

* Upstream project: [pass-with-high-score/blockads-android](https://github.com/pass-with-high-score/blockads-android) (GPL-3.0)
* Upstream author: [Nguyen Quang Minh](https://github.com/nqmgaming)
* Further enhancements & new features: [yashiscool123](https://github.com/yashiscool123)
* Built with [Jetpack Compose](https://developer.android.com/jetpack/compose), [Koin](https://insert-koin.io/), and [Compose Destinations](https://github.com/raamcosta/compose-destinations)

---  

## Contributing

Pull requests and issue reports are welcome.  
Help us improve BlockAds!

### Help us translate BlockAds

Want to see BlockAds in your language?  
Open an issue or submit a PR with your translations.

---

## Star History

[![Star History Chart](https://star-history.dera.page/svg?repos=pass-with-high-score/blockads-android&type=Date)](https://star-history.dera.page/#pass-with-high-score/blockads-android&Date)
