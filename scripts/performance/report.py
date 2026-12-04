"""Nearest-rank percentiles per process, then medians across fresh processes."""
import csv
import math
from pathlib import Path
import re
from statistics import median
import sys


def metrics(rows):
    times = sorted(float(row["total_ms"]) for row in rows)
    ui = sorted(float(row["ui_ms"]) for row in rows)
    rank = math.ceil(len(times) * .95) - 1
    budgets = (1000/120, 1000/90, 1000/60)
    counts = [sum(t > budget for t in times) for budget in (*budgets, 50)]
    excess = [sum(max(0, t - budget) for t in times) for budget in budgets]
    return [ui[rank], times[rank], times[-1], *counts, *excess]


def medians(runs):
    return " ".join(f"{median(values):.2f}" for values in zip(*runs))


for directory in sys.argv[1:]:
    files = sorted(Path(directory).glob("gpu*.csv"))
    if not files:
        raise ValueError(f"No samples in {directory}")
    runs = [list(csv.DictReader(f.read_text().splitlines())) for f in files]
    logs = [f.with_suffix(".log").read_text() for f in files]
    if any("Exception in thread" in log for log in logs):
        raise ValueError(f"Uncaught exception in {directory}, discard the affected run")
    print(directory, len(files), "processes")
    for field in ("first_ms", "active_cpu_ms", "idle_cpu_ms", "idle_draws", "rss"):
        values = [float(re.search(field + r"=([\d.]+)", log)[1]) for log in logs]
        print(field, round(median(values), 2))
    peak = [int(re.search(r"(\d+)\s+peak memory footprint", log)[1]) for log in logs]
    print("peak MiB", round(median(peak) / 1048576, 2))
    print("phase step frames UI_p95 total_p95 max over120 over90 over60 over50ms excess120_ms excess90_ms excess60_ms")
    catalog = "mounted_titles=" in logs[0]
    if catalog:
        print("mounted_titles", median(int(re.search(r"mounted_titles=(\d+)", log)[1]) for log in logs))
    scenarios = ("startup", "catalog") if catalog else ("startup", "tab", "player", "scroll", "interaction")
    if any(row["phase"] == "lyrics" for row in runs[0]):
        scenarios = ("startup", "expand", "lyrics")
    if "queue_ui_bytes=" in logs[0]:
        regions = {match[1] if (match := re.search(r"replay_clip=(.*)", log)) else "null" for log in logs}
        if len(regions) != 1:
            raise ValueError("Keep clipped diagnostics and full frames in separate directories")
        if regions != {"null"}:
            print("DIAGNOSTIC ONLY: clipped queue replay", next(iter(regions)))
        scenarios = ["startup", "open_queue"]
        if len({("panel_ui_bytes=" in log, any(r["phase"] == "edit" for r in run)) for log, run in zip(logs, runs)}) != 1:
            raise ValueError("Keep panel cycles, touch drags and direct moves in separate directories")
        if "panel_ui_bytes=" in logs[0]:
            scenarios.extend(("dismiss", "reopen"))
            print("panel_ui_bytes", median(int(re.search(r"panel_ui_bytes=(\d+)", log)[1]) for log in logs))
        scenarios.append("queue")
        for key in ("install_bytes", "queue_ui_bytes"):
            print(key, median(int(re.search(key + r"=(\d+)", log)[1]) for log in logs))
    for phase in scenarios:
        phases = ("tab", "player", "scroll") if phase == "interaction" else (phase,)
        groups = {"all": lambda step: True}
        if phase in ("tab", "player"):
            groups.update(first=lambda step: step == 0, rest=lambda step: step != 0)
        if phase == "player":
            groups.update(expand=lambda step: step % 2 == 0, collapse=lambda step: step % 2 == 1)
        for group, include in groups.items():
            samples = [[r for r in run if r["phase"] in phases
                        and (phase != "startup" or int(r["frame"]) > 0)
                        and include(int(r["step"]))]
                       for run in runs]
            assert len({len(rows) for rows in samples}) == 1
            print(phase, group, len(samples[0]), medians(map(metrics, samples)))
            if all("replay_ms" in run[0] for run in samples):
                rank = math.ceil(len(samples[0]) * .95) - 1
                print("  replay_p95 submit_wait_p95", medians(
                    [sorted(float(row[key]) for row in run)[rank] for key in ("replay_ms", "submit_wait_ms")]
                    for run in samples))
