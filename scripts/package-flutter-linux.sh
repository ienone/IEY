#!/bin/sh
set -eu
umask 022
version=$1
dest=$2
cd "$(dirname "$0")/../flutter"
arch=$(dpkg --print-architecture)
case "$arch" in
    amd64) cpu=x64 ;;
    arm64) cpu=arm64 ;;
    *) echo "Unsupported architecture: $arch" >&2; exit 1 ;;
esac
flutter pub get --enforce-lockfile
flutter build linux --no-pub --release --dart-define="IEY_PRODUCT_VERSION=$version"
bundle="build/linux/$cpu/release/bundle"
test -x "$bundle/iey"
for lib in libapp.so libflutter_linux_gtk.so libiey_flutter.so; do
    test -s "$bundle/lib/$lib"
done
test -s "$bundle/data/icudtl.dat"
mkdir -p "$dest"
stage=$(mktemp -d "$dest/.trial.XXXXXX")
trap 'rm -r "$stage"' EXIT
trap 'exit 1' INT TERM
pkg="$stage/pkg"
icons="$pkg/usr/share/icons/hicolor/256x256/apps"
mkdir -p "$pkg/DEBIAN" "$pkg/opt" "$pkg/usr/share/applications" "$icons"
cp -R "$bundle" "$pkg/opt/iey"
chmod -R go-w "$pkg/opt/iey"
install -m 644 linux/iey.png "$icons/studio.iey.music.png"
cat > "$pkg/usr/share/applications/studio.iey.music.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=IEY
Icon=studio.iey.music
Exec=/opt/iey/iey
Categories=AudioVideo;Audio;Player;
Terminal=false
DESKTOP
# Debian sorts '~alpha' before the stable release.
debian=$(printf '%s' "$version" | sed 's/-/~/')
cat > "$pkg/DEBIAN/control" <<CONTROL
Package: iey
Version: $debian
Architecture: $arch
Maintainer: IEY <ienone@users.noreply.github.com>
Depends: libgtk-3-0, libegl1, libgles2, ca-certificates, fonts-noto-cjk, libsecret-1-0, libstdc++6, libasound2 | libasound2t64, xdg-utils
Suggests: gnome-keyring
Description: IEY music player
CONTROL
file="$stage/IEY-$version-Ubuntu-$arch.deb"
dpkg-deb --build --root-owner-group "$pkg" "$file"
test "$(dpkg-deb -f "$file" Package)" = iey
test "$(dpkg-deb -f "$file" Version)" = "$debian"
test "$(dpkg-deb -f "$file" Architecture)" = "$arch"
mv "$file" "$dest/"
echo "$dest/${file##*/}"
