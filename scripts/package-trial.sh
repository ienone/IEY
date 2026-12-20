#!/bin/sh
# Builds Flutter on the current desktop OS. On macOS include Android by default.
# Use --version-only to inspect the next local version without building.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
dest="$root/dist"
target=both
flutter_macos=true
show=false
channel=
for arg in "$@"; do
    case "$arg" in
        --android|--macos|--linux|--windows)
            test "$target" = both || { echo "Choose one platform or omit both flags." >&2; exit 2; }
            target=${arg#--} ;;
        --flutter) flutter_macos=true ;;
        --cmp) flutter_macos=false ;;
        --version-only) show=true ;;
        alpha|beta|rc) channel=$arg ;;
        *) echo "Usage: $0 [--android|--macos|--linux|--windows] [--flutter|--cmp] [--version-only] [alpha|beta|rc]" >&2; exit 2 ;;
    esac
done
case "$(uname -s)" in
    Darwin) host=macos ;;
    Linux) host=linux ;;
    MINGW*|MSYS*) host=windows ;;
    *) host=unknown ;;
esac
if [ "$target" = both ] && [ "$host" != macos ]; then target=$host; fi
case "$target" in
    android|macos|both) ;;
    windows|linux) "$flutter_macos" || { echo "Use Flutter on $target" >&2; exit 2; } ;;
    *) echo 'Unsupported host' >&2; exit 2 ;;
esac
default=$(sed -n 's/^ieyDevelopmentVersion=//p' version.properties)
prefix=${default%.*}
if [ -n "$channel" ]; then prefix="${default%%-*}-$channel"; fi
next=1
if [ "$prefix" = "${default%.*}" ]; then next=${default##*.}; fi
for file in "$dest/IEY-$prefix."*-*-*; do
    [ -f "$file" ] || continue
    n=${file#"$dest/IEY-$prefix."}
    n=${n%%-*}
    case "$n" in ''|*[!0-9]*) continue ;; esac
    if [ "$n" -ge "$next" ]; then next=$((n + 1)); fi
done
# release.yml passes the same run number to Android's shared/version.gradle.kts.
if [ -n "${IEY_BUILD_NUMBER:-}" ]; then
    case "$IEY_BUILD_NUMBER" in
        0*|*[!0-9]*) echo "Invalid IEY_BUILD_NUMBER" >&2; exit 2 ;;
    esac
    next=$IEY_BUILD_NUMBER
fi
version="$prefix.$next"
echo "$version"
if "$show"; then exit 0; fi

if [ "$target" = linux ] || [ "$target" = windows ]; then
    test "$target" = "$host" || { echo "Build $target on a $target host" >&2; exit 1; }
    exec "$root/scripts/package-flutter-$target.sh" "$version" "$dest"
fi

output="$root/app/composeApp/build"
android_output="$root/android/app/build"
if [ "$target" != macos ]; then
    store="$HOME/.android/keystores/iey-release.p12"
    test -f "$store" || { echo "Missing $store" >&2; exit 1; }
    code=$(( $(date +%s) / 60 ))
    (cd "$root/android" && ./gradlew "-PieyVersion=$version" -PieyAndroidAbis=arm64-v8a \
        "-PieyAndroidVersionCode=$code" :app:writeInstallerVersions :app:assembleRelease)
    test "$(head -n 1 "$android_output/installer-versions.txt")" = "$version"
fi
if [ "$target" != android ]; then
    test "$(uname -sm)" = "Darwin arm64" || { echo 'Use --android outside Apple Silicon.' >&2; exit 1; }
    if ! "$flutter_macos"; then
        (cd "$root/app" && ./gradlew "-PieyVersion=$version" :composeApp:writeInstallerVersions :composeApp:packageDmg)
        test "$(head -n 1 "$output/installer-versions.txt")" = "$version"
    fi
fi
mkdir -p "$dest"
stage=$(mktemp -d "$dest/.trial.XXXXXX")
mount="$stage/mounted"
cleanup() {
    if mount | grep -F " on $mount " >/dev/null; then hdiutil detach "$mount" -quiet || return; fi
    rm -r "$stage"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
if [ "$target" != android ]; then
    dmg="$stage/IEY-$version-macOS-arm64.dmg"
    if "$flutter_macos"; then
        "$root/scripts/package-flutter-macos.sh" "$version" "$stage"
    else
        native=$(sed -n '2p' "$output/installer-versions.txt")
        cp "$output/compose/binaries/main/dmg/IEY-$native.dmg" "$dmg"
        mkdir "$mount"
        hdiutil attach -quiet -readonly -nobrowse -mountpoint "$mount" "$dmg"
        bundle="$mount/IEY.app"
        codesign --verify --deep --strict "$bundle"
        grep -Fx "java-options=-Diey.version=$version" "$bundle/Contents/app/IEY.cfg"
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
    fi
    if [ "$target" = macos ]; then
        mv "$dmg" "$dest/"
        echo "$dest/${dmg##*/}"
        exit 0
    fi
fi
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
tools="$sdk/build-tools/36.0.0"
apk="$stage/IEY-$version-Android-arm64-release.apk"
# apksigner prompts on the terminal. Never persist the signing passwords.
"$tools/apksigner" sign --ks "$store" --ks-type PKCS12 --ks-key-alias iey \
    --out "$apk" "$android_output/outputs/apk/release/app-release-unsigned.apk"
cert=$("$tools/apksigner" verify --print-certs "$apk")
digest=$(printf '%s\n' "$cert" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
test "$digest" = f65c7b0a9d06c1e1e01caa2d0d8dbfa40aeea86a70426bfaf1fa7413ff3e6c73 || {
    echo "Unexpected IEY signing certificate" >&2; exit 1
}
"$tools/aapt" dump badging "$apk" | grep -F "package: name='studio.iey' versionCode='$code' versionName='$version'"
abis=$(unzip -Z1 "$apk" | awk -F/ '$1 == "lib" { print $2 }' | sort -u)
test "$abis" = arm64-v8a
if [ "$target" = both ]; then mv "$dmg" "$dest/"; fi
mv "$apk" "$dest/"
echo "$dest/${apk##*/}"
