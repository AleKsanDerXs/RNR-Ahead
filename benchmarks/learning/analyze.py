"""Compare identical routes; never subtract GC or ignore player arrivals."""
from pathlib import Path
from collections import Counter
from itertools import groupby
import csv, json, math, statistics as st, re
base=Path(__file__).resolve().parent
if not __debug__:raise RuntimeError('Enable assertions')
def numeric(name):
    with (base/name).open() as f:return [{k:int(v) for k,v in row.items()} for row in csv.DictReader(f)]
summary=[]
reference={}
for file in sorted(base.glob('*.json')):
    label=file.stem
    info=json.loads(file.read_text())
    assert info['saved'] and info['verified']
    rows=numeric(label+'.csv')
    assert rows[-1]['fail']==rows[-1]['live']==0 and rows[-1]['peak']<=16
    if label.startswith('short'):
        assert rows[-1]['fReady'] and rows[-1]['factory']
        continue
    assert info['active']==(not label.startswith('control'))
    identity=(info['jars'],info['ids'],info['atlas'],info['route'])
    distances=tuple(info.get('distances',[4,4]))
    assert identity==reference.setdefault(distances,identity),f'Unmatched route or build for {label}'
    assert len(info['route'])==5 and info['sites']==485
    assert len(rows)>2160 and all(sum(r['stage']==n and r['phase']==1 for r in rows)==432 for n in range(5))
    assert all(0<=a['jvmCpu']<=b['jvmCpu'] and a['stamp']<b['stamp'] for a,b in zip(rows,rows[1:]))
    if label.startswith('learn'):
        assert len(info['memory'])==1
        memory={k:int(v) for k,v in re.findall(r'(\w+)=(\d+)',info['memory'][0])}
        assert rows[-1]['factory']==memory['submitted']
        assert memory['readyAtRead']+memory['lateAtRead']<=memory['submitted']
        print(label,memory)
    if label.startswith('control'):
        assert not info['memory'] and all(r['factory']==r['motion']==0 for r in rows)
    for a,b in zip(rows,rows[1:]):
        b['jvmDelta']=b['jvmCpu']-a['jvmCpu']
    phases={
        'all':rows,
        'entry':[r for r in rows if r['phase']==0 and r['stage']==0],
        'steady':[r for r in rows if r['phase']==1],
        'cold':[r for r in rows if r['stage']==0],
        'afterFirst':[r for r in rows if 1<=r['stage']<=5],
        'first':[r for r in rows if r['stage']==0 and r['phase']==1],
        'revisit':[r for r in rows if r['stage'] in (2,4)],
        'revisitLoad':[r for r in rows if r['stage'] in (2,4) and r['phase']==0],
        'revisitSteady':[r for r in rows if r['stage'] in (2,4) and r['phase']==1],
        'inMotion':[r for r in rows if r['phase']==5],
        'exit':[r for r in rows if r['phase']==6],
    }
    for key,g in phases.items():
        t=sorted(r['ns']/1e6 for r in g)
        q=lambda p:t[math.ceil(len(t)*p)-1]
        item=dict(run=label,group=key,view=distances[0],simulation=distances[1],n=len(t),mean=st.mean(t),median=st.median(t),p95=q(.95),p99=q(.99),peak=t[-1],
                  over50=sum(x>50 for x in t),over1s=sum(x>1000 for x in t),excessS=sum(max(0,x-50) for x in t)/1000,
                  mainCpuMsPerTick=st.mean(r['cpu'] for r in g)/1e6,waitSamples=sum(r['wait'] for r in g),
                  samples=sum(r['samples'] for r in g),
                  jvmCpuMsPerInterval=st.mean(r['jvmDelta'] for r in g if 'jvmDelta' in r)/1e6)
        summary.append({k:round(v,4) if isinstance(v,float) else v for k,v in item.items()})
    duration=(rows[-1]['stamp']-rows[0]['stamp'])/1e9
    jvm=(rows[-1]['jvmCpu']-rows[0]['jvmCpu'])/1e9
    with (base/(label+'-cores.csv')).open() as f:
        host=[list(map(float,r[1:])) for r in csv.reader(f)]
    assert host and all(len(h)==len(host[0]) for h in host)
    threads=Counter()
    previous={}
    last=None
    revisitTicks=workerNs=0
    with (base/(label+'-threads.csv')).open() as f:
        for frame,group in groupby(csv.DictReader(f),lambda r:int(r['frame'])):
            current={}
            delta=Counter()
            for r in group:
                tid=r['id']
                ns=current[tid]=int(r['cpuNs'])
                if tid in previous:delta[r['group']]+=max(0,ns-previous[tid])
            threads.update(delta)
            # Snapshots follow one-based ticks. Exclude intervals that straddle a transition.
            if last and rows[last-1]['stage']==rows[frame-1]['stage'] in (2,4):
                revisitTicks+=frame-last
                workerNs+=delta['worker']
            last,previous=frame,current
    coreMeans=list(map(st.mean,zip(*host)))
    cpu=dict(run=label,wallSeconds=round(duration,4),jvmCpuSeconds=round(jvm,4),jvmAverageCores=round(jvm/duration,4),
             revisitSampleTicks=revisitTicks,revisitWorkerMsPerTick=round(workerNs/1e6/revisitTicks,4),
             threadsCpuSeconds={k:round(v/1e9,4) for k,v in threads.items()},hostCores=len(coreMeans),
             hostAverageCores=round(sum(coreMeans)/100,4),hostMeanPercent=[round(v,2) for v in coreMeans])
    (base/(label+'-cpu.txt')).write_text(json.dumps(cpu,indent=2)+'\n')
    print(label,rows[-1]['factory'],rows[-1]['motion'],round(jvm,2),round(jvm/duration,2),len(coreMeans),cpu['hostAverageCores'])
if summary:
    with (base/'summary.csv').open('w',newline='') as f:
        w=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator='\n')
        w.writeheader()
        w.writerows(summary)
