"""Durations and counts across all modes, including the first visit to each site."""
import csv,math,statistics as st
from pathlib import Path
base=Path(__file__).resolve().parent
values=[]
for file in sorted(base.glob('*.json')):
    with file.with_suffix('.csv').open() as f:
        data=[list(map(int,r)) for r in csv.reader(f)]
    with (base/(file.stem+'-latency.csv')).open() as f:
        lat=list(csv.DictReader(f))
    assert len(data)==len(lat)==1296
    for stage in (-1,0,1,2):
        group=[(r,l) for r,l in zip(data,lat) if stage<0 or r[0]==stage]
        ticks=sorted(r[7]/1e6 for r,l in group)
        def percentile(p):
            return ticks[math.ceil(len(ticks)*p)-1]
        result=dict(build=file.stem,stage=stage,ticks=len(ticks),median=st.median(ticks),mean=st.mean(ticks),
                    p95=percentile(.95),p99=percentile(.99),max=ticks[-1],over50=sum(x>50 for x in ticks),
                    over1000=sum(x>1000 for x in ticks),secondsInOver1000=sum(x for x in ticks if x>1000)/1000)
        for col in ['terrain','chunks','kineticWait','beltWait','physics','storage','gcMs']:
            result[col]=sum(float(l[col]) for _,l in group)
        values.append({k:round(v,4) if isinstance(v,float) else v for k,v in result.items()})
with (base/'stages.csv').open('w',newline='') as f:
    w=csv.DictWriter(f,fieldnames=list(values[0]),lineterminator='\n')
    w.writeheader()
    w.writerows(values)
