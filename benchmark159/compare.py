"""Recompute the two independent JVM runs. Time columns in the input are nanoseconds."""
import csv
import hashlib
import json
from pathlib import Path
from statistics import fmean
from math import ceil


def measure(rows):
    time = sorted(int(r["ns"]) / 1e6 for r in rows)
    cpu = [int(r["cpu"]) / 1e6 for r in rows]
    if min(time) <= 0 or min(cpu) <= 0:
        raise ValueError("missing tick clock")
    return dict(n=len(time), mspt=fmean(time), cpu=fmean(cpu),
                p99=time[ceil(len(time)*.99)-1], maximum=time[-1],
                above50=sum(t > 50 for t in time))


def read(path, sizes):
    with path.open(encoding="utf-8", newline="") as f:
        records = list(csv.DictReader(f))
    if [(int(r["window"]), int(r["step"])) for r in records] != [
            (i, j) for i, size in enumerate(sizes) for j in range(size)]:
        raise ValueError(f"wrong or incomplete windows in {path.name}")
    return records


def report(directory):
    a = read(directory / "skein.csv", [1520])
    b = read(directory / "regions.csv", [1520, 32])

    def compare(start, end):
        baseline, candidate = measure(a[start:end]), measure(b[start:end])
        return dict(skein=baseline, regions=candidate,
                    reductionPct={k: 100 * (1 - candidate[k] / baseline[k]) for k in ("mspt", "cpu", "p99")})

    # The control saves and disconnects at step 1519. The candidate exits at the end of window 1.
    return dict(stable=compare(64, 1504), common=compare(0, 1519),
                blocks=[compare(i, i+240) for i in range(64, 1504, 240)],
                complete=dict(skein=measure(a), regions=measure(b)), stopped=measure(b[1520:]))


def verdict(data, controls, test):
    for trial in (controls, test):
        if not all(trial[k] for k in ("closed", "world", "playerState", "ships", "recipes", "table")):
            raise ValueError('missing save evidence')
        if trial['players']!=40 or trial['mills']!=4224 or trial['leverCount']!=6:
            raise ValueError('incomplete workload')
        if trial['confirmed'] not in (0,24) or trial['outputAt100']!=168960 or trial['readinessChecks']<2:
            raise ValueError('bad workload or readiness')
        if trial['steps'] != [1520] * 6 or any(trial['unavailable'] + trial['pending'] + trial['skips']):
            raise ValueError('lost tick or unfinished work')
    if controls['millStateAt100']!=test['millStateAt100']:
        raise ValueError('different production at step 100')
    if controls['world']!=test['world']:
        raise ValueError('different starting worlds')
    if controls["remote"] != [0] * 6 or controls["stopped"] or controls["confirmed"]:
        raise ValueError("unexpected control workload")
    if test["blocked"] or test["confirmed"] != 24:
        raise ValueError("rejected claims or lost actions")
    if test['stopped'] != [32] * 6 or test['remote'] != [0, 1520, 0, 1520, 1520, 1520]:
        raise ValueError('unexpected ownership, actions or serial recovery')
    for trial in (controls, test):
        if trial["crossings"] != 8 or trial["moves"] != 8:
            raise ValueError("incomplete transit")
    if test["revisions"] < 1 or test["chunkDelta"] < 1 or test["queued"] != test["replayed"]:
        raise ValueError("unverified change in topology")
    if test["merges"] < 1 or test["splits"] < 1 or min(test[k] for k in ("before","longestShared","after")) < 120:
        raise ValueError("insufficient region ownership changes")
    for trial in (controls,test):
        if trial["arrivals"] != 8 or trial["returns"] != 8:
            raise ValueError("incomplete player route")
    rail = test['rail']
    if test['blocked'] or test['overflows'] or test['replayed'] != test['queued']:
        raise ValueError("incomplete claims")
    if rail['submitted'] != rail['applied'] or rail['queued'] != rail['ready'] or not rail['ready']:
        raise ValueError("incomplete track replay")
    if any(rail[k] for k in ('stale', 'cancelled', 'expired', 'lost', 'pending')):
        raise ValueError("incomplete track delivery")
    stable=data['stable']
    return dict(mspt=stable['reductionPct']['mspt']>=10,
                cpu=stable['reductionPct']['cpu']>=10,
                p99=stable['regions']['p99']<=stable['skein']['p99'])


if __name__ == "__main__":
    root = Path(__file__).resolve().parent
    evidence = json.loads((root / "evidence.json").read_text(encoding="utf-8"))
    for name in ("skein", "regions"):
        digest = hashlib.sha256((root / f"{name}.csv").read_text(encoding="ascii").encode()).hexdigest()
        if evidence[name]["samples"] != digest:
            raise ValueError(f"changed sample file {name}")
    result = report(root)
    result["checks"] = verdict(result, evidence["skein"], evidence["regions"])
    print(json.dumps(result, indent=2))
