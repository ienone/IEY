"""Measure process-cold starts on a disposable, offline, no-window Android emulator."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser()
parser.add_argument("serial", help="Disposable emulator serial, e.g. emulator-5584")
parser.add_argument("apks", nargs="+", type=Path)
parser.add_argument("--full-capture", action="store_true", help="Transfer full frames for comparison with older runs")
args = parser.parse_args()
adb = ["adb", "-s", args.serial]
name = "studio.iey"


def run(*cmd):
    return subprocess.check_output([*adb, *cmd], text=True, timeout=100)


def launch():
    return run("shell", "am", "start", "-W", "-n", name + "/.MainActivity")


def reported_draw(first_ms):
    # Match the current launch. Older builds only emit Displayed.
    component = re.escape(name + "/.MainActivity")
    events = run("logcat", "-d", "-s", "ActivityTaskManager:I")
    current = False
    drawn = "-"
    for kind, seconds, millis in re.findall(
        rf"(Displayed|Fully drawn) {component}(?: for user \d+)?: \+(?:(\d+)s)?(\d+)ms", events
    ):
        duration = int(seconds or 0) * 1000 + int(millis)
        if kind == "Displayed":
            current = duration == first_ms
            drawn = "-"
        elif current:
            drawn = duration
    return drawn


def search_sampler(bounds):
    # Calibrate once on the settled screen, outside the timed launch.
    def capture(command):
        return subprocess.check_output([*adb, "exec-out", command], timeout=8)

    raw = capture("screencap")
    w, h, fmt = struct.unpack_from("<III", raw)
    header = len(raw) - w * h * 4
    left, top, right, bottom = bounds
    if not (12 <= header <= 32 and fmt in (1, 2) and 0 <= left < right <= w and 0 <= top < bottom <= h):
        raise ValueError((w, h, fmt, header, bounds))
    end = header + bottom * w * 4
    size = (bottom - top) * w * 4
    indices = [4 * (w*y + x) + 1 for y in range(2, bottom-top-1, 3) for x in range(left+2, right-1, 3)]

    def sample():
        if args.full_capture:
            strip = capture("screencap")[end-size:end]
        else:
            # Keep the same pixels and threshold, without copying the whole display over ADB.
            strip = capture(f"screencap | head -c {end} | tail -c {size}")
        if len(strip) != size:
            raise ValueError("Incomplete search strip")
        return bytes(strip[i] for i in indices)

    return bytes(raw[end-size+i] for i in indices), sample


if not args.serial.startswith("emulator-") or run("shell", "getprop", "ro.kernel.qemu").strip() != "1":
    parser.error("Use a disposable emulator only")

for apk in args.apks:
    run("install", "-r", str(apk))
    run("shell", "cmd", "package", "compile", "-m", "speed", "-f", name)
    run("shell", "am", "force-stop", name)
    launch()
    time.sleep(3)
    xml = "/data/local/tmp/iey-screen.xml"
    # A fresh emulator can still be finishing boot during the untimed warm-up.
    deadline = time.monotonic() + 30
    while True:
        run("shell", "uiautomator", "dump", xml)
        tree = ET.fromstring(run("shell", "cat", xml))
        title = next((n for n in tree.iter("node") if n.get("text") == "搜索音乐"), None)
        if title is not None:
            break
        if time.monotonic() >= deadline:
            packages = {n.get("package") for n in tree.iter("node")}
            raise RuntimeError(f"{apk.name}: search label missing during warm-up, visible packages {packages}")
        time.sleep(.5)
    bounds = list(map(int, re.findall(r"\d+", title.get("bounds"))))
    reference, sample = search_sampler(bounds)
    if max(reference) - min(reference) <= 60:
        raise ValueError("Search label is not visible")
    for _ in range(4):
        run("shell", "am", "force-stop", name)
        time.sleep(.3)
        start = time.monotonic()
        with ThreadPoolExecutor(1) as pool:
            result = pool.submit(launch)
            while True:
                frame = sample()
                distance = sum(abs(x-y) for x, y in zip(frame, reference)) / len(frame)
                visible = round((time.monotonic() - start) * 1000)
                if distance < 2.0:
                    break
                if visible > 12000:
                    raise RuntimeError((apk, visible, distance))
            ms = int(re.search(r"TotalTime:\s*(\d+)", result.result())[1])
        time.sleep(2)
        mem = run("shell", "dumpsys", "meminfo", name)
        pss = re.search(r"TOTAL PSS:\s*([\d,]+)", mem)[1]
        print(apk.stem, "cold_ms", ms, "home_visible_ms", visible, "pss_kib", pss,
              "reported_draw_ms", reported_draw(ms), flush=True)
