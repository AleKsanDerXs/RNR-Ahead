"""Recompute the release gate from redacted Haku exports. No network or game access."""
from pathlib import Path
from statistics import mean
import csv
import hashlib
import json
import math

root=Path(__file__).parent
meta=json.loads((root/'evidence.json').read_bytes())

def check(value,why):
    if not value:
        raise ValueError(why)

def samples(name):
    path=root/(name+'.csv')
    case=meta[name]
    check(hashlib.sha256(path.read_bytes()).hexdigest()==case['frames'],'frame digest')
    with path.open(encoding='utf-8-sig',newline='') as f:
        table=list(csv.DictReader(f))
    windows=[1520,32] if name in ('ahead','resume') else [1520]
    check([(int(r['window']),int(r['step'])) for r in table]==[(w,i) for w,n in enumerate(windows) for i in range(n)],'frames')
    check(all(int(r['ns'])>0 and int(r['cpu'])>0 for r in table),'timing')
    check(case['clock']==case['saved'] and case['inventories']==40 and case['ships']==2,'persistence')
    check(case['mills']==4224 and case['table'] and not any(case['lost']),'state')
    if len(windows)==2:
        check(case['actions']==24 and case['maxTicks']<=2 and case['offloaded']==[0,1520,0,1520,1520,1520]+[0]*6,'ownership')
    else:
        check(case['offloaded']==[0]*6,'unexpected workers')
    return table[:1520]

def summarize(rows):
    times=sorted(int(r['ns'])/1e6 for r in rows)
    return dict(ticks=len(rows),mspt=mean(times),cpu=mean(int(r['cpu'])/1e6 for r in rows),
                median=mean(times[(len(times)-1)//2:len(times)//2+1]),
                p95=times[math.ceil(len(times)*.95)-1],p99=times[math.ceil(len(times)*.99)-1],
                maximum=times[-1],over50=sum(v>50 for v in times),over100=sum(v>100 for v in times))

a,b,c,d=map(samples,('skein','ahead','resume','rollback'))
check(meta['skein']['world']==meta['ahead']['world']!=meta['resume']['world']==meta['rollback']['world'],'world')
check(meta['ahead']['output100']==meta['skein']['output100']==168960,'first output')
for label in ('resume','rollback'):
    item=meta[label]
    check(item['source']==meta['ahead']['clock'] and item['output']==540672 and item['empty']==4224,'reopened output')
check(meta['rollback']['geometry'],'geometry check')
out={}
for name,lo,hi in [('all',0,1520),('beforeExit',0,1519),('joined',405,745),('separated',956,1076)]:
    first,second=summarize(a[lo:hi]),summarize(b[lo:hi])
    out[name]=dict(skein=first,ahead=second,reduction={k:100*(1-second[k]/first[k]) for k in ('mspt','cpu','p99')})
for name,hi in [('reload',1520),('reloadBeforeExit',1519)]:
    first,second=summarize(d[:hi]),summarize(c[:hi])
    out[name]=dict(skein=first,ahead=second,reduction={k:100*(1-second[k]/first[k]) for k in ('mspt','cpu','p99')})
out['gate']=all(out[n]['reduction']['mspt']>=10 and out[n]['reduction']['cpu']>=10 and out[n]['reduction']['p99']>=0 for n in ('all','beforeExit','reload','reloadBeforeExit'))
print(json.dumps(out,indent=2))
