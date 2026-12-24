"""Rebuild summary tables from sanitized trial records (Python 3.10+)."""
from pathlib import Path
import csv,math,statistics as st,json
root=Path(__file__).resolve().parent
if not __debug__:raise RuntimeError('assertions required')
summary=[]
batches={}
for file in sorted(root.glob('*.json')):
    name=file.stem
    info=json.loads(file.read_text())
    assert info['verified'] and info['saved']
    with file.with_suffix('.csv').open() as f:
        rows=[{k:int(v) for k,v in row.items()} for row in csv.DictReader(f)]
    last=rows[-1]
    assert last['live']==last['fail']==0 and last['peak']<=(16 if name.startswith(('border','paced')) or name in ('short2','short3','short4') else 24)
    assert all(0<=r['live']<=r['peak'] and 0<=r['wait']<=r['samples'] and r['ns']>0 for r in rows)
    assert last['fReady']+last['mReady']+last['dropped']==last['factory']+last['motion']
    if info['active']:
        assert last['factory'] and last['motion'] and last['fReady']+last['mReady']
    else:
        assert last['factory']==last['motion']==last['hintNs']==0
    if name.startswith('short'):continue
    assert info['sites']==485 and len(info['route'])==3
    assert [sum(r['stage']==s and r['phase']==1 for r in rows) for s in range(3)]==[432]*3
    assert sum(r['phase']==3 for r in rows)==201 and sum(r['phase']==4 for r in rows)==80
    batches.setdefault(tuple(info['jars']),[]).append(info)
    for phase,group in [
        ('all',rows),
        ('entry',[r for r in rows if r['stage']==0 and r['phase']==0]),
        ('steady',[r for r in rows if r['phase']==1]),
        ('initial',[r for r in rows if r['stage']==0 and r['phase']==1]),
        ('return',[r for r in rows if r['stage']==2 and r['phase']==1]),
        ('travel',[r for r in rows if r['phase']==3]),
        ('exit',[r for r in rows if r['phase']==4])
    ]:
        t=sorted(r['ns']/1e6 for r in group)
        delta=[v-50 for v in t if v>50]
        sums=lambda field:sum(r[field] for r in group)
        q=lambda p:t[math.ceil(len(t)*p)-1]
        metrics=dict(run=name,part=phase,ticks=len(t),mean=st.mean(t),p50=st.median(t),p95=q(.95),p99=q(.99),
                     max=t[-1],over50=len(delta),over1000=sum(x>1000 for x in t),excessMs=sum(delta),
                     cpuMs=sums('cpu')/1e6,wait=sums('wait'),samples=sums('samples'),hintSamples=sums('hints'))
        summary.append({k:round(v,4) if isinstance(v,float) else v for k,v in metrics.items()})
    print(name,'end', {k:v for k,v in last.items() if k in 'factory motion fReady mReady waitTicks approached dropped peak live hintNs maxHintNs'.split()})
flat=[run for series in batches.values() for run in series]
assert len({(r['atlas'],r['ids'],r['jars'][0]) for r in flat})<=1
for series in batches.values():
    assert len({r['atlas'] for r in series})==1
    if len(series)>1:
        assert len({r['ids'] for r in series})==1
        print('same site counts',len({tuple(r['route']) for r in series})==1)
if summary:
    with (root/'summary.csv').open('w',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator='\n')
        writer.writeheader()
        writer.writerows(summary)
