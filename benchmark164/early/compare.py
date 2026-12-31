"""Recompute full ticks, wall cadence and region overlap on the Haku overload route."""
import csv
import hashlib
import json
from math import ceil
from pathlib import Path
from statistics import fmean

ROOT = Path(__file__).parent
proof = json.loads((ROOT / "evidence.json").read_text(encoding="utf8"))


def pulse(tick):
    return 332 <= tick < 452 or 956 <= tick < 1076


def read(mode):
    src = (ROOT / (mode + ".csv")).read_bytes()
    case = proof[mode]
    if hashlib.sha256(src).hexdigest() != case["samples"]:
        raise ValueError("sample mismatch")
    data = [{k:int(v) for k, v in row.items()} for row in csv.DictReader(src.decode().splitlines())]
    if [row["step"] for row in data] != list(range(1520)):
        raise ValueError("incomplete run")
    if case["steps"] != [1520]*6 or case["stopped"] != [32]*6 or any(case["pending"]+case["skips"]+case["unavailable"]):
        raise ValueError("missing tick or unresolved work")
    if case["moves"] != 8 or case["crossings"] != 8 or min(case["before"],case["longestShared"],case["after"]) < 120:
        raise ValueError("incomplete ship route or topology change")
    if case["confirmed"]!=24 or case["blocked"] or case["queued"]!=case["replayed"] or case["overflows"]:
        raise ValueError("failed claims or interactions")
    if case["rail"]["lost"] or case["rail"]["pending"] or case["rail"]["stale"]:
        raise ValueError("missing rail deliveries")
    for i in range(6):
        if sum(r[f"w{i}"] for r in data)!=case["remote"][i]:
            raise ValueError("owner mismatch")
        if i not in (0,2) and case["remote"][i]!=1520:
            raise ValueError("unrelated site moved")
        for j,r in enumerate(data):
            if (j and r[f"t{i}"]<=data[j-1][f"t{i}"]) or r[f"w{i}"] not in (0,1):
                raise ValueError("invalid mill tick")
    for r in data:
        for i in (0,2):
            work = r[f"cpu{i}"]
            if (work < 26_000_000 if pulse(r["step"]) else work!=0):
                raise ValueError("wrong pulse demand")
    return data


def summarize(rows):
    n=len(rows)
    ms=sorted(r["ns"]/1e6 for r in rows)
    lag=[]
    for i in range(6):
        times=[r[f"t{i}"] for r in rows]
        gaps=[t-s for s,t in zip(times,times[1:])]
        adjacent=[g for g,l,r in zip(gaps,rows,rows[1:]) if r["step"]==l["step"]+1]
        lag.append(dict(tps=1e9/fmean(adjacent),maxGapMs=max(adjacent)/1e6))
    return dict(n=n,mspt=fmean(ms),cpu=fmean(r["cpu"]/1e6 for r in rows),p99=ms[ceil(.99*n)-1],
                above50=sum(t>50 for t in ms),maximum=ms[-1],sites=lag,
                worker=[sum(r[f"w{i}"] for r in rows) for i in (0,2)],
                parallel=sum(r["overlap"]>0 for r in rows),
                overlapMs=sum(r["overlap"] for r in rows)/1e6)


def compare(a,b,indices):
    left,right=[summarize([r[i] for i in indices]) for r in (a,b)]
    return dict(control=left,regions=right,reductionPct={k:100*(1-right[k]/left[k]) for k in ("mspt","cpu","p99")})


if __name__=="__main__":
    a,b=read("control"),read("regions")
    for key in ("millStateAt100","world"):
        if proof["control"][key]!=proof["regions"][key]:
            raise ValueError("different inputs "+key)
    trip=proof["regions"]["arrivalsDetail"]
    if [r["step"] for r in trip]!=list(range(132,217,12)):
        raise ValueError("arrival route changed")
    cases=dict(approach=range(20,217),common=range(1519),ordinary=[i for i in range(1519) if not pulse(i)],cruise=[i for i in range(217,1504) if not pulse(i)],stable=range(64,1504),normal=[i for i in range(64,1504) if not pulse(i)],
               heavy=[i for i in range(1520) if pulse(i)],joined=range(332,452),apart=range(956,1076))
    print(json.dumps({label:compare(a,b,indices) for label,indices in cases.items()},indent=2))
