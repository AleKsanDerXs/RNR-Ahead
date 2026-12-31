"""Recompute tick costs for held, split and two-lane factory execution. Input files contain no world positions."""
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
    totals=[0]*6
    output=0
    for site,stock,dye,timer,steps,end,final,remaining,qty in case['batches']:
        rounds=(steps+(-timer)%51)//51
        require(end==stock-rounds and final==dye+rounds*2 and remaining%51==(timer-steps)%51,'mill balance')
        require(qty>0 and 0<=site<6,'invalid batch')
        totals[site]+=qty
        output+=qty*final
    require(totals==[704]*6 and output==case['endOutput'],'wrong saved output')
    for i in range(6):
        require(sum(r[f'w{i}'] for r in table)==case['remote'][i],'worker marks')
        require(all(b[f't{i}']>a[f't{i}'] for a,b in zip(table,table[1:])), 'site timeline')
        if i not in (0,2):
            require(case['remote'][i]==1520,'unrelated site fallback')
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
    def ms(k):return statistics.fmean(r[k] for r in t)/1e6
    def avg(k):return statistics.fmean(r[k] for r in t)
    elapsed=sorted(r['ns']/1e6 for r in t)
    hz=[]
    maxGap=0
    for i in range(6):
        gaps=[(b[f't{i}']-a[f't{i}'])/1e6 for a,b in zip(t,t[1:]) if b['step']==a['step']+1]
        hz.append(1000/statistics.fmean(gaps))
        maxGap=max(maxGap,max(gaps))
    return dict(ticks=len(t),mspt=ms('ns'),cpu=ms('cpu'),p99=elapsed[math.ceil(len(t)*.99)-1],
                over50=sum(v>50 for v in elapsed),peak=elapsed[-1],hz=hz,maxGapMs=maxGap,
                active=avg('active'),tickers=avg('tickers'),entities=avg('entities'),joined=sum(v['joined'] for v in t),
                totalRegionMs=ms('regionTime'),chunkMs=ms('chunkTime'),beMs=ms('beTime'),groupMs=ms('group'),
                nativeMs=ms('stepNs'),simultaneousRegions=sum(v['parallelRegions']>0 for v in t),
                accepted=sum(v['state']==4 for v in t),forked=sum(v['different'] for v in t),
                parallel=sum(v['concurrent']>0 for v in t),overlapMs=ms('concurrent'),
                prepMs=ms('partition')+ms('validation'),laneA=ms('laneA'),laneB=ms('laneB'),joinMs=ms('joinWait'))

def compare(a,b):
    left,right=stats(a),stats(b)
    return dict(left=left,right=right,reduction={k:100*(1-right[k]/left[k]) for k in ('mspt','cpu','p99')})

def equal(a,b):
    return all(l[k]==r[k] for l,r in zip(a,b,strict=True) for k in ('active','tag','tickers'))

def run():
    held,normal,lanes=[read(k) for k in ('held','normal','lanes')]
    for field in ('world','mods','millStateAt100','outputAt100'):
        require(len({v[field] for v in proof.values()})==1,'input changed: '+field)
    require(proof['normal']['probe']==proof['held']['probe'],'link fixtures')
    require(proof['held']['held']>0 and 1270<=proof['held']['release']<1300,'wrong link duration')
    require(not proof['normal']['held'] and not proof['lanes']['held'],'unexpected hold')
    trace=('gap0','gap1','vx0','vx1','vy0','vy1','records','substeps')
    require(all(a[k]==b[k]==c[k] for a,b,c in zip(held,normal,lanes) for k in trace),'different ship recordings')
    result={}
    for key,lo,hi in [('apartMotion',956,1076),('apartLate',1150,1270)]:
        a,b=held[lo:hi],normal[lo:hi]
        require(equal(a,b) and len({t['set'] for t in a})==len({t['set'] for t in b})==1,'rosters differ')
        require(all(x['joined'] and not y['joined'] for x,y in zip(a,b)),'topology mismatch')
        result[key]=compare(a,b)
    early,late=held[1230:1270],held[1300:1340]
    require(len({v['set'] for v in early+late})==1 and equal(early,late),'intra-JVM roster changed')
    require(all(x['joined'] for x in early) and not any(x['joined'] for x in late),'intra-JVM split')
    result['sameJvm']=compare(early,late)
    for k in ('normal','held'):
        table=held if k=='held' else normal
        result['route_'+k]=compare(table[405:745],table[956:1076])
    for r in lanes:
        require(r['state'] in (0,1,2,4),'unfinished job')
        if r['state']:
            require(260<=r['step']<750 and r['joined'],'unleased lane')
        if r['concurrent']:
            require(r['state']==4 and r['different'] and r['concurrent']<=min(r['laneA'],r['laneB']),'bad overlap')
    left,right=normal[405:745],lanes[405:745]
    require(equal(left,right) and all(t['joined'] for t in left+right),'connected route mismatch')
    require(sum(r['concurrent']>0 for r in right)>0,'no simultaneous work')
    result['connected']=compare(left,right)
    result['controlSpread']=compare(held[405:745],left)
    result['lanesActive']=compare(normal[260:750],lanes[260:750])
    result['all']=compare(normal[:1519],lanes[:1519])
    result['after']=compare(normal[956:1076],lanes[956:1076])
    return result

if __name__=='__main__':
    print(json.dumps(run(),indent=2))
