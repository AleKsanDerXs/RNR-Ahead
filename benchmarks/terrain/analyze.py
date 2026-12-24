"""Compare matched terrain windows and verify game outputs before reporting timings."""
import csv,json,math,statistics as st
from pathlib import Path

if not __debug__:
    raise RuntimeError("Run without -O")
root=Path(__file__).resolve().parent
def read(label):
    meta=json.loads((root/(label+".json")).read_text())
    assert meta["verified"] and not {"authmod","dobbymod","worldedit"}.intersection(meta["loaded"])
    length=320 if label=="terrainPlain" else 640
    assert meta["end"]==[f"[aheadbench] PASS {length}"]
    with (root/(label+".csv")).open() as f:
        rows=[{k:int(v) for k,v in r.items()} for r in csv.DictReader(f)]
    assert len(rows)==length+96
    for i,r in enumerate(rows,-96):
        assert r["step"]==i and r["frame"]==i%32
        assert r["ns"]>=sum(r[k] for k in ("collisionNs","pathNs","fanNs","flushNs"))
        assert r["nodes"]>0 and r["blocked"]==(160 if 12<=r["frame"]<20 else 0)
        assert (r["collisions"]>0)==(12<=r["frame"]<20)
    return meta,rows[:96],rows[96:]

lanes=("collisionNs","pathNs","fanNs","ns")
def stat(rows,field):
    a=sorted(r[field]/1e6 for r in rows)
    return (st.mean(a),st.median(a),a[math.ceil(len(a)*.95)-1],a[math.ceil(len(a)*.99)-1],max(a))
def signature(r):
    return tuple(r[k] for k in ("collisions","nodes","routeHash","flowHash","blocked"))

runs=[]
jars=None
for file in sorted(root.glob("terrain*.json")):
    if file.stem=="terrainPlain": continue
    meta,warm,data=read(file.stem)
    if jars is None: jars=meta["jars"]
    assert meta["jars"]==jars
    assert all(r["mode"]==1 for r in warm)
    for k in ("empty","walkable","open"):
        assert sum(r[k] for r in warm)>0,(file,k)
    print(file.stem,"audited",*[sum(r[k] for r in warm) for k in ("empty","walkable","open")])
    ctrl,fast=[[r for r in data if r["mode"]==m] for m in (0,2)]
    for g in [ctrl,fast]:
        assert len(g)==320 and sum(r["slot"] for r in g)==160
        assert all((r["round"],r["frame"])==divmod(i,32) for i,r in enumerate(g))
    assert all(signature(x)==signature(y) for x,y in zip(ctrl,fast))
    assert all(signature(x)==signature(ctrl[i%32]) for i,x in enumerate(warm))
    for r in fast:
        if r["frame"] in (0,12,20):
            assert r["empty"]==r["walkable"]==r["open"]==0
    runs.append((ctrl,fast))
assert runs
stock,active=[sum([g[i] for g in runs],[]) for i in (0,1)]
samples={"stock":stock,"active":active}
if (root/"terrainPlain.json").exists():
    pm,_,plain=read("terrainPlain")
    assert all(jars[k]==v for k,v in pm["jars"].items())
    assert all(signature(x)==signature(y) for x,y in zip(plain,stock))
    samples["plain"]=plain
for pair in [("empty","collisionCalls"),("walkable","pathCalls"),("open","fanCalls")]:
    print(pair,*[sum(r[k] for r in active) for k in pair])
print("totals",*[sum(r[k] for r in active) for k in ("builds","invalidations","pending","captureNs")])
summary=[]
for lane in lanes:
    for label,rows in samples.items():
        result=dict(lane=lane,mode=label,ticks=len(rows))
        result.update(zip(("mean","median","p95","p99","max"),stat(rows,lane)))
        if label=="active":
            med=lambda data,n:st.median(r[lane] for r in data if r["round"]==n)
            diffs=[100*(med(b,n)/med(a,n)-1) for a,b in runs for n in range(10)]
            result.update(pairedPct=st.median(diffs),wins=sum(x<0 for x in diffs),windows=len(diffs))
        else: result.update(pairedPct="",wins="",windows="")
        row={k:round(v,5) if isinstance(v,float) else v for k,v in result.items()}
        print(*row.values())
        summary.append(row)
with (root/"summary.csv").open("w",newline="") as f:
    writer=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator="\n")
    writer.writeheader()
    writer.writerows(summary)
