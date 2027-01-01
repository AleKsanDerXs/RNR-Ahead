"""Verify the exported frame timings and state transitions. No Minecraft installation needed."""
import csv
from hashlib import sha256
import json
from math import ceil
from pathlib import Path
from statistics import mean

root = Path(__file__).resolve().parent
cases = json.loads((root / 'evidence.json').read_bytes())

def require(ok, label):
    if not ok:
        raise ValueError(label)

def stats(frames):
    times = sorted(int(x['ns'])/1e6 for x in frames)
    return dict(ticks=len(frames), mspt=round(mean(times), 3),
                cpu=round(mean(int(x['cpu'])/1e6 for x in frames), 3),
                p95=round(times[ceil(.95*len(times))-1], 3),
                p99=round(times[ceil(.99*len(times))-1], 3),
                max=round(times[-1], 3), over50=sum(x>50 for x in times),
                over100=sum(x>100 for x in times))

require(len({v['world'] for v in cases.values()})==1, 'different input worlds')
require(cases['control34']['probe']==cases['ahead34']['probe']==cases['repeat34']['probe'], 'different test harnesses')
for label, case in cases.items():
    src = root / (label+'.csv')
    require(sha256(src.read_bytes()).hexdigest()==case['frames'], label+' checksum')
    with src.open(encoding='utf-8-sig', newline='') as f:
        rows = list(csv.DictReader(f))
    test = case['outcome']=='passed'
    counts = [1520, 32] if test else [case['full']['ticks']]
    require([(int(r['window']),int(r['step'])) for r in rows] ==
            [(w,t) for w,n in enumerate(counts) for t in range(n)], label+' cadence')
    require(stats(rows[:1020])==case['prefix'] and stats(rows[:counts[0]])==case['full'], label+' times')
    log = (root / (label+'.log.txt')).read_text(encoding='utf-8')
    if test:
        state = case['movement']
        require('serial (Sable motion STEP)' in log and 'serial (Sable motion TELEPORT)' in log, label+' cause')
        require(state['gaps']==[1020,1021,1260,1261] and state['workers']==[0,1516,0,1516,1516,1516], label+' fence')
        require(len([s for s in state['modes'] if s.startswith('follow-ships admitted ships='+str(case['ships'])+' ')])==3, label+' readmission')
        require(case['mills']==4224 and case['inventory']==40 and case['evidence']['table'], label+' disk')
        require('longest=2' in state['fleet'][0] and '[kernel] PASS' in log, label+' completion')
    else:
        require('serial (Sable motion envelope)' in log and '[kernel] FAIL' in log, label+' control')
    print(label,case['full'], 'first 1020',case['prefix'])
