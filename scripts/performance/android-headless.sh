#!/bin/bash
# Run against a temporary copy of a dedicated, logged-out Chinese-language AVD.
set -euo pipefail
: "${AVD:?Set AVD to the name of a dedicated test emulator}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
export PATH="$sdk/platform-tools:$sdk/emulator:$PATH"
port="${IEY_EMULATOR_PORT:-5584}"
serial="emulator-$port"
if [[ $# -eq 0 ]]; then
    echo "Pass one or more preview APK paths" >&2
    exit 2
fi
if adb devices | awk 'NR > 1 {print $1}' | grep -Fxq "$serial"; then
    echo "$serial is already running. Choose a free IEY_EMULATOR_PORT." >&2
    exit 1
fi
emulator -avd "$AVD" -port "$port" -read-only -no-snapshot -no-window -no-audio \
    -gpu swiftshader_indirect >&2 &
pid=$!
cleanup() {
    kill "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT TERM
for ((i=0; i<180; i++)); do
    kill -0 "$pid"
    boot=$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null || true)
    if [[ "$boot" == 1 ]]; then
        adb -s "$serial" shell svc wifi disable
        adb -s "$serial" shell svc data disable
        python3 "$(dirname "$0")/android.py" "$serial" "$@"
        exit
    fi
    sleep 1
done
echo "Emulator boot timed out" >&2
exit 1
