"""Summarize actual game queries. No synthetic neighbor requests. Python 3.10+."""
from pathlib import Path
import csv, json, statistics as st, math, sys

if not __debug__:
    raise RuntimeError("Enable assertions")
root=Path(__file__).resolve().parent
if sys.argv[1:] == ['reuse']: root=root/'reuse'
labels={0:"stock",1:"inline",5:"adaptive"}
scenes=("still","drift","switch")
runs=[]
jars=None
for file in sorted(root.glob("herd*.json")):
    meta=json.loads(file.read_text())
    assert meta["verified"] and meta["end"]==["[aheadbench] PASS 1296"]
    assert set(meta["loaded"]).isdisjoint({"authmod","dobbymod","worldedit"})
    if not jars: jars=meta["jars"]
    assert jars==meta["jars"]
    with file.with_suffix(".csv").open() as f:
        rows=[{k:(v if k=="scene" else int(v)) for k,v in r.items()} for r in csv.DictReader(f)]
    assert len(rows)==1440 and all(r["step"]==i-144 and r["frame"]==i%24 for i,r in enumerate(rows))
    assert all(0<=r["batch"]<=r["recurring"]<=r["observed"]<=r["hits"] and
               0<=r["flushNs"]<r["ns"] for r in rows)
    warm=rows[:144]
    assert all(r["mode"]==6 for r in warm)
    print(file.stem,"audited",sum(r["hits"] for r in warm),"batch",sum(r["batch"] for r in warm))
    assert sum(r["batch"] for r in warm)>0
    rows=rows[144:]
    for scene in scenes:
        def select(mode):return [r for r in rows if r["scene"]==scene and r["mode"]==mode]
        reference=select(0)
        for mode in labels:
            sample=select(mode)
            assert len(sample)==144 and all(sum(r["slot"]==i for r in sample)==48 for i in range(3))
            assert all((r["round"],r["frame"])==(s["round"],s["frame"]) for r,s in zip(sample,reference))
            diffs=sum((r["positionHash"],r["contacts"])!=(s["positionHash"],s["contacts"]) for r,s in zip(sample,reference))
            assert diffs==0,(scene,mode,diffs)
    for n in range(6):
        def batches(scene):
            return [r["batch"] for r in rows if r["scene"]==scene and r["mode"]==5 and r["round"]==n]
        assert not any(batches("drift"))
        assert any(batches("still")[2:])
        switch=batches("switch")
        assert any(switch[:8]) and not any(switch[8:16]) and any(switch[16:])
    runs.append(rows)
assert runs
def windows(scene,mode):
    return [[r for r in rows if r["scene"]==scene and r["round"]==n and r["mode"]==mode]
            for rows in runs for n in range(6)]
def report(scene,mode):
    groups=windows(scene,mode)
    assert all(len(w)==24 for w in groups)
    data=sum(groups,[])
    def total(k):return sum(r[k] for r in data)
    ns=sorted(r["ns"]/1e6 for r in data)
    def median(w):return st.median(r["ns"] for r in w)
    def pct(p):return ns[math.ceil(p*len(ns))-1]
    result=dict(scene=scene,mode=labels[mode],ticks=len(data),mean=st.mean(ns),p50=st.median(ns),p95=pct(.95),p99=pct(.99),
                over50=sum(x>50 for x in ns),contacts=total("contacts")/len(data),hits=total("hits"),
                observed=total("observed"),recurring=total("recurring"),batch=total("batch"),
                coverage=100*total("batch")/max(1,total("observed")),forecasts=total("forecasts"),
                demotions=total("demotions"),late=total("pending"),flushUs=st.median(r["flushNs"] for r in data)/1e3)
    if "reused" in data[0]:
        result["reused"]=total("reused")
        # Server-thread index work and tick-end dispatch. Excludes downstream game callbacks.
        result["indexUs"]=st.median(r["captureNs"]+r["queryNs"]+r["flushNs"] for r in data)/1e3
    for baseline in [0,1]:
        changes=[100*(median(a)/median(b)-1) for a,b in zip(groups,windows(scene,baseline))]
        result["pctVs"+labels[baseline]]=st.median(changes)
        result["winsVs"+labels[baseline]]=sum(x<0 for x in changes)
    return {k:round(v,5) if isinstance(v,float) else v for k,v in result.items()}
summary=[report(s,m) for s in scenes for m in labels]
with (root/"summary.csv").open("w",newline="") as f:
    writer=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator="\n")
    writer.writeheader()
    writer.writerows(summary)
for r in summary: print(*r.values())
for scene in scenes:
    group=windows(scene,5)[0]
    print(scene, "batch", [r["batch"] for r in group],"forecasts",[r["forecasts"] for r in group])
