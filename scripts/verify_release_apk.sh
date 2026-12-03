#!/bin/bash
# Release guard: Room resolves <Database>_Impl through Class.forName, so an APK
# that lost it crashes on the first database access (the Settings screen, the
# workers, anything touching Room). R8 has stripped it from a shipped build
# before, so verify the packaged DEX instead of trusting the build to be green.
set -euo pipefail

cd "$(dirname "$0")/.."

shopt -s nullglob
fail=0

has_class() {
    python3 - "$1" "$2" <<'PY'
import sys, zipfile

apk, cls = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk) as archive:
    dex = b"".join(
        archive.read(name) for name in archive.namelist() if name.endswith(".dex")
    )
sys.exit(0 if cls.encode() in dex else 1)
PY
}

check_module() {
    local module="$1" prefix="$2" cls="$3"
    local found=("$module"/build/outputs/apk/github/release/"$prefix"_*_github-arm64-v8a-A8-release.apk)

    if [ "${#found[@]}" -eq 0 ]; then
        echo "::error::no github release APK for $module; run fastlane build_release first"
        fail=1
        return
    fi

    if has_class "${found[0]}" "$cls"; then
        echo "ok      $cls in ${found[0]##*/}"
    else
        echo "::error::missing $cls in ${found[0]##*/}; this APK crashes when it opens its database"
        fail=1
    fi
}

check_module app BlockAds "app/pwhs/blockads/data/AppDatabase_Impl"
check_module blockadstv BlockAdsTV "app/pwhs/blockadstv/data/TvDatabase_Impl"

exit "$fail"
