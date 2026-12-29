set -euo pipefail
serial=${1:?Specify the emulator serial}
trace=$(mktemp)
adb -s "$serial" logcat -v threadtime -b main -b system -b crash AndroidRuntime:E ActivityManager:I chromium:W libc:F lmkd:I TestRunner:I '*:S' >"$trace" 2>&1 &
logger=$!
finish() {
    local status=$?
    kill "$logger" 2>/dev/null || true
    wait "$logger" || true
    if (( status != 0 )); then
        tail -n 500 "$trace" >> device.log
    fi
    rm -f "$trace"
}
trap finish EXIT
python3 tools/device_tests.py "$@" | tee device.log
