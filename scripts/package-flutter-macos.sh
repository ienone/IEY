#!/bin/sh
# Called from package-trial.sh. The parent owns the staging directory and mount.
set -eu
version=$1
stage=$2
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root/flutter"
config="$stage/version.xcconfig"
printf 'ieyDevelopmentVersion = %s\n' "$version" > "$config"
flutter pub get --enforce-lockfile
XCODE_XCCONFIG_FILE="$config" flutter build macos --no-pub --release \
    --build-name="${version%%-*}" --build-number="$IEY_INSTALLER_BUILD"
name='IEY.app'
source="$root/flutter/build/macos/Build/Products/Release/$name"
check_bundle() {
    info="$1/Contents/Info.plist"
    test "$(plutil -extract IEYProductVersion raw "$info")" = "$version"
    test "$(plutil -extract CFBundleIdentifier raw "$info")" = studio.iey.music
    test "$(plutil -extract CFBundleShortVersionString raw "$info")" = "${version%%-*}"
    test "$(plutil -extract CFBundleVersion raw "$info")" = "$IEY_INSTALLER_BUILD"
    test "$(lipo -archs "$1/Contents/MacOS/IEY")" = arm64
    lib=$(find "$1/Contents/Frameworks" -type f -name '*iey_flutter*' -print -quit)
    test -n "$lib" && test "$(lipo -archs "$lib")" = arm64 || exit 1
    minimum=$(plutil -extract LSMinimumSystemVersion raw "$info")
    test "$(otool -l "$lib" | awk '$1 == "minos" { print $2; exit }')" = "$minimum"
    codesign --verify --deep --strict "$1"
}
check_bundle "$source"
mkdir "$stage/image" "$stage/mounted"
ditto "$source" "$stage/image/$name"
ln -s /Applications "$stage/image/Applications"
dmg="$stage/IEY-$version-macOS-arm64.dmg"
hdiutil create -quiet -format UDZO -volname 'IEY' -srcfolder "$stage/image" "$dmg"
hdiutil attach -quiet -readonly -nobrowse -mountpoint "$stage/mounted" "$dmg"
check_bundle "$stage/mounted/$name"
hdiutil detach -quiet "$stage/mounted"
