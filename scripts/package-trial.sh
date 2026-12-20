#!/bin/sh
# Build for the current desktop. On macOS include Android by default.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
dest="$root/dist"
target=
show=false
channel=
for arg in "$@"; do
    case "$arg" in
        --android|--macos|--linux|--windows)
            test -z "$target" || { echo "Choose one platform." >&2; exit 2; }
            target=${arg#--} ;;
        --version-only) show=true ;;
        alpha|beta|rc) channel=$arg ;;
        *) echo "Usage: $0 [--android|--macos|--linux|--windows] [--version-only] [alpha|beta|rc]" >&2; exit 2 ;;
    esac
done
case "$(uname -s)" in
    Darwin) host=macos; target=${target:-both} ;;
    Linux) host=linux; target=${target:-linux} ;;
    MINGW*|MSYS*) host=windows; target=${target:-windows} ;;
    *) echo 'Unsupported host' >&2; exit 2 ;;
esac

default=$(sed -n 's/^ieyDevelopmentVersion=//p' version.properties)
prefix=${default%.*}
if [ -n "$channel" ]; then prefix="${default%%-*}-$channel"; fi
if [ -n "${IEY_BUILD_NUMBER:-}" ]; then
    # A single CI run supplies the same product and installer versions to all jobs.
    case "$IEY_BUILD_NUMBER" in
        0*|*[!0-9]*) echo "Invalid IEY_BUILD_NUMBER" >&2; exit 2 ;;
    esac
    version="$prefix.$IEY_BUILD_NUMBER"
    IEY_INSTALLER_BUILD=$((IEY_BUILD_NUMBER + 1))
    if [ -n "${IEY_RELEASE_TAG:-}" ]; then
        test -z "$channel" || { echo 'Stable tags cannot specify a trial channel' >&2; exit 2; }
        version=${IEY_RELEASE_TAG#v}
        test "v$version" = "$IEY_RELEASE_TAG" || { echo 'Expected a v-prefixed tag' >&2; exit 2; }
        printf '%s\n' "$version" | grep -Eq '^(0|[1-9][0-9]*)(\.(0|[1-9][0-9]*)){2}$' || {
            echo 'Use a stable release tag such as v0.1.0' >&2; exit 2
        }
    fi
else
    test -z "${IEY_RELEASE_TAG:-}" || { echo 'IEY_RELEASE_TAG requires IEY_BUILD_NUMBER' >&2; exit 2; }
    next=1
    if [ "$prefix" = "${default%.*}" ]; then next=${default##*.}; fi
    for file in "$dest/IEY-$prefix."*-*-*; do
        [ -f "$file" ] || continue
        n=${file#"$dest/IEY-$prefix."}
        n=${n%%-*}
        case "$n" in ''|*[!0-9]*) continue ;; esac
        if [ "$n" -ge "$next" ]; then next=$((n + 1)); fi
    done
    version="$prefix.$next"
    IEY_INSTALLER_BUILD=$next
fi
export IEY_INSTALLER_BUILD
echo "$version"
if "$show"; then exit 0; fi

case "$target" in
    android) ;;
    both|macos)
        test "$(uname -sm)" = "Darwin arm64" || { echo 'Build macOS on Apple Silicon.' >&2; exit 1; } ;;
    windows|linux)
        test "$target" = "$host" || { echo "Build $target on a $target host" >&2; exit 1; }
        if [ "$target" = windows ]; then
            exec pwsh.exe -NoProfile -NonInteractive -File scripts/package-flutter-windows.ps1 "$version"
        fi
        exec "$root/scripts/package-flutter-linux.sh" "$version" "$dest" ;;
esac

android_output="$root/android/app/build"
if [ "$target" != macos ]; then
    store="$HOME/.android/keystores/iey-release.p12"
    test -f "$store" || { echo "Missing $store" >&2; exit 1; }
    code=$(( $(date +%s) / 60 ))
    (cd "$root/android" && ./gradlew "-PieyVersion=$version" -PieyAndroidAbis=arm64-v8a \
        "-PieyAndroidVersionCode=$code" :app:assembleRelease)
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
    "$root/scripts/package-flutter-macos.sh" "$version" "$stage"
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
