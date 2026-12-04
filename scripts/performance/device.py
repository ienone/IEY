"""Measure IEY's real window. Requires an unlocked test phone on the guest home screen."""
import argparse
import csv
from concurrent.futures import ThreadPoolExecutor
import io
import math
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser()
parser.add_argument("serial")
parser.add_argument("output", type=Path)
parser.add_argument("--startup-only", action="store_true")
parser.add_argument("--queue-panel", action="store_true", help="Start on the paused player with the queue button visible")
parser.add_argument("--trace", action="store_true", help="Capture a SurfaceFlinger FrameTimeline for each action")
parser.add_argument("--screenshots", action="store_true", help="Save local screenshots for visual verification")
parser.add_argument("--search", type=int, nargs=5, metavar=("WIDTH", "X", "Y", "W", "H"), help="Screen width and search label rectangle in physical pixels for RGBA screenshot timing")
parser.add_argument("--points", help="Verified discovery, home, dock and collapse coordinates x,y separated by spaces")
parser.add_argument("--runs", type=int, default=3)
args = parser.parse_args()
if args.queue_panel and (args.points or args.search or args.startup_only):
    parser.error("--queue-panel uses the current player and accessibility labels")
if args.runs < 1:
    parser.error("--runs must be positive")
if args.points and not re.fullmatch(r"\d+,\d+(?: +\d+,\d+){3}", args.points):
    parser.error("--points expects four x,y pairs")
if args.search:
    width, x, y, w, h = args.search
    if min(width, w, h) <= 0 or min(x, y) < 0 or x + w > width:
        parser.error("Invalid search rectangle")
args.output.mkdir(parents=True, exist_ok=True)
package = "studio.iey"


def shell(*args_):
    return subprocess.check_output(["adb", "-s", args.serial, "shell", *args_], text=True, timeout=45)


def focused():
    return any("mCurrentFocus=" in line and "studio.iey/" in line
               for line in shell("dumpsys window").splitlines())


def screen():
    if "dumped to" not in shell("uiautomator dump /data/local/tmp/iey-journey.xml"):
        raise RuntimeError("No fresh accessibility tree. Supply verified --points instead.")
    root = ET.fromstring(shell("cat /data/local/tmp/iey-journey.xml"))
    return [n for n in root.iter("node") if n.get("package") == package]


def bounds(node):
    return list(map(int, re.findall(r"-?\d+", node.get("bounds"))))


def locate(label):
    nodes = screen()
    if label == "展开播放器":
        # The dock wraps the playback button. Tap the title side, away from transport actions.
        play = next(n for n in nodes if n.get("content-desc") in ("播放", "暂停") and bounds(n)[1] > 0)
        dock = min((n for n in nodes if n.get("clickable") == "true" and play in list(n.iter())[1:]),
                   key=lambda n: bounds(n)[3] - bounds(n)[1])
        x, y, right, bottom = bounds(dock)
        return x + (right - x) // 3, (y + bottom) // 2
    candidates = [n for n in nodes if label in (n.get("text"), n.get("content-desc"))]
    if not candidates:
        raise RuntimeError(f"Missing control: {label}")
    node = candidates[0]
    x, y, right, bottom = bounds(node)
    return (x + right) // 2, (y + bottom) // 2


def frames(raw):
    rows = []
    for block in raw.split("---PROFILEDATA---")[1::2]:
        for r in csv.DictReader(io.StringIO(block.strip())):
            if r.get("DisplayPresentTime"):
                present = int(r["DisplayPresentTime"])
                if 0 < present < 2**62 and int(r["IntendedVsync"]) <= present:
                    rows.append(r)
    return sorted(rows, key=lambda r: int(r["DisplayPresentTime"]))


def measure(label, path):
    x, y = points[label] if points else locate(label)
    if not focused():
        raise RuntimeError("IEY lost focus")
    trace = "/data/misc/perfetto-traces/iey-journey.pftrace"
    if args.trace:
        config = 'buffers { size_kb: 8192 } duration_ms: 1800 data_sources { config { name: "android.surfaceflinger.frametimeline" } }'
        shell(f"echo '{config}' | perfetto --background-wait --txt -c - -o {trace}")
    raw = shell(f"dumpsys gfxinfo studio.iey reset >/dev/null && input tap {x} {y} && sleep 0.85 && dumpsys gfxinfo studio.iey framestats")
    path.write_text(raw)
    if args.screenshots and focused():
        path.with_suffix(".png").write_bytes(subprocess.check_output(["adb", "-s", args.serial, "exec-out", "screencap", "-p"]))
    if args.trace:
        time.sleep(1.2)
        subprocess.run(["adb", "-s", args.serial, "pull", trace, str(path.with_suffix(".pftrace"))], check=True)
    if args.queue_panel:
        # Emulators can report zero DisplayPresentTime. Keep these UI timings separate.
        rows = [r for block in raw.split("---PROFILEDATA---")[1::2]
                for r in csv.DictReader(io.StringIO(block.strip())) if r.get("Flags") == "0"]
        ui = sorted((int(r["SyncQueued"]) - int(r["FrameStartTime"])) / 1e6 for r in rows
                    if 0 < int(r["FrameStartTime"]) <= int(r["SyncQueued"]) < 2**62)
        if len(ui) < 3:
            raise RuntimeError(f"Missing UI timestamps for {label}")
        print(path.stem, len(ui), "ui_ms_p50_p95_max",
              *(round(ui[math.ceil(len(ui)*p)-1], 3) for p in (.5, .95, 1)), flush=True)
        return
    rows = frames(raw)
    present = sorted(set(int(r["DisplayPresentTime"]) for r in rows))
    gaps = sorted((b-a)/1e6 for a, b in zip(present, present[1:]))
    if len(gaps) < 2:
        raise RuntimeError(f"Missing presentation timestamps for {label}")
    print(path.stem, len(gaps), "interval_ms_p50_p95_max",
          *(round(gaps[math.ceil(len(gaps)*p)-1], 2) for p in (.5, .95, 1)), flush=True)


def pixels():
    width, x, y, w, h = args.search
    stride = width * 4
    # Transfer only the specified rows. Android 16+ raw screencap has a 16-byte header.
    cmd = f"screencap | head -c {16+(y+h)*stride} | tail -c {h*stride}"
    raw = subprocess.check_output(["adb", "-s", args.serial, "exec-out", cmd], timeout=10)
    if len(raw) != h * stride:
        raise ValueError("Check screenshot dimensions")
    return bytes(raw[i*stride+4*j+1] for i in range(h) for j in range(x, x+w, 2))


def ink(values):
    # Xiaomi shifts the whole window a few pixels during launch. Match the glyph
    # shape across small translations so the window settling does not count as startup.
    low, high = min(values), max(values)
    if high - low < 60:
        return 0
    mid = (low + high) / 2
    light = sum(values) / len(values) < mid
    return int("".join("1" if (v > mid) == light else "0" for v in values), 2)


def matches(sample, target):
    if not sample or not target:
        return False
    stride = (args.search[3] + 1) // 2
    threshold = .78 * (bin(sample).count("1") + bin(target).count("1")) / 2
    for dy in range(-12, 13):
        for dx in range(-3, 4):
            shift = dy * stride + dx
            moved = sample << shift if shift >= 0 else sample >> -shift
            if bin(moved & target).count("1") >= threshold:
                return True
    return False


reference = None
if args.search:
    shell("am start -W -n studio.iey/.MainActivity")
    time.sleep(3)
    reference = pixels()
    if max(reference) - min(reference) < 60:
        raise ValueError("Search label is missing")


points = dict(zip(["发现", "首页", "展开播放器", "收起舞台"],
                  [tuple(map(int, pair.split(","))) for pair in args.points.split()])) if args.points else {}
for i in range(args.runs):
    if args.queue_panel:
        measure("待播队列", args.output / f"{i}-open.txt")
        measure("关闭队列", args.output / f"{i}-close.txt")
        locate("待播队列")
        continue
    shell("am force-stop studio.iey")
    with ThreadPoolExecutor(1) as pool:
        begin = time.monotonic()
        result = pool.submit(shell, "am start -W -n studio.iey/.MainActivity")
        if reference:
            target = ink(reference)
            while True:
                sample = pixels()
                elapsed = round((time.monotonic() - begin) * 1000)
                if matches(ink(sample), target):
                    (args.output / f"{i}-search.txt").write_text(str(elapsed))
                    print(i, "search_ms", elapsed, flush=True)
                    break
                if elapsed > 10000:
                    raise RuntimeError("Search label did not appear")
        start = result.result()
    (args.output / f"{i}-start.txt").write_text(start)
    print(i, re.search(r"TotalTime: (\d+)", start)[1], flush=True)
    time.sleep(3)
    if args.startup_only:
        continue
    for phase, label in [("discover", "发现"), ("home", "首页"), ("expand", "展开播放器"), ("collapse", "收起舞台")]:
        measure(label, args.output / f"{i}-{phase}.txt")
