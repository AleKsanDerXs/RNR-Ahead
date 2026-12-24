"""Run on the private phase105 harness. No server connection or live-world writes."""
import csv,sys,json,subprocess,zipfile,re
from pathlib import Path
sys.path.insert(0,sys.argv[1])
import field
from field import c
dest=Path('benchmarks/learning')
runtime=Path("build/libs/rnr-ahead-0.1.0-alpha.1.jar")
import ctypes,threading,time
# System-wide logical processors. Process attribution uses OperatingSystemMXBean in the fixture.
def sample_cpu(stop,buffer):
    class Core(ctypes.Structure):
        _fields_=[(name,ctypes.c_longlong) for name in ('idle','kernel','user','dpc','interrupt')]+[('count',ctypes.c_ulong)]
    raw=(Core*256)()
    length=ctypes.c_ulong()
    last=None
    while not stop.is_set():
        if ctypes.windll.ntdll.NtQuerySystemInformation(8,raw,ctypes.sizeof(raw),ctypes.byref(length)):return
        now=[(v.idle,v.kernel+v.user) for v in raw[:length.value//ctypes.sizeof(Core)]]
        if last:
            loads=[max(0,min(100,round(100*(1-(i-j)/max(1,t-u)),2))) for (i,t),(j,u) in zip(now,last)]
            buffer.append([int(time.time()*1000),*loads])
        last=now
        stop.wait(1)

def run(label,wide):
    if not re.fullmatch('(control|learn|short|paced)[0-9]+',label):raise ValueError('run label')
    mode=label.rstrip('0123456789')
    assert mode in ('short','control','learn','paced')
    full=mode!='short'
    active=mode!='control'
    folder=c.r/'ahead-learning'/label
    folder.mkdir(parents=True,exist_ok=False)
    classes=folder/'classes'
    classes.mkdir()
    jar=folder/'terrainfield.jar'
    args=(c.r/'81/compile.args').read_text()
    args=args.replace('-classpath "','-classpath "'+runtime.resolve().as_posix()+';')
    (folder/'args').write_text(args)
    probe=Path('src/learning/java/bench105/Probe.java')
    subprocess.run([c.jdk/'javac.exe','-proc:none','-encoding','UTF-8','-d',classes,'@'+str(folder/'args'),str(Path(sys.argv[1])/'Pilot.java'),probe],check=True)
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr(zipfile.ZipInfo('META-INF/neoforge.mods.toml'),c.toml('terrainfield'))
        for f in sorted(classes.rglob('*.class')):
            z.writestr(zipfile.ZipInfo(f.relative_to(classes).as_posix()),f.read_bytes())
    print('artifacts',label,c.sha(jar),c.sha(runtime),flush=True)
    w=field.prepare('field' if full else 'short',folder,jar,add=[runtime])
    if wide:
        assert full and w.resolve().parent==folder.resolve()
        properties=w/'server.properties'
        assert not properties.is_symlink() and properties.stat().st_nlink==1
        with properties.open('a',encoding='ascii') as cfg:
            cfg.write('\nview-distance=10\nsimulation-distance=6\n')
    if full:
        assert len(list((w/'world/region').glob('*.mca')))==6
        data=json.loads((field.lab/'cost.json').read_text())
        atlas=[(x,z,sum(v for k,v in types.items() if k.startswith("create:"))) for x,z,types in data]
    else:
        if label!='short1':(w/'sites.txt').write_text('133 133\n')
        x,z=map(int,(w/'sites.txt').read_text().splitlines()[0].split())
        atlas=[(x-5,z-5,10),(x-5,z+2,12)] if label!="short1" else [(x+6,z+1,10),(x+6,z+2,12)]
    tsv=''.join(f'{x}\t{z}\t{weight}\n' for x,z,weight in atlas if weight)
    (w/'ahead-factories.tsv').write_text(tsv)
    flags=['-Drnrahead.chunks='+str(active).lower(),'-Drnrahead.learn='+str(mode in ('learn','short')).lower()]
    if wide:flags.append('-Xmx6g')
    stop=threading.Event()
    samples_cpu=[]
    watch=threading.Thread(target=sample_cpu,args=(stop,samples_cpu),daemon=True)
    watch.start()
    try:lines,got,m,proc=field.start(w,full,flags)
    finally:
        stop.set()
        watch.join(2)
    logs=[s.split('RNR Ahead factory ')[1] for s in lines if 'RNR Ahead factory waits=' in s]
    print('memory',logs,flush=True)
    notes=[l for l in lines if l.startswith('[field]')]
    print(label,proc.returncode,m['verified'],len(got),*notes[-5:],sep='\n',flush=True)
    if not (m['verified'] and proc.returncode==0 and any(l.startswith('[field] PASS') for l in notes) and any('All dimensions are saved' in s for s in lines)):
        for l in [s for s in lines if any(k in s for k in ('Mixin apply','InjectionError','FactoryRead','FactoryTick','Error:','Exception in thread','Caused by:','AssertionError','Probe.java','NoClassDefFoundError','Mixin apply failed','ChunkAhead','[Ff]ailure message','Pilot.java','IllegalStateException'))][-13:]:print(l[:220])
        raise RuntimeError('server trial failed')
    distances=(10,6) if wide else (4,4)
    properties=dict(line.split('=',1) for line in (w/'server.properties').read_text(encoding='latin1').splitlines() if '=' in line)
    assert tuple(int(properties[k]) for k in ('view-distance','simulation-distance'))==distances
    samples=[]
    for line in (w/'stalls.txt').read_text().splitlines():
        stamp,_,stack=line.partition(' ')
        samples.append((int(stamp),stack))
    rows=list(csv.DictReader((w/'ticks.csv').open()))
    assert rows and int(rows[-1]['live'])==0 and int(rows[-1]['fail'])==0
    assert sum(r['phase']=='1' for r in rows)==(2160 if full else 205)
    t0=int(rows[0]['wall'])
    tx=int(rows[-1]['wall'])+int(rows[-1]['ns'])/1e6
    with (dest/(label+'-cores.csv')).open('w',newline='') as f:
        csv.writer(f,lineterminator='\n').writerows([t-t0,*cores] for t,*cores in samples_cpu if t0+1000<=t<=tx)
    for r in rows:
        start=int(r.pop('wall'))
        stop=start+int(r['ns'])/1e6
        stacks=[s for t,s in samples if start<=t<stop]
        r.update(samples=len(stacks),wait=sum('managedBlock' in s and 'ServerChunkCache.getChunk' in s for s in stacks),
                 hints=sum('dev.rnr.ahead.ChunkAhead' in s for s in stacks))
    with (dest/(label+'.csv')).open('w',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]),lineterminator='\n')
        writer.writeheader()
        writer.writerows(rows)
    (dest/(label+'-threads.csv')).write_bytes((w/'cpu.csv').read_bytes())
    report=dict(memory=logs,verified=True,ids=len(got),saved=True,route=[l for l in notes if 'ready=' in l],jars=[c.sha(jar),c.sha(runtime)],
                atlas=c.sha(w/'ahead-factories.tsv'),sites=tsv.count('\n'),active=active,distances=distances)
    (dest/(label+'.json')).write_text(json.dumps(report,indent=2)+'\n')
if not __debug__:raise RuntimeError('assertions required')
wide=sys.argv[2]=='--prod-distance'
for label in sys.argv[3 if wide else 2:]:run(label,wide)
