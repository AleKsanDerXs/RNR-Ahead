"""Compare matched windows for each disposable server run. Python 3.10+, no -O."""
import csv
import json
import math
import statistics as stats
from pathlib import Path

root = Path(__file__).resolve().parent
modes = {0:'stock',1:'inline',3:'batch-main',4:'batch-worker'}
scenes = ('once','repeat','moving','repair')
runs = []
jars = None
if not __debug__:
    raise RuntimeError("Assertions must be enabled")

for path in sorted(root.glob('neighbors*.json')):
    info = json.loads(path.read_text())
    assert info['verified'] and not set(info['loaded']).intersection({'authmod','dobbymod','worldedit'})
    if jars is None:
        jars = info['jars']
    assert info['jars']==jars
    with path.with_suffix('.csv').open() as f:
        rows = [{k:(v if k=='scene' else int(v)) for k,v in row.items()} for row in csv.DictReader(f)]
    assert len(rows)==1536 and all(r['step']==i and r['frame']==i%12 for i,r in enumerate(rows))
    assert info['end']==['[aheadbench] PASS '+str(sum(r['queries'] for r in rows))]
    for r in rows:
        assert r['queries']==(240 if r['scene']=='once' else 1920)
        assert 0 < r['searchNs'] <= r['ns']-r['prepareNs']
        assert 0 <= r['batch'] <= r['applied'] <= r['queries']
        assert r['mode'] >= 3 or not r['batch']
        assert r['mode'] != 0 or not r['applied']
    for scene in scenes:
        signature = None
        for mode in modes:
            sample = [r for r in rows if r['scene']==scene and r['mode']==mode]
            assert len(sample)==96 and all(sum(r['slot']==s for r in sample)==24 for s in range(4))
            key = [(r['round'],r['frame'],r['visits']) for r in sample]
            if signature is None:
                signature = key
            assert signature==key
            if mode>=3:
                assert sum(r['batch'] for r in sample)>0
                if scene=='repair':
                    assert sum(r['dirty'] for r in sample)>0
    runs.append(rows)

assert runs

def windows(scene,mode):
    return [[r for r in rows if r['scene']==scene and r['mode']==mode and r['round']==round_id]
            for rows in runs for round_id in range(8)]

def compare(group,control,fields):
    def times(window):
        return stats.median(sum(r[field] for field in fields) for r in window)
    differences = [(times(a)/times(b)-1)*100 for a,b in zip(group,control,strict=True)]
    return stats.median(differences),sum(d<0 for d in differences)

def report(scene,mode):
    group = windows(scene,mode)
    assert all(len(g)==12 for g in group)
    rows = [r for g in group for r in g]
    def total(key):
        return sum(r[key] for r in rows)
    def median(*keys):
        return stats.median(sum(r[key] for key in keys) for r in rows)/1e6
    times = sorted(r['ns']/1e6 for r in rows)
    def quantile(q):
        return times[math.ceil(q*len(times))-1]
    result = dict(scene=scene,mode=modes[mode],ticks=len(rows),windows=len(group),
                  mean=stats.mean(times),p50=median('ns'),p95=quantile(.95),p99=quantile(.99),
                  max=max(times),over50=sum(t>50 for t in times),
                  prep=median('prepareNs'),search=median('searchNs'),cost=median('prepareNs','searchNs'),
                  queries=total('queries'),served=total('batch'),late=total('pending'),
                  hitPct=100*total('batch')/total('queries'),rechecks=total('dirty'))
    for baseline,name in [(1,'Inline'),(3,'BatchMain')]:
        for label,fields in [('tick',['ns']),('cost',['prepareNs','searchNs'])]:
            result[label+'PctVs'+name],result[label+'WinsVs'+name] = compare(group,windows(scene,baseline),fields)
    return {k:round(v,5) if isinstance(v,float) else v for k,v in result.items()}

summary = [report(s,m) for s in scenes for m in modes]
with (root/'summary.csv').open('w',newline='') as f:
    writer = csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator='\n')
    writer.writeheader()
    writer.writerows(summary)
for r in summary:
    print(*(r[k] for k in ('scene','mode','p50','p95','p99','prep','search','cost','hitPct','late',
                           'tickPctVsInline','tickWinsVsInline','costPctVsInline','costWinsVsInline','costWinsVsBatchMain')))
