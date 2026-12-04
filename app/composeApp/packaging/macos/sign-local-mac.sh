#!/bin/sh
# Bind each development build to the same certificate and bundle identifier.
# Preserve jpackage's hardened runtime and JVM entitlements on the launcher.
set -eu
fingerprint=$1
bundle=$2
case "$fingerprint" in
    *[!a-fA-F0-9]*|'') echo "Invalid IEY signing fingerprint" >&2; exit 1 ;;
esac
test "${#fingerprint}" -eq 40
test "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$bundle/Contents/Info.plist")" = studio.iey.music
requirement="identifier \"studio.iey.music\" and certificate leaf = H\"$fingerprint\""
/usr/bin/codesign --force --sign "$fingerprint" --timestamp=none \
    --preserve-metadata=identifier,entitlements,flags,runtime \
    --requirements "=designated => $requirement" "$bundle"
/usr/bin/codesign --verify --deep --strict -R "=$requirement" "$bundle"
