#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
abi=${1:?Specify arm64-v8a or x86_64}
version=$(tail -n 2 release/versions.properties | head -n 1 | cut -d= -f1)
source_dir=$(mktemp -d)
trap 'rm -rf "$source_dir"' EXIT
git archive "refs/tags/v$version" | tar -x -C "$source_dir"
fixture_dir="$source_dir/app/src/androidTest/java/com/andmx"
mkdir -p "$fixture_dir"
cp tools/upgrade-base/UpgradeSeedTest.kt "$fixture_dir/"
if [[ $abi == arm64-v8a && -d app/build/linux-runtime/downloads ]]; then
    mkdir -p "$source_dir/app/build/linux-runtime"
    cp -R app/build/linux-runtime/downloads "$source_dir/app/build/linux-runtime/"
fi
./gradlew -p "$source_dir" :app:assembleDebug :app:assembleDebugAndroidTest "-PtestAbi=$abi" --build-cache --stacktrace "${@:2}"
out=build/upgrade-base/$abi
mkdir -p "$out"
cp "$source_dir/app/build/outputs/apk/debug/app-debug.apk" "$out/"
cp "$source_dir/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$out/"
echo "$version" > "$out/version"
