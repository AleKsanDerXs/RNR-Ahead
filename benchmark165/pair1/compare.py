"""Recompute full tick and contact-window costs. Input files contain no world positions."""
import csv
import hashlib
import json
import math
import statistics
from pathlib import Path

root=Path(__file__).parent
proof=json.loads((root/'evidence.json').read_bytes())

def require(ok,msg):
    if not ok:
        raise ValueError(msg)

def read(mode):
    case=proof[mode]
    raw=(root/(mode+'.csv')).read_bytes()
    require(hashlib.sha256(raw).hexdigest()==case['samples'],'samples changed')
    table=[{k:(float(v) if k.startswith(('gap','vx','vy')) else int(v)) for k,v in r.items()}
           for r in csv.DictReader(raw.decode('ascii').splitlines())]
    require([r['step'] for r in table]==list(range(1520)),'incomplete sequence')
    require(case['steps']==[1520]*6 and case['stopped']==[32]*6,'wrong site counts')
    require(not any(case['pending']+case['skips']+case['unavailable']),'incomplete ticks')
    require(case['moves']==8 and case['crossings']==8 and min(case['before'],case['after'],case['longestShared'])>=120,'topology')
    require(case['confirmed']==24 and case['players']==40 and case['mills']==4224,'scenario')
    require(not (case['blocked'] or case['overflows']) and case['queued']==case['replayed'],'claim delivery')
    require(case['tails']['submitted']==case['tails']['completed'] and case['tails']['faults']==0,'handoff')
    require(not (case['rail']['lost'] or case['rail']['pending']),'rail')
    for i in range(6):
        require(sum(r[f'w{i}'] for r in table)==case['remote'][i],'worker marks')
        require(all(b[f't{i}']>a[f't{i}'] for a,b in zip(table,table[1:])), 'site timeline')
        if i not in (0,2):
            require(case['remote'][i]==1520,'unrelated site fallback')
        elif mode=='control':
            require(case['remote'][i]==0,'control used offload')
        else:
            require(case['remote'][i]>0,'no offload')
    for r in table:
        require(r['cpu0']==r['cpu2']==0 and r['ns']>0 and r['cpu']>0,'invalid CPU or artificial load')
        for i in (0,1):
            require(r[f'count{i}']==704 and r[f'end{i}']>r[f'start{i}'],'mill timing')
            require(r[f'start{i}']<=r[f't{2*i}']<=r[f'end{i}']+1_000_000,'mill not in site interval')
            require(all(math.isfinite(r[k+str(i)]) for k in ('gap','vx','vy')),'pose')
        overlap=max(0,min(r['end0'],r['end1'])-max(r['start0'],r['start1']))
        require(overlap==r['overlap'] and (not overlap or r['threadsDiffer']),'site concurrency')
    motion=table[100:1220]
    require(all(r['substeps']==2 and r['phaseNs']>=r['stepNs']>0 for r in table),'incomplete native trace')
    require(sum(r['records']>0 for r in motion)>=800,'insufficient contact')
    for i in (0,1):
        require(max(abs(r[f'gap{i}']) for r in motion)<0.05,'unsupported ship')
        require(sum(abs(r[f'vx{i}'])>2 for r in motion)>=800,'not enough motion')
    return table

def stats(t):
    def mean(key):return statistics.fmean(r[key] for r in t)*1e-6
    ms=sorted(r['ns']*1e-6 for r in t)
    sites=[]
    for i in range(6):
        gaps=[(b[f't{i}']-a[f't{i}'])*1e-6 for a,b in zip(t,t[1:]) if b['step']==a['step']+1]
        sites.append(dict(hz=1000/statistics.fmean(gaps),maxGap=max(gaps)))
    both=[r for r in t if r['w0'] and r['w2']]
    lag=statistics.median(abs(r['start0']-r['start1']) for r in t)*1e-6
    return dict(gapBetweenStartsMs=lag,bothWorkers=len(both),n=len(ms),mspt=statistics.fmean(ms),cpu=mean('cpu'),p99=ms[math.ceil(.99*len(ms))-1],
        max=ms[-1],above50=sum(v>50 for v in ms),above100=sum(v>100 for v in ms),pipeline=mean('phaseNs'),
        native=mean('stepNs'),nativeCpu=mean('stepCpu'),substeps=sum(r['substeps'] for r in t),
        moving=[sum(abs(r[f'vx{i}'])>2 for r in t) for i in (0,1)],
        maxGapToFloor=[max(abs(r[f'gap{i}']) for r in t) for i in (0,1)],
        collisionRecords=sum(r['records'] for r in t),contactTicks=sum(r['records']>0 for r in t),
        workers=[sum(r[f'w{i}'] for r in t) for i in (0,2)],
        overlapped=sum(r['overlap']>0 for r in t),overlapMs=mean('overlap'),
        sameTimeTwoWorkers=sum(r['overlap']>0 and r['w0'] and r['w2'] for r in t),
        siteMs=[statistics.fmean(r[f'end{i}']-r[f'start{i}'] for r in t)*1e-6 for i in (0,1)],sites=sites)

def compare(tables,indices):
    a,b=[stats([r[i] for i in indices]) for r in tables]
    return dict(control=a,regions=b,reductionPct={k:100*(1-b[k]/a[k]) for k in ('mspt','cpu','p99')})

if __name__=='__main__':
    for field in ('millStateAt100','probe','world','mods'):
        require(proof['control'][field]==proof['regions'][field],field+' changed')
    tables=read('control'),read('regions')
    compare_fields=('gap0','gap1','vx0','vx1','vy0','vy1','records','substeps')
    require(all(x[k]==y[k] for x,y in zip(*tables) for k in compare_fields),'different measured contact trace')
    intervals=dict(all=range(1519),stable=range(64,1504),motion=range(100,1220),
        settledMotion=range(218,1220),joined=range(332,452),apart=range(956,1076),rest=range(1220,1504))
    result={name:compare(tables,w) for name,w in intervals.items()}
    # Each window covers the same section of the route in the two independent JVMs.
    wins={}
    windows=[compare(tables,range(i,i+120)) for i in range(64,1504,120)]
    for k in ('mspt','cpu','p99'):
        deltas=[w['reductionPct'][k] for w in windows]
        wins[k]=dict(wins=sum(v>0 for v in deltas),windows=len(deltas),median=statistics.median(deltas))
    result['stable']['windows']=wins
    print(json.dumps(result,indent=2))
