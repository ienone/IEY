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
parser.add_argument("--full-flow", action="store_true", help="Use animated backgrounds throughout the workspace in Metal runs")
scenario = parser.add_mutually_exclusive_group()
scenario.add_argument("--artwork", action="store_true", help="Measure JPEG decoding and memory reuse across CDN mirrors")
scenario.add_argument("--search", action="store_true", help="Measure first layout of populated search results")
scenario.add_argument("--lyrics", action="store_true", help="Follow timed lyrics for two lines per cycle")
scenario.add_argument("--library", type=int, metavar="TRACKS", help="Measure lookup, queue operations, persistence and sorting")
scenario.add_argument("--selection", action="store_true", help="Measure choosing rows near the end of an installed playlist")
scenario.add_argument("--artist", action="store_true", help="Switch between populated artist songs and albums")
scenario.add_argument("--queue", type=int, default=0, metavar="TRACKS", help="Reorder a visible queue with at least four songs")
scenario.add_argument("--new-songs", type=int, default=0, help="Open a recommendation list of this size instead of the interaction loop")
parser.add_argument("--drag", action="store_true", help="Drag the first queue handle down and back using touch input")
parser.add_argument("--sample-memory", action="store_true", help="Record macOS footprint between cycles")
parser.add_argument("--cycle-panel", action="store_true", help="Measure repeated queue dismissal and reopening before reordering")
parser.add_argument("--replay-region", choices=("full", "panel", "left"), default="full",
                    help="Diagnostic only. Clip Metal replay during queue movement")
args = parser.parse_args()
if (args.drag or args.cycle_panel or args.replay_region != "full") and not args.queue:
    parser.error("Queue options require --queue")
if args.queue and args.queue < 4:
    parser.error("--queue requires at least four songs")
if sys.platform != "darwin" or args.new_songs < 0 or min(args.runs, args.cycles, *args.pixels) < 1:
    parser.error("Requires macOS Metal and positive dimensions and counts")
out = args.output.resolve()
home = out / "home"
home.mkdir(parents=True, exist_ok=True)
subprocess.run([
    "./gradlew", "-q", "-I", str(here / "probe.gradle"), f"-Diey.probe={here}",
    f"-Diey.output={out}", ":composeApp:prepareFrameProbe",
], cwd=args.checkout / "app", check=True)
jvm = ["java", *(out / "options").read_text().splitlines(),
       "-Djava.awt.headless=true", "-Dapple.awt.UIElement=true", f"-Duser.home={home}"]
classpath = ["-cp", (out / "classpath").read_text()]
if args.search or args.artwork or args.artist or args.selection:
    probe = next(name.title() + "ProbeKt" for name in ("search", "artwork", "artist", "selection") if getattr(args, name))
    for _ in range(args.runs):
        subprocess.run([*jvm, *classpath, f"studio.iey.{probe}"], check=True)
    sys.exit(0)
if args.library is not None:
    if args.library < 2:
        parser.error("--library requires at least two tracks")
    for _ in range(args.runs):
        subprocess.run([*jvm, *classpath, "studio.iey.LibraryProbeKt", str(args.library)], check=True)
    sys.exit(0)

for _ in range(args.runs):
    index = 0
    while (out / f"gpu{index}.log").exists():
        index += 1
    csv = out / f"gpu{index}.csv"
    with csv.with_suffix(".log").open("x") as log:
        subprocess.run([
            "/usr/bin/time", "-l", *jvm,
            f"-Diey.width={args.pixels[0]}", f"-Diey.height={args.pixels[1]}",
            f"-Diey.fullFlow={str(args.full_flow).lower()}",
            f"-Diey.followLyrics={str(args.lyrics).lower()}",
            f"-Diey.cyclePanel={str(args.cycle_panel).lower()}", f"-Diey.replayRegion={args.replay_region}",
            f"-Diey.dragQueue={str(args.drag).lower()}",
            f"-Diey.queueSize={args.queue}", f"-Diey.cycles={args.cycles}", f"-Diey.newSongs={args.new_songs}", f"-Diey.sampleMemory={str(args.sample_memory).lower()}",
            f"-Xlog:gc:file={csv.with_suffix('.gc')}",
            *classpath, "studio.iey.LiveFrameProbeKt", str(csv),
        ], stdout=log, stderr=subprocess.STDOUT, check=True)
subprocess.run([sys.executable, str(here / "report.py"), str(out)], check=True)
