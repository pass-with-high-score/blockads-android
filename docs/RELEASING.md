# Releasing

A release is one tag push: `.github/workflows/deploy.yml` builds, signs and
publishes every artifact, and creates the GitHub Release. This page documents
that path, the repository configuration it needs, and the manual procedure to
fall back on when the workflow cannot run.

## The automated path

```sh
git tag v8.1.1
git push origin v8.1.1
```

Tag prefixes select the channel:

| tag | release |
|---|---|
| `vX.Y.Z` | stable — GitHub Release marked `Latest`, F-Droid builds it |
| `beta-*`, `pre-*` | pre-release — hidden from `/releases/latest` and F-Droid |
| `nightly*` | pre-release, internal Play track |

`deploy.yml` then:

1. runs the unit tests and lint for the `fdroid`, `store` and `github` flavors;
2. builds release APKs with `bundle exec fastlane build_release`
   (`:app` and `:blockadstv`, `fdroid` + `github` flavors, per-ABI splits);
3. copies each universal `github` APK to its legacy name
   (`app-universal-release.apk`, `blockadstv-universal-release.apk`) — installs
   up to 7.7.0 look for those names and go permanently update-less without them;
4. builds the `store` AABs;
5. uploads to Play only when `PLAY_STORE_KEY_BASE64` is set
   (`production` for `v*`, `beta` for `beta-*`/`pre-*`, `internal` otherwise);
6. creates or updates the GitHub Release and attaches the APKs, AABs and workflow
   `release-build` artifacts.

The APK set per module is `BlockAds_<version>_github-<abi>-release.apk` for
`arm64-v8a-A8`, `armeabi-v7a-A7`, `x86-X86`, `x86_64-X64` and
`universal-all`, plus `BlockAds_<version>_{fdroid,store}-universal-all-release.apk`;
`blockadstv` mirrors it with `BlockAdsTV_`. The AABs are
`app-store-release.aab` and `blockadstv-store-release.aab`.

## Repository configuration

Settings → Secrets and variables → Actions. Nothing here is committed.

Secrets, all four required for a signed build:

| secret | value |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 release.jks` |
| `STORE_PASSWORD` | `storePassword` from `key.properties` |
| `KEY_ALIAS` | `keyAlias` from `key.properties` |
| `KEY_PASSWORD` | `keyPassword` from `key.properties` |

Optional: `SENTRY_AUTH_TOKEN` (written to `sentry.properties`) and
`PLAY_STORE_KEY_BASE64` (Play upload; the step is skipped when unset, so a fork
without Play access still publishes GitHub assets).

Opt-in crash reports need a DSN this fork owns: `sentry.dsn` in
`local.properties`, `-Psentry.dsn`, or `SENTRY_DSN`. There is no default — a
build without one ships with crash reporting inert and never uses the upstream
project's Sentry org. View-hierarchy and screenshot attachment are off.

With `KEYSTORE_BASE64` empty, CI writes an empty `blockads-release.jks`; Gradle
then enables the release signing config and fails on a corrupt keystore. A
missing secret therefore fails the build rather than silently publishing
unsigned APKs.

`TUNNEL_REPO` (a repository *variable*) points the build at the releases that
hold `tunnel.aar`. It is optional: `tunnel.repo` in `gradle.properties` takes
precedence, and a blank variable is treated as unset and falls through to the
upstream default. See [TUNNEL.md](TUNNEL.md).

## When the tag push does not start a run

On a **fork**, Actions are off until the owner enables them once from the
Actions tab ("I understand my workflows, go ahead and enable them"). Until then
the repository has workflows in state `active` and
`GET /repos/{owner}/{repo}/actions/permissions` already reports
`enabled: true`, yet no run is created for any push — the trigger, not the
runner, is what is missing. A manual dispatch still works in that state.

Toggling the permission off and on rebinds the trigger without a browser, which
is what unblocked this fork:

```sh
gh api -X PUT "repos/<owner>/<repo>/actions/permissions" -F enabled=false
sleep 5
gh api -X PUT "repos/<owner>/<repo>/actions/permissions" -F enabled=true
```

The next push then creates its run; nothing else needs to change.

Diagnose with:

```sh
gh api "repos/<owner>/<repo>/actions/workflows" \
  --jq '.workflows[] | "\(.name)\t\(.path)\t\(.state)"'
gh api "repos/<owner>/<repo>/actions/runs?event=push" --jq .total_count
gh workflow run update_tunnel.yml --repo <owner>/<repo> --ref main   # runner check
```

Once Actions is enabled, re-push the tag to trigger the build:

```sh
git tag -d v8.1.1
git push origin :refs/tags/v8.1.1
git tag v8.1.1
git push origin v8.1.1
```

The workflow creates the release if it is missing and overwrites assets of the
same name, so re-running it after a manual upload is safe.

## Manual procedure

Use this when the tag push cannot be made to run the workflow. It is what
produced 8.1.1.

```sh
# 1. APKs. Task names containing "bundle" flip isBuildingBundle at
#    configuration time and disable the per-ABI splits, so this runs alone.
./gradlew :app:assembleFdroidRelease :blockadstv:assembleFdroidRelease \
          :app:assembleGithubRelease :blockadstv:assembleGithubRelease

# 2. Store bundles, in a separate invocation for the same reason.
./gradlew :app:bundleStoreRelease :blockadstv:bundleStoreRelease
```

Signing comes from `key.properties` + `release.jks` in the repository root (both
gitignored). Without them the APKs are unsigned and cannot be installed over an
existing install.

Then add the legacy-named universal APKs, exactly as `deploy.yml` does:

```sh
cp app/build/outputs/apk/github/release/BlockAds_*_github-universal-all-release.apk \
   app/build/outputs/apk/github/release/app-universal-release.apk
cp blockadstv/build/outputs/apk/github/release/BlockAdsTV_*_github-universal-all-release.apk \
   blockadstv/build/outputs/apk/github/release/blockadstv-universal-release.apk
```

Create the release and upload everything:

```sh
gh release create v8.1.1 --repo <owner>/<repo> --title 8.1.1 \
  --notes-file release-notes.md
gh release upload v8.1.1 --repo <owner>/<repo> --clobber \
  app/build/outputs/apk/fdroid/release/*.apk \
  app/build/outputs/apk/github/release/*.apk \
  blockadstv/build/outputs/apk/fdroid/release/*.apk \
  blockadstv/build/outputs/apk/github/release/*.apk \
  app/build/outputs/bundle/storeRelease/*.aab \
  blockadstv/build/outputs/bundle/storeRelease/*.aab
```

Pre-releases need `--prerelease`; a `v*` tag must not have it, or it will not be
`Latest`.

Verify before announcing:

```sh
unzip -p app/build/outputs/apk/github/release/*universal*.apk META-INF/com/android/build/gradle/app-metadata.properties
unzip -l app/build/outputs/apk/github/release/BlockAds_*_github-arm64-v8a-A8-release.apk | grep libgojni
```

The first prints `versionCode`/`versionName`; the second confirms the packaged
`libgojni.so` size matches the pinned `tunnel.aar`. Finally check that the
release is the repository's latest:

```sh
curl -s "https://api.github.com/repos/<owner>/<repo>/releases/latest" | grep tag_name
```

## Changelogs

`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` for each module,
under 500 characters (the Play limit), no issue references, no translation-only
entries.
