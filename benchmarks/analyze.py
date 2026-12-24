"""Compare matched windows. 'plain' is a separate JVM, never pooled into the crossover."""
import csv, json, math, statistics as st
from pathlib import Path

root = Path(__file__).resolve().parent
def read(label):
    meta=json.loads((root/(label+'.json')).read_text())
    assert meta['verified'] and not {'authmod','dobbymod','worldedit'}.intersection(meta['loaded'])
    with (root/(label+'.csv')).open() as f:
        rows=[{k:v if k=='scene' else int(v) for k,v in r.items()} for r in csv.DictReader(f)]
    assert len(rows)==(576 if label=='plain' else 1728)
    assert all(r['step']==i and r['frame']==i%12 and 0<r['searchNs']<=r['ns'] for i,r in enumerate(rows))
    assert meta['end']==['[aheadbench] PASS '+str(sum(r['queries'] for r in rows))]
    assert all(r['queries']==(192 if r['scene'] in ('small','dense') else 2048) for r in rows)
    return meta,rows

def stats(rows):
    t=sorted(r['ns']/1e6 for r in rows)
    q=sorted(r['searchNs']/1e6 for r in rows)
    def pct(v,p):return v[math.ceil(len(v)*p)-1]
    calls=sum(r['queries'] for r in rows)
    applied=sum(r['applied'] for r in rows)
    assert all(0<=r['applied']<=r['queries'] for r in rows)
    return dict(ticks=len(t),calls=calls,mean=st.mean(t),median=st.median(t),p95=pct(t,.95),p99=pct(t,.99),
                max=max(t),over50=sum(x>50 for x in t),search=st.mean(q),searchMedian=st.median(q),
                searchP95=pct(q,.95),applied=applied,coverage=100*applied/calls,
                pending=sum(r['pending'] for r in rows),builds=sum(r['submitted'] for r in rows))

def paired(curr,ref,name):
    assert len(curr)==len(ref)==144
    result={}
    for k,prefix in [('ns','mspt'),('searchNs','search')]:
        groups=lambda data:[st.fmean(r[k] for r in data if r['round']==n) for n in range(12)]
        a,b=groups(curr),groups(ref)
        relative=[(x/y-1)*100 for x,y in zip(a,b)]
        result[prefix+'Vs'+name]=100*(st.fmean(a)/st.fmean(b)-1)
        result[prefix+'MedianVs'+name]=st.median(relative)
        result[prefix+'WinsVs'+name]=sum(x<0 for x in relative)
    return result

pm,plain=read('plain')
def analyze(label):
    tm,trial=read(label)
    assert pm['neo']==tm['neo'] and set(tm['loaded'])==set(pm['loaded'])|{'rnrahead'}
    assert all(tm['jars'][k]==v for k,v in pm['jars'].items() if k!='aheadbench.jar')
    if pm['jars']['aheadbench.jar']!=tm['jars']['aheadbench.jar']:
        # Separate packaging timestamps. Compare all uncompressed files, including metadata.
        entries=json.loads((root/'fixture-entries.json').read_text())
        assert entries['plain']==entries[label] and set(entries['plain'])=={
            'META-INF/neoforge.mods.toml','dev/rnr/ahead/bench/Benchmark.class'}
    summary=[]
    for scene in ('small','dense','busy','moving'):
        reference=[r for r in plain if r['scene']==scene]
        variants=[[r for r in trial if r['scene']==scene and r['mode']==i] for i in range(3)]
        signature=lambda rows:[(r['round'],r['frame'],r['queries'],r['visits']) for r in rows]
        assert len(reference)==144 and all(signature(rows)==signature(reference) for rows in variants)
        assert all(r['applied']==0 for r in reference+variants[0])
        for rows in variants:
            assert all(sum(r['slot']==s for r in rows)==48 for s in range(3))
        for rows,mode in zip([reference]+variants,['plain','stock','inline','async']):
            s=stats(rows)
            if mode in ('inline','async'):assert s['applied']>0
            row=dict(scene=scene,mode=mode,**s)
            for ref,name in [(variants[0],'Stock'),(variants[1],'Inline'),(reference,'Plain')]:
                row.update(paired(rows,ref,name))
            summary.append({k:round(x,5) if isinstance(x,float) else x for k,x in row.items()})
            print(scene,mode,*[round(row[k],3) for k in ('mean','median','p95','p99','search','searchMedian','coverage','builds','msptWinsVsStock','searchWinsVsStock')])
    with (root/(label+'-summary.csv')).open('w',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=list(summary[0]),lineterminator='\n')
        writer.writeheader()
        writer.writerows(summary)
    return trial

trials = [analyze(label) for label in ('trial','repeat')]
def combined(scene,mode):
    return [[r for r in trial if r['scene']==scene and r['mode']==mode and r['round']==n]
            for trial in trials for n in range(12)]

def compare(groups,ref,key):
    med=lambda g: st.median(r[key] for r in g)
    changes=[med(a)/med(b)-1 for a,b in zip(groups,ref)]
    return round(100*st.median(changes),3),sum(x<0 for x in changes)

with (root/'combined.csv').open('w',newline='') as f:
    writer=csv.writer(f,lineterminator='\n')
    writer.writerow(['scene','mode','ticks','calls','mean','median','p95','p99','max','over50','searchMedian',
                     'coverage','candidatesPerHit','builds','pending','pairedPctVsStock','winsVsStock',
                     'pairedPctVsInline','winsVsInline','pairedSearchPctVsStock','searchWinsVsStock'])
    for scene in ('small','dense','busy','moving'):
        stock,inline,worker=[combined(scene,i) for i in range(3)]
        for groups,mode in zip([stock,inline,worker],['stock','inline','async']):
            rows=[r for g in groups for r in g]
            assert len(groups)==24 and all(len(g)==12 for g in groups)
            s=stats(rows)
            count=sum(r['candidates'] for r in rows)
            candidates=round(count/s['applied'],2) if s['applied'] else ''
            row=[scene,mode,s['ticks'],s['calls'],*[round(s[k],4) for k in
                 ('mean','median','p95','p99','max','over50','searchMedian','coverage')],
                 candidates,s['builds'],s['pending'],*compare(groups,stock,'ns'),*compare(groups,inline,'ns'),
                 *compare(groups,stock,'searchNs')]
            writer.writerow(row)
            print(*row)
