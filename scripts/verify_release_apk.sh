#!/bin/bash
# Release guard: Room resolves <Database>_Impl through Class.forName, so any
# artifact that lost it crashes on the first database access (Settings, the
# workers, anything touching Room). Shrinking can strip it, and a KSP run that
# emits nothing for one variant drops it without failing the build, so no keep
# rule or green build proves it shipped. Only the packaged DEX does, and every
# variant has to be checked because the failure picks variants arbitrarily.
set -euo pipefail

cd "$(dirname "$0")/.."

shopt -s nullglob
fail=0
checked=0

has_class() {
    python3 - "$1" "$2" <<'PY'
import sys, zipfile

artifact, cls = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(artifact) as archive:
    # APKs keep classes.dex at the root; AABs keep base/dex/classes*.dex.
    dex = b"".join(
        archive.read(name) for name in archive.namelist() if name.endswith(".dex")
    )
sys.exit(0 if cls.encode() in dex else 1)
PY
}

# check_artifact <label> <directory> <filename glob> <required class>
check_artifact() {
    local label="$1" dir="$2" glob="$3" cls="$4"
    local found=("$dir"/$glob)

    if [ "${#found[@]}" -ne 1 ]; then
        echo "::error::expected exactly one $label in $dir, found ${#found[@]}"
        fail=1
        return
    fi

    if has_class "${found[0]}" "$cls"; then
        echo "ok      $label: $cls"
        checked=$((checked + 1))
    else
        echo "::error::$label (${found[0]##*/}) is missing $cls; it crashes when it opens its database"
        fail=1
    fi
}

check_artifact "phone fdroid APK" app/build/outputs/apk/fdroid/release \
    "BlockAds_*_fdroid-arm64-v8a-A8-release.apk" "app/pwhs/blockads/data/AppDatabase_Impl"
check_artifact "phone github APK" app/build/outputs/apk/github/release \
    "BlockAds_*_github-arm64-v8a-A8-release.apk" "app/pwhs/blockads/data/AppDatabase_Impl"
check_artifact "TV fdroid APK" blockadstv/build/outputs/apk/fdroid/release \
    "BlockAdsTV_*_fdroid-arm64-v8a-A8-release.apk" "app/pwhs/blockadstv/data/TvDatabase_Impl"
check_artifact "TV github APK" blockadstv/build/outputs/apk/github/release \
    "BlockAdsTV_*_github-arm64-v8a-A8-release.apk" "app/pwhs/blockadstv/data/TvDatabase_Impl"
check_artifact "phone store AAB" app/build/outputs/bundle/storeRelease \
    "*.aab" "app/pwhs/blockads/data/AppDatabase_Impl"
check_artifact "TV store AAB" blockadstv/build/outputs/bundle/storeRelease \
    "*.aab" "app/pwhs/blockadstv/data/TvDatabase_Impl"

echo "verified $checked artifact(s)"
exit "$fail"
