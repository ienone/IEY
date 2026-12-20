#!/bin/sh
# Run in Git Bash with Visual Studio C++, CMake and WiX 3 installed.
set -eu
export IEY_PRODUCT_VERSION="$1"
dest=$2
cd "$(dirname "$0")/../flutter"
flutter build windows --release --build-name="${1%%-*}" --build-number="$IEY_INSTALLER_BUILD" \
    --dart-define="IEY_PRODUCT_VERSION=$1"
bundle=build/windows/x64/runner/Release
for file in IEY.exe iey_flutter.dll flutter_windows.dll file_selector_windows_plugin.dll \
            msvcp140.dll vcruntime140.dll vcruntime140_1.dll data/app.so data/icudtl.dat; do
    test -s "$bundle/$file" || { echo "Missing $file" >&2; exit 1; }
done
# shellcheck disable=SC2016 # PowerShell expands these variables.
powershell.exe -NoProfile -Command '
    $exe = Get-Item build/windows/x64/runner/Release/IEY.exe
    if ($exe.VersionInfo.ProductVersion -ne $env:IEY_PRODUCT_VERSION) { exit 1 }
'
mkdir -p "$dest"
stage=$(mktemp -d "$dest/.trial.XXXXXX")
trap 'rm -r "$stage"' EXIT
trap 'exit 1' INT TERM
cpack --config windows/Installer.cmake -B "$stage" -G WIX
file="$stage/IEY-$1-Windows-x64.msi"
test -s "$file"
mv "$file" "$dest/"
echo "$dest/${file##*/}"
