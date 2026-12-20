#!/bin/sh
# Install only in a new Ubuntu container. The build host already has the
# graphics libraries Flutter loads at runtime, which ldd alone cannot check.
set -eu
package="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
test -s "$package"
docker run --rm -i --mount "type=bind,src=$package,dst=/tmp/iey.deb,readonly" \
    ubuntu:24.04 bash -seu <<'CONTAINER'
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y --no-install-recommends /tmp/iey.deb xvfb xauth xdotool dbus-x11 at-spi2-core >/dev/null
dpkg-query -W iey
test -s /etc/ssl/certs/ca-certificates.crt
test -s /usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc
useradd -m ieytest
runuser -u ieytest -- dbus-run-session -- xvfb-run -a -s "-screen 0 1440x960x24" bash -seu <<'GUEST'
cd "$HOME"
export XDG_RUNTIME_DIR="$HOME/runtime"
mkdir -m 700 "$XDG_RUNTIME_DIR"
/opt/iey/iey &
app=$!
trap 'kill "$app" 2>/dev/null || true' EXIT
# The GTK runner shows its window only after Flutter renders a frame.
window=$(timeout 25 xdotool search --sync --onlyvisible --all --pid "$app" --name '^IEY$')
xdotool getwindowgeometry "$window"
timeout 10 xdotool windowsize --sync "$window" 660 480
xdotool getwindowgeometry --shell "$window" | tee geometry
grep -qx WIDTH=660 geometry
grep -qx HEIGHT=480 geometry
kill -0 "$app"
GUEST
CONTAINER
