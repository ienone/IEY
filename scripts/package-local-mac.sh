#!/bin/sh
set -eu
bundle=$1
version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$bundle/Contents/Info.plist")
dmg="$2/IEY-$version.dmg"
expected=$(codesign -dr - "$bundle" 2>/dev/null)
case "$expected" in
    'designated => identifier "studio.iey.music" and certificate leaf = '* ) ;;
    *) echo "Missing local signing requirement" >&2; exit 1 ;;
esac

stage=$(mktemp -d "$2/.local-sign.XXXXXX")
mount="$stage/mounted"
mkdir "$mount"
cleanup() {
    if mount | grep -F " on $mount " >/dev/null; then
        hdiutil detach -quiet "$mount" || return
    fi
    rm -rf "$stage"
}
trap cleanup EXIT
trap 'exit 1' INT TERM

hdiutil convert -quiet "$dmg" -format UDRW -o "$stage/edit.dmg"
hdiutil attach -quiet -nobrowse -mountpoint "$mount" "$stage/edit.dmg"
mv "$mount/IEY.app" "$stage/unsigned.app"
ditto "$bundle" "$mount/IEY.app"
codesign --verify --deep --strict "$mount/IEY.app"
test "$(codesign -dr - "$mount/IEY.app" 2>/dev/null)" = "$expected"
hdiutil detach -quiet "$mount"
hdiutil convert -quiet "$stage/edit.dmg" -format UDZO -o "$stage/signed.dmg"
mv -f "$stage/signed.dmg" "$dmg"
