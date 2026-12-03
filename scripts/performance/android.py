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
args = parser.parse_args()
adb = ["adb", "-s", args.serial]
name = "studio.iey"


def run(*cmd):
    return subprocess.check_output([*adb, *cmd], text=True, timeout=100)


def launch():
    return run("shell", "am", "start", "-W", "-n", name + "/.MainActivity")


def pixels(bounds):
    # Sample the green channel inside the search label, skipping the screencap header.
    raw = subprocess.check_output([*adb, "exec-out", "screencap"], timeout=8)
    w, h, fmt = struct.unpack_from("<III", raw)
    offset = len(raw) - w * h * 4
    if not 12 <= offset <= 32 or fmt not in (1, 2):
        raise ValueError((w, h, fmt, offset))
    left, top, right, bottom = bounds
    return bytes(raw[offset + 4 * (w*y + x) + 1]
                 for y in range(top + 2, bottom - 1, 3)
                 for x in range(left + 2, right - 1, 3))


if not args.serial.startswith("emulator-") or run("shell", "getprop", "ro.kernel.qemu").strip() != "1":
    parser.error("Use a disposable emulator only")

for apk in args.apks:
    run("install", "-r", str(apk))
    run("shell", "cmd", "package", "compile", "-m", "speed", "-f", name)
    run("shell", "am", "force-stop", name)
    launch()
    time.sleep(3)
    xml = "/data/local/tmp/iey-screen.xml"
    run("shell", "uiautomator", "dump", xml)
    tree = ET.fromstring(run("shell", "cat", xml))
    title = next(n for n in tree.iter("node") if n.get("text") == "搜索音乐")
    bounds = list(map(int, re.findall(r"\d+", title.get("bounds"))))
    reference = pixels(bounds)
    if max(reference) - min(reference) <= 60:
        raise ValueError("Search label is not visible")
    for _ in range(4):
        run("shell", "am", "force-stop", name)
        time.sleep(.3)
        start = time.monotonic()
        with ThreadPoolExecutor(1) as pool:
            result = pool.submit(launch)
            while True:
                frame = pixels(bounds)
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
        print(apk.stem, "cold_ms", ms, "home_visible_ms", visible, "pss_kib", pss, flush=True)
