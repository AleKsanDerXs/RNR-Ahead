"""Summarize field trials from numeric tick records. Python 3.10+, assertions enabled."""
import csv,json,math,statistics as st
from pathlib import Path
root=Path(__file__).resolve().parent
if not __debug__: raise RuntimeError("Enable assertions")
names='stage round slot frame mode ms uptime ns cpu alloc flush box empty path walk fan open builds change pending capture lithium skipped detailed saturated deferred partial slice rejected internal noMask occupied airPalette liveSection'.split()
modes=['stock','audit','active']
def median(rows,k):return st.median(r[k] for r in rows)
def sumof(rows,k):return sum(r[k] for r in rows)
def report(label):
    info=json.loads((root/(label+'.json')).read_text())
    assert info['verified'] and info['saved'] and len([note for note in info['notes'] if 'ready=' in note])==3
    with (root/(label+'.csv')).open() as f:
        data=[]
        for i,line in enumerate(csv.reader(f)):
            assert len(line) in (21,29,len(names))
            r=dict(zip(names,list(map(int,line))+[0]*(len(names)-len(line))))
            assert (r['stage'],r['round'],r['slot'],r['frame'])==(i//432,i//72%6,i//24%3,i%24)
            assert r['ns']>=r['flush'] and 0<=r['empty']<=r['box'] and 0<=r['skipped']<=r['lithium']
            if len(line)==len(names):
                assert r['internal']==r['noMask']+r['occupied']+r['empty']+r['skipped']
            r['time']=r['ns']/1e6
            data.append(r)
    assert len(data)==1296
    with (root/(label+'-latency.csv')).open() as f:
        for i,(r,line) in enumerate(zip(data,csv.DictReader(f),strict=True)):
            assert int(line['index'])==i
            r.update({k:float(v) for k,v in line.items() if k!='index'})
    def group(mode):return [r for r in data if r['mode']==mode]
    ctrl=group(0)
    def windows(rows):
        return [[r for r in rows if r['stage']==s and r['round']==n] for s in range(3) for n in range(6)]
    rows=[]
    for m,name in enumerate(modes):
        g=group(m)
        assert len(g)==432 and all(len(w)==24 for w in windows(g))
        assert all(sum(r['slot']==s for r in g)==144 for s in range(3))
        delta=[100*(median(a,'time')/median(b,'time')-1) for a,b in zip(windows(g),windows(ctrl))]
        t=sorted(r['time'] for r in g)
        q=lambda p:t[math.ceil(len(t)*p)-1]
        result=dict(build=label,mode=name,ticks=len(t),mean=st.mean(t),median=st.median(t),p95=q(.95),p99=q(.99),maximum=max(t),
                    over50=sum(x>50 for x in t),over100=sum(x>100 for x in t),pairedPct=st.median(delta),wins=sum(x<0 for x in delta),
                    cpuMs=median(g,'cpu')/1e6,allocKiB=median(g,'alloc')/1024,flushUs=median(g,'flush')/1e3,maxFlushMs=max(r['flush'] for r in g)/1e6)
        # Secondary diagnostic only. Preserve all GC overlap in the primary MSPT statistics.
        adjusted=sorted(r['time']-r['gcMs'] for r in g)
        result['p99MinusGcMs']=adjusted[math.ceil(.99*len(adjusted))-1]
        result['over50MinusGc']=sum(x>50 for x in adjusted)
        result['meanFlushUs']=st.mean(r['flush'] for r in g)/1e3
        for k in names[11:]+['safepointMs','gcMs','terrain','storage','physics','chunks','threads','create','entities','other','kineticWait','beltWait']:
            result[k]=sumof(g,k)
        rows.append({k:round(v,4) if isinstance(v,float) else v for k,v in result.items()})
        print(name,*(round(result[k],3) for k in ('mean','median','p95','p99','over50','over100','pairedPct','wins','cpuMs','flushUs','maxFlushMs','gcMs')))
        if m==2:print('coverage',*(k+'='+str(result[k]) for k in names[11:]))
        if m!=1:
            print('worst (ms, cpu, GC, flush, samples)',[(round(r['time']),round(r['cpu']/1e6),round(r['gcMs']),round(r['flush']/1e6,2),max(['terrain','storage','physics','chunks','threads','create','entities','other'],key=r.get) if any(r[k] for k in ['terrain','storage','physics','chunks','threads','create','entities','other']) else '-') for r in sorted(g,key=lambda r:-r['ns'])[:5]])
    t=sorted(r['time'] for r in data)
    print('entire run',*[round(x,3) for x in (st.mean(t),st.median(t),t[math.ceil(.95*len(t))-1],t[math.ceil(.99*len(t))-1],t[-1])],
          'over50',sum(x>50 for x in t),'over1000',sum(x>1000 for x in t),'kineticWait',sumof(data,'kineticWait'),
          'ticksWithKinetic',sum(r['kineticWait']>0 for r in data))
    return rows
# All factory trials use identical sites and the same bot route.
info={p.stem:json.loads(p.read_text()) for p in root.glob('*.json')}
for name,meta in info.items():
    assert meta['regions']==info['baseline']['regions']
    assert [x for x in meta['notes'] if 'ready=' in x]==[x for x in info['baseline']['notes'] if 'ready=' in x]
    assert meta['ids']==(294 if name in ('candidate','fixed') else 293)
if 'repeat' in info:
    # Probe ZIP timestamps vary. Compare runtime hashes and bind each probe to the entry-by-entry check.
    probes=json.loads((root/'probes.txt').read_text())
    assert all(info[k]['jars'][0]==probes['jars'][k] for k in ('tuned','repeat'))
    assert len(probes['entries'])==3 and info['repeat']['jars'][1:]==info['tuned']['jars'][1:]
    assert not info['repeat']['neighbors']
    assert len(info['tuned']['neighbors'])==9 and sum(f['chunks'] for f in info['tuned']['neighbors'])==1944
summary=[]
for f in sorted(root.glob('*.json')):
    print(f.stem)
    summary.extend(report(f.stem))
with (root/'summary.csv').open('w',newline='') as f:
    writer=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator='\n')
    writer.writeheader()
    writer.writerows(summary)
