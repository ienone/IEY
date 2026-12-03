"""Run the macOS Metal probe without creating a window or touching the user's library."""
import argparse
from pathlib import Path
import subprocess
import sys

here = Path(__file__).resolve().parent
parser = argparse.ArgumentParser()
parser.add_argument("output", type=Path)
parser.add_argument("--checkout", type=Path, default=here.parents[1])
parser.add_argument("--runs", type=int, default=3)
parser.add_argument("--pixels", nargs=2, type=int, default=(2200, 1480), metavar=("WIDTH", "HEIGHT"))
parser.add_argument("--cycles", type=int, default=3)
parser.add_argument("--sample-memory", action="store_true", help="Record macOS footprint between cycles")
args = parser.parse_args()
if sys.platform != "darwin" or min(args.runs, args.cycles, *args.pixels) < 1:
    parser.error("Requires macOS Metal and positive dimensions and counts")
out = args.output.resolve()
home = out / "home"
home.mkdir(parents=True, exist_ok=True)
subprocess.run([
    "./gradlew", "-q", "-I", str(here / "probe.gradle"), f"-Diey.probe={here}",
    f"-Diey.output={out}", ":composeApp:prepareFrameProbe",
], cwd=args.checkout / "app", check=True)
for _ in range(args.runs):
    index = 0
    while (out / f"gpu{index}.log").exists():
        index += 1
    csv = out / f"gpu{index}.csv"
    with csv.with_suffix(".log").open("x") as log:
        subprocess.run([
            "/usr/bin/time", "-l", "java", *(out / "options").read_text().splitlines(),
            "-Djava.awt.headless=true", "-Dapple.awt.UIElement=true", f"-Duser.home={home}",
            f"-Diey.width={args.pixels[0]}", f"-Diey.height={args.pixels[1]}",
            f"-Diey.cycles={args.cycles}", f"-Diey.sampleMemory={str(args.sample_memory).lower()}",
            f"-Xlog:gc:file={csv.with_suffix('.gc')}",
            "-cp", (out / "classpath").read_text(), "studio.iey.LiveFrameProbeKt", str(csv),
        ], stdout=log, stderr=subprocess.STDOUT, check=True)
subprocess.run([sys.executable, str(here / "report.py"), str(out)], check=True)
