"""Recalculate whole-server tick statistics for the stand-alone Nearest crossover."""
import csv
import json
from math import ceil
from pathlib import Path
from statistics import fmean


def stats(rows):
    times = sorted(int(row["ns"]) / 1e6 for row in rows)
    cpu = [int(row["cpu"]) / 1e6 for row in rows]
    if min(times) <= 0 or min(cpu) <= 0:
        raise ValueError("Missing clock")
    return dict(n=len(rows), mspt=fmean(times), mainCpuMs=fmean(cpu),
                p99=times[ceil(.99 * len(times)) - 1], above50=sum(x > 50 for x in times), worst=max(times))


def crossover(rows, skip):
    arms = {"off": [], "on": []}
    pairs = []
    for i in range(16):
        pair = {}
        for j in (0, 1):
            pos = 96 + (2 * i + j) * 44
            block = rows[pos + skip:pos + 44]
            mode = "on" if i % 2 != j else "off"
            if not all(row["mode"] == mode for row in block):
                raise ValueError("Unexpected order")
            arms[mode].extend(block)
            pair[mode] = stats(block)
        pairs.append(pair)
    control, candidate = map(stats, arms.values())
    results = dict(control=control, nearest=candidate)
    for metric in ("mspt", "mainCpuMs", "p99"):
        results[metric] = {
            "reductionPct": 100 * (1 - candidate[metric] / control[metric]),
            "wins": sum(p["on"][metric] < p["off"][metric] for p in pairs),
            "byOrderPct": [100 * (1 - fmean(p["on"][metric] for p in pairs[k::2]) /
                                      fmean(p["off"][metric] for p in pairs[k::2])) for k in (0, 1)]
        }
    return results


def measure(path):
    with path.open(encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    if list(map(lambda r: int(r["step"]), rows)) != list(range(1520)):
        raise ValueError("Incomplete series")
    return dict(allTicks=stats(rows), paired=crossover(rows, 0), omitFourAfterCommand=crossover(rows, 4))


if __name__ == "__main__":
    print(json.dumps(measure(Path(__file__).with_name("ticks.csv")), indent=2))
