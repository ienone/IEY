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
apt-get install -y --no-install-recommends /tmp/iey.deb xvfb xauth xdotool dbus-x11 at-spi2-core python3-xlib >/dev/null
dpkg-query -W iey
test -s /etc/ssl/certs/ca-certificates.crt
test -s /usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc
useradd -m ieytest
runuser -u ieytest -- dbus-run-session -- xvfb-run -a -s "-screen 0 1440x960x24" python3 - <<'GUEST'
import json, math, os, subprocess, time
from pathlib import Path
from Xlib import X, display, protocol

home = Path.home()
os.chdir(home)
runtime = home / 'runtime'
runtime.mkdir(mode=0o700)
os.environ['XDG_RUNTIME_DIR'] = str(runtime)
audio = home / '.local/share/studio.iey.music/audio.json'

def xdo(*args):
    return subprocess.check_output(['xdotool', *args], text=True, timeout=25).strip()

def volume():
    return json.loads(audio.read_text())['volume']

app = subprocess.Popen(['/opt/iey/iey'])
try:
    # GTK shows the window after Flutter's first frame. Preferences can load
    # later, so wait for the first shortcut to produce an audio settings file.
    handle = xdo('search', '--sync', '--onlyvisible', '--all', '--pid', str(app.pid), '--name', '^IEY$')
    xdo('windowfocus', '--sync', handle)
    for _ in range(20):
        xdo('key', 'ctrl+Down')
        time.sleep(.5)
        if audio.exists():
            break
    before = volume()
    d = display.Display()
    window = d.create_resource_object('window', int(handle))

    def toolbar():
        # Compare the same part of the top bar before and after it reflows.
        return window.get_image(0, 0, 660, 56, X.ZPixmap, 0xffffffff).data

    wide = toolbar()
    xdo('windowsize', '--sync', handle, '660', '480')
    size = window.get_geometry()
    assert (size.width, size.height) == (660, 480), size
    # X11 can acknowledge the new geometry before Flutter has repainted.
    for _ in range(100):
        frame = toolbar()
        if frame != wide and len(set(frame)) > 4:  # Exclude a solid background.
            break
        time.sleep(.05)
    else:
        raise AssertionError('IEY did not render the narrow layout')

    # Xvfb has no window manager. Deliver a normal close request right after
    # the shortcut, before the debounced settings write would normally run.
    xdo('key', 'ctrl+Up')
    window.send_event(protocol.event.ClientMessage(
        window=window, client_type=d.intern_atom('WM_PROTOCOLS'),
        data=(32, [d.intern_atom('WM_DELETE_WINDOW'), X.CurrentTime, 0, 0, 0])))
    d.sync()
    assert app.wait(timeout=15) == 0, app.returncode
    after = volume()
    assert math.isclose(after, before + .05), (before, after)
    print(f'IEY rendered, resized to 660x480 and saved volume {before:.0%} -> {after:.0%} on exit')
finally:
    if app.poll() is None:
        app.kill()
        app.wait()
GUEST
CONTAINER
