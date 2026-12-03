#!/bin/sh
# Publish complete images only. Gradle's app directory can change during a build.
set -eu
root=$(CDPATH='' cd "$(dirname "$0")/.." && pwd)
test "$(uname -sm)" = "Darwin arm64" || { echo 'Build this trial on Apple Silicon.' >&2; exit 1; }
(
    cd "$root/app"
    ./gradlew -PieyAndroidAbis=arm64-v8a :composeApp:assemblePreview :composeApp:packageDmg
)
output="$root/app/composeApp/build"
dest="$root/dist"
mkdir -p "$dest"
stage=$(mktemp -d "$dest/.trial.XXXXXX")
mount="$stage/mounted"
cleanup() {
    if mount | grep -F " on $mount " >/dev/null; then hdiutil detach "$mount" -quiet; fi
    if [ -d "$stage" ]; then rm -r "$stage"; fi
}
trap cleanup EXIT
trap 'exit 1' INT TERM
dmg="$stage/IEY-1.0.19-macOS-arm64.dmg"
apk="$stage/IEY-1.0.17-Android-arm64.apk"
cp "$output/compose/binaries/main/dmg/IEY-1.0.19.dmg" "$dmg"
cp "$output/outputs/apk/preview/composeApp-preview.apk" "$apk"
mkdir "$mount"
hdiutil attach -quiet -readonly -nobrowse -mountpoint "$mount" "$dmg"
bundle="$mount/IEY.app"
codesign --verify --deep --strict "$bundle"
# The installer must carry the same app identity as the local build, including
# the pinned certificate when local signing is enabled.
expected=$(codesign -dr - "$output/compose/binaries/main/app/IEY.app" 2>/dev/null)
actual=$(codesign -dr - "$bundle" 2>/dev/null)
case "$expected" in
    '# designated => cdhash '*) ;; # Unconfigured builds have per-binary ad hoc hashes.
    'designated => '*) test "$actual" = "$expected" || {
        echo "The DMG changed IEY's signing identity." >&2
        exit 1
    } ;;
    *) echo "Missing IEY signing identity." >&2; exit 1 ;;
esac
for binary in "$bundle/Contents/MacOS/IEY" "$bundle/Contents/app/resources/libiey_ffi.dylib" "$bundle/Contents/runtime/Contents/Home/lib/server/libjvm.dylib"; do
    test "$(lipo -archs "$binary")" = arm64
done
hdiutil detach -quiet "$mount"
abis=$(unzip -Z1 "$apk" | awk -F/ '$1 == "lib" { print $2 }' | sort -u)
test "$abis" = arm64-v8a
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
signer=$(find "$sdk/build-tools" -name apksigner -type f | sort | tail -1)
"$signer" verify "$apk"
mv -f "$dmg" "$dest/"
mv -f "$apk" "$dest/"
