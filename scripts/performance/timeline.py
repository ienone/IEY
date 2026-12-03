"""Summarize IEY SurfaceFlinger FrameTimeline traces using the official trace_processor."""
import argparse
import csv
import io
from pathlib import Path
import subprocess
import sys

parser = argparse.ArgumentParser()
parser.add_argument("processor", type=Path)
parser.add_argument("directories", nargs="+", type=Path)
args = parser.parse_args()
query = """
SELECT present_type, jank_type, count(*) AS frames
FROM actual_frame_timeline_slice
WHERE layer_name GLOB '*studio.iey/studio.iey.MainActivity*' AND dur > 0
GROUP BY present_type, jank_type
"""
writer = csv.writer(sys.stdout, lineterminator="\n")
writer.writerow(["version", "run", "phase", "present_type", "jank_type", "frames"])
for directory in args.directories:
    for path in sorted(directory.glob("*.pftrace")):
        raw = subprocess.check_output([str(args.processor.resolve()), "query", "--no-agent", str(path), query], text=True)
        rows = list(csv.DictReader(io.StringIO(raw)))
        if not rows:
            raise ValueError(f"No IEY window frames in {path}")
        for row in rows:
            writer.writerow([directory.name, *path.stem.split("-", 1), row["present_type"], row["jank_type"], row["frames"]])
