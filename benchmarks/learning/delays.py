"""Extract coordinate-free stall evidence and on-disk footprint from a stopped local trial."""
from collections import Counter
from pathlib import Path
import csv,sys,re,json
out=Path(__file__).resolve().parent
for label in sys.argv[2:]:
    if not re.fullmatch('(learn|control|short|paced)[0-9]+',label):raise ValueError('run label')
    info=json.loads((out/(label+'.json')).read_text())
    assert info['verified'] and info['saved']
    folder=Path(sys.argv[1])/'ahead-learning'/label
    w=Path(next(folder.glob('*.path')).read_text().strip())
    assert w.resolve().parent==folder.resolve()
    def regions():
        files=list((w/'world/region').glob('*.mca'))
        chunks=0
        for f in files:
            with f.open('rb') as stream: header=stream.read(4096)
            chunks+=sum(header[i:i+4]!=b'\0'*4 for i in range(0,len(header),4))
        return len(files),chunks
    files,chunks=regions()
    pauses=[]
    for line in (w/'pauses.log').read_text(errors='replace').splitlines():
        m=re.search(r'\[([.0-9]+)s\].*Safepoint "([^"]+)".*Total: (\d+) ns',line)
        if m and re.search('G1|Collect|GC',m[2]):
            end=float(m[1])*1000
            pauses.append((end-int(m[3])/1e6,end))
    samples=[]
    for line in (w/'stalls.txt').read_text().splitlines():
        stamp,_,stack=line.partition(' ')
        samples.append((int(stamp),stack))
    def caller(stack):
        if 'managedBlock' in stack and 'ServerChunkCache.getChunk' in stack:
            if 'edn.stratodonut.drivebywire.WireCommonEvents.onNeighborNotify' in stack:return 'chunk/DriveByWire'
            for key in ('getExtraKineticsBlockPositions','BeltBlockEntity','WaterWheelBlockEntity','ChuteBlockEntity','updateNeighbourForOutputSignal','Pilot.move'):
                if key in stack:return 'chunk/'+key
            return 'chunk/other'
        if 'dev.rnr.ahead.ChunkAhead' in stack:return 'predictor'
        if 'Pilot.' in stack:return 'bot'
        if 'sable.' in stack:return 'Sable'
        return 'other'
    rows=list(csv.DictReader((w/'ticks.csv').open()))
    cases=[]
    gc=0
    for idx,r in enumerate(rows):
        wall=int(r['wall'])
        a=int(r['uptime'])
        duration=int(r['ns'])/1e6
        pause=sum(max(0,min(a+duration,y)-max(a,x)) for x,y in pauses)
        gc+=pause
        if duration<200:continue
        stacks=Counter(caller(s) for t,s in samples if wall<=t<wall+duration)
        primary,count=stacks.most_common(1)[0] if stacks else ('unknown',0)
        cases.append(dict(tick=idx,stage=int(r['stage']),phase=int(r['phase']),ms=round(duration,3),gc=round(pause,3),
                          primary=primary,count=count,total=stacks.total(),factory=int(r['factory']),ready=int(r['fReady']),motion=int(r['motion'])))
    results=dict(regions=files,chunks=chunks,gcMs=round(gc,3),slow=cases)
    (out/(label+'-delays.txt')).write_text(json.dumps(results,indent=2)+'\n')
    print(label,files,chunks,'GC',round(gc,1),'slow',len(cases))
    for item in sorted(cases,key=lambda i:-i['ms'])[:9]:print(*item.values())
