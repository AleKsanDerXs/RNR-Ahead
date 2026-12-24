"""Run on the private phase105 harness. No server connection or live-world writes."""
import csv,sys,json,subprocess,zipfile,hashlib
from pathlib import Path
sys.path.insert(0,sys.argv[1])
import field
from field import c
dest=Path('benchmarks/chunks')
runtime=Path("build/libs/rnr-ahead-0.1.0-alpha.1.jar")
def run(label):
    mode=label.rstrip('0123456789')
    assert mode in ('short','control','ahead','border','paced')
    full=mode!='short'
    active=mode!='control'
    folder=c.r/'ahead-chunks'/label
    folder.mkdir(parents=True,exist_ok=False)
    classes=folder/'classes'
    classes.mkdir()
    jar=folder/'terrainfield.jar'
    args=(c.r/'81/compile.args').read_text()
    args=args.replace('-classpath "','-classpath "'+runtime.resolve().as_posix()+';')
    (folder/'args').write_text(args)
    probe=Path('src/chunkbench/java/bench105/Probe.java')
    if not full:
        content=probe.read_text()
        if label=='short4':content=content.replace('full?180:35','full?180:125')
        content=content.replace('"missing predictions"','"missing predictions "+Arrays.toString(stats)+" radius="+s.getPlayerList().getViewDistance()')
        probe=folder/'Probe.java'
        probe.write_text(content)
    subprocess.run([c.jdk/'javac.exe','-proc:none','-encoding','UTF-8','-d',classes,'@'+str(folder/'args'),str(Path(sys.argv[1])/'Pilot.java'),probe],check=True)
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr(zipfile.ZipInfo('META-INF/neoforge.mods.toml'),c.toml('terrainfield'))
        for f in sorted(classes.rglob('*.class')):
            z.writestr(zipfile.ZipInfo(f.relative_to(classes).as_posix()),f.read_bytes())
    print('artifacts',label,c.sha(jar),c.sha(runtime),flush=True)
    w=field.prepare('field' if full else 'short',folder,jar,add=[runtime])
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
    lines,got,m,proc=field.start(w,full,['-Drnrahead.chunks='+str(active).lower()])
    notes=[l for l in lines if l.startswith('[field]')]
    print(label,proc.returncode,m['verified'],len(got),*notes[-5:],sep='\n',flush=True)
    if not (m['verified'] and proc.returncode==0 and any(l.startswith('[field] PASS') for l in notes) and any('All dimensions are saved' in s for s in lines)):
        for l in [s for s in lines if any(k in s for k in ('Exception in thread','Caused by:','AssertionError','Probe.java','NoClassDefFoundError','Mixin apply failed','ChunkAhead','[Ff]ailure message','Pilot.java','IllegalStateException'))][-13:]:print(l[:220])
        raise RuntimeError('server trial failed')
    samples=[]
    for line in (w/'stalls.txt').read_text().splitlines():
        stamp,_,stack=line.partition(' ')
        samples.append((int(stamp),stack))
    rows=list(csv.DictReader((w/'ticks.csv').open()))
    assert rows and int(rows[-1]['live'])==0 and int(rows[-1]['fail'])==0
    assert sum(r['phase']=='1' for r in rows)==(1296 if full else 40)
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
    report=dict(verified=True,ids=len(got),saved=True,route=[l for l in notes if 'ready=' in l],jars=[c.sha(jar),c.sha(runtime)],
                atlas=c.sha(w/'ahead-factories.tsv'),sites=tsv.count('\n'),active=active)
    (dest/(label+'.json')).write_text(json.dumps(report,indent=2)+'\n')
if not __debug__:raise RuntimeError('assertions required')
for label in sys.argv[2:]:run(label)
