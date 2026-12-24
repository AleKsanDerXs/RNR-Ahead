import csv,math,statistics as st,json,sys,re
from pathlib import Path
base=Path(__file__).resolve().parent
for file in sorted(base.glob('*.json')):
 name=file.stem
 assert json.loads(file.read_text())['verified']
 rows=list(csv.DictReader(file.with_suffix('.csv').open()))
 def group(m):return [r for r in rows if r['mode']==str(m)]
 def sig(m):return [tuple(r[k] for k in 'round frame collisions nodes routeHash flowHash blocked'.split()) for r in group(m)]
 assert len(group(2))==len(group(0))==320 and sig(2)==sig(0)
 for m in [0,2]:
  g=group(m)
  t=sorted(int(r['ns'])/1e6 for r in g)
  print(name,m,*[round(x,4) for x in (st.mean(t),st.median(t),t[math.ceil(.95*len(t))-1],t[math.ceil(.99*len(t))-1],t[-1],sum(x>50 for x in t),max(int(r['flushNs']) for r in g)/1e6)])
  if m==2:print([sum(int(r.get(k,0)) for r in g) for k in ('collisionCalls','empty','pathCalls','walkable','fanCalls','open','lithiumHits')])
  if 'uptime' in g[0] and len(sys.argv)>1:
   world=Path((Path(sys.argv[1])/'ahead-bench'/(name+'.path')).read_text().strip())
   log=world/'pauses.log'
   if not log.exists():continue
   pause=[(float(s)*1000-int(ns)/1e6,float(s)*1000) for s,ns in re.findall(r'\[([.0-9]+)s\].*Safepoint .*Total: (\d+) ns',log.read_text(errors='replace'))]
   for r in sorted(g,key=lambda x:-int(x['ns']))[:4]:
    a=int(r['uptime']);b=a+int(r['ns'])/1e6
    if b-a>50:print('stall, pause, cpu, flush',*(round(v,3) for v in (b-a,sum(max(0,min(b,y)-max(a,x)) for x,y in pause),int(r['cpuNs'])/1e6,int(r['flushNs'])/1e6)))
