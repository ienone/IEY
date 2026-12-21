#!/bin/sh
# Run only against a disposable login collection on a private session bus.
set -eu
cd "$(dirname "$0")"
cargo test --locked --no-run -p iey-flutter --lib
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
trap 'exit 1' INT TERM
export CARGO_HOME="${CARGO_HOME:-$HOME/.cargo}" RUSTUP_HOME="${RUSTUP_HOME:-$HOME/.rustup}"
export HOME="$work" XDG_RUNTIME_DIR="$work" XDG_CONFIG_HOME="$work/config" XDG_DATA_HOME="$work/data"
unset GNOME_KEYRING_CONTROL GNOME_KEYRING_PID DBUS_SESSION_BUS_ADDRESS DISPLAY WAYLAND_DISPLAY

# No service directories, so D-Bus cannot activate the host's installed provider.
cat > "$work/no-services.conf" <<'BUS'
<busconfig>
  <type>session</type>
  <listen>unix:tmpdir=/tmp</listen>
  <auth>EXTERNAL</auth>
  <policy context="default">
    <allow send_destination="*"/>
    <allow receive_sender="*"/>
    <allow own="*"/>
  </policy>
</busconfig>
BUS
set -- cargo test --offline --locked -p iey-flutter --lib isolated_secret_service -- --ignored
IEY_TEST_SECRET_SERVICE=absent "$@"
IEY_TEST_SECRET_SERVICE=absent DBUS_SESSION_BUS_ADDRESS="unix:path=$work/missing" "$@"
IEY_TEST_SECRET_SERVICE=absent dbus-run-session --config-file="$work/no-services.conf" -- "$@"
IEY_TEST_SECRET_SERVICE=unlocked dbus-run-session -- sh -ec '
    printf %s iey-test-login | gnome-keyring-daemon --unlock --components=secrets >/dev/null
    exec "$@"
' sh "$@"
