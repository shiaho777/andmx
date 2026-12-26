#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 4 || $# -gt 5 ]]; then
    echo "Usage: $0 VERSION_NAME VERSION_CODE SIGNING_KEYSTORE OUTPUT_DIR [EXPECTED_CERTIFICATE_SHA256]" >&2
    exit 2
fi

version_name=$1
version_code=$2
keystore=$3
output=$4
expected_cert=${5:-}
gradle_version_args=(
    -PandmxGithubRelease=true "-PandmxVersionName=$version_name" "-PandmxVersionCode=$version_code"
)

root=$(cd "$(dirname "$0")/.." && pwd)
python3 "$root/tools/verify_release.py" --version "$version_name" "$version_code"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" ]]; then
    sdk=$(sed -n 's/^sdk\.dir=//p' "$root/local.properties" 2>/dev/null || true)
fi
if [[ -z "$sdk" || ! -f "$keystore" ]]; then
    echo "Set ANDROID_HOME and provide a keystore file." >&2
    exit 2
fi
build_tools="$sdk/build-tools/${ANDMX_PREVIEW_BUILD_TOOLS:-36.0.0}"
for binary in zipalign apksigner aapt; do
    if [[ ! -x "$build_tools/$binary" ]]; then
        echo "Install Android SDK Build-Tools 36.0.0 or set ANDMX_PREVIEW_BUILD_TOOLS." >&2
        exit 2
    fi
done

mkdir -p "$output"
output=$(cd "$output" && pwd)
keystore=$(cd "$(dirname "$keystore")" && pwd)/$(basename "$keystore")
work=$(mktemp -d "$output/.preview.XXXXXX")
trap 'rm -rf "$work"' EXIT

apk_name="andmx.${version_name}.APK"
revision=$(git -C "$root" rev-parse HEAD)
dirty=false
if [[ -n $(git -C "$root" status --porcelain) ]]; then
    dirty=true
fi
(
    cd "$root"
    ./gradlew :app:assembleRelease --no-daemon \
      "${gradle_version_args[@]}" -PtestAbi=arm64-v8a </dev/null
)
unsigned="$root/app/build/outputs/apk/release/app-release-unsigned.apk"
"$build_tools/zipalign" -P 16 -f 4 "$unsigned" "$work/aligned.apk"
"$build_tools/apksigner" sign --ks "$keystore" --out "$work/$apk_name" "$work/aligned.apk"
"$build_tools/apksigner" verify --print-certs "$work/$apk_name" > "$work/apk-certificates.txt"

python3 - "$root" "$work" "$apk_name" "$version_name" "$version_code" "$expected_cert" "$revision" "$dirty" <<'PY'
import hashlib
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

root, directory, apk_name, version, code, expected, revision, dirty = sys.argv[1:]
root = Path(root)
folder = Path(directory)
apk = folder / apk_name
certificate, = re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]{64})", (folder / "apk-certificates.txt").read_text())
certificate = certificate.lower()
if expected and certificate != expected.replace(":", "").lower():
    raise SystemExit("APK signer does not match the expected release fingerprint.")

with apk.open("rb") as source:
    digest = hashlib.sha256()
    for chunk in iter(lambda: source.read(1024 * 1024), b""):
        digest.update(chunk)
sha256 = digest.hexdigest()
manifest = {
    "versionName": version,
    "versionCode": int(code),
    "packageName": "com.andmx",
    "apk": apk_name,
    "sha256": sha256,
    "certificateSha256": certificate,
    "sourceCommit": revision,
    "workingTreeDirty": dirty == "true",
}
(folder / "release-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
(folder / "SHA256SUMS").write_text(f"{sha256}  {apk_name}\n")
with ZipFile(folder / "NOTICES.zip", "w") as notices:
    for path in [root / "LICENSE", root / "NOTICE", root / "THIRD_PARTY.md", *sorted((root / "licenses").glob("*"))]:
        if path.is_file():
            notices.write(path, path.relative_to(root))
    notices.write(root / "app/src/main/cpp/whisper.cpp/LICENSE", "licenses/whisper.cpp-MIT.txt")
    notices.write(root / "linux-runtime/LICENSE", "licenses/Android-Linux-Runtime-Apache-2.0.txt")
PY

if [[ -n "${ANDMX_BASE_APK:-}" ]]; then
    "$build_tools/apksigner" verify --print-certs "$ANDMX_BASE_APK" > "$work/base-certificates.txt"
    grep 'certificate SHA-256 digest:' "$work/apk-certificates.txt" > "$work/target-signers"
    grep 'certificate SHA-256 digest:' "$work/base-certificates.txt" > "$work/base-signers"
    cmp "$work/base-signers" "$work/target-signers"
    delta="andmx.$version_name.amx"
    python3 "$root/tools/apk_delta.py" "$ANDMX_BASE_APK" "$work/$apk_name" "$work/$delta" --manifest "$work/release-manifest.json"
fi
python3 "$root/tools/verify_release.py" --apk "$work/$apk_name" --build-tools "$build_tools" --signed --certificate "$expected_cert"
if [[ -n "${delta:-}" && -f "$work/$delta" ]]; then mv "$work/$delta" "$output/$delta"; fi

cp "$root/CHANGELOG.md" "$work/CHANGELOG.md"
cp "$root/THIRD_PARTY.md" "$work/THIRD_PARTY.md"
for file in "$apk_name" release-manifest.json SHA256SUMS apk-certificates.txt CHANGELOG.md THIRD_PARTY.md NOTICES.zip; do
    mv "$work/$file" "$output/$file"
done
printf 'Verified release candidate: %s\n' "$output/$apk_name"
