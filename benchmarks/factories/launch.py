import subprocess,sys,shutil,json,hashlib,zipfile,re
from pathlib import Path
sys.path.insert(0,sys.argv[1])
import field
from field import c
name=sys.argv[2]
if not __debug__ or name not in ('baseline','candidate','fixed','repeat','tuned'):
    raise ValueError('Expected a valid run name with assertions enabled')
dest=Path('benchmarks/factories')
dest.mkdir(exist_ok=True,parents=True)
folder=c.r/'ahead-field'/name
folder.mkdir(parents=True,exist_ok=False)
cl=folder/'classes'
cl.mkdir()
subprocess.run([c.jdk/'javac.exe','-proc:none','-encoding','UTF-8','-d',cl,'@'+str(c.r/'81/compile.args'),str(Path(sys.argv[1])/'Pilot.java'),'src/field/java/bench105/Probe.java'],check=True)
jar=folder/'terrainfield.jar'
with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
 z.writestr('META-INF/neoforge.mods.toml',c.toml('terrainfield'))
 for f in sorted(cl.rglob('*.class')): z.writestr(zipfile.ZipInfo(f.relative_to(cl).as_posix()),f.read_bytes())
runtime=Path('build/libs/rnr-ahead-0.1.0-alpha.1.jar')
if name=='repeat':
 def entries(path):
  with zipfile.ZipFile(path) as z:
   return {n:hashlib.sha256(z.read(n)).hexdigest() for n in sorted(z.namelist())}
 previous=folder.parent/'tuned/terrainfield.jar'
 proof=entries(jar)
 assert proof==entries(previous)
 (dest/'probes.txt').write_text(json.dumps(dict(jars=dict(tuned=c.sha(previous),repeat=c.sha(jar)),entries=proof),indent=2)+'\n')
print('artifacts',c.sha(jar),c.sha(runtime),flush=True)
guard=c.r/'107/rnr-cog-border-0.1.0-lab.jar'
if name=='candidate': assert c.sha(guard)=='ec52c11df727abe3ccda1e7202e7cb36c0ce3db70725c92161aa97ac15af69a9'
if name=='fixed':
 guard=c.r/'ahead-border/rnr-cog-border-0.2.0-lab.jar'
 assert c.sha(guard)==(dest/'border-test.txt').read_text().splitlines()[0]
w=field.prepare('field',folder,jar,add=[runtime,guard] if name in ('fixed','candidate') else [runtime])
neighbors=[]
if name=='tuned':
 # Reuse generated border chunks only. Never overlay the six restored production regions.
 basis=folder.parent/'baseline'
 info=json.loads((dest/'baseline.json').read_text())
 assert info['verified'] and info['saved']
 src=Path((basis/'field.path').read_text().strip())
 assert src.resolve().parent==basis.resolve()
 seed=lambda root: [line for line in (root/'server.properties').read_text().splitlines() if line.startswith('level-seed=')]
 assert seed(w)==seed(src) and seed(w)[-1].split('=',1)[1].strip()
 sites={(x//32,z//32) for _,x,z in field.pick()}
 region=w/'world/region'
 for path in sorted((src/'world/region').glob('r.*.*.mca')):
  _,a,b,_=path.name.split('.')
  if min(max(abs(int(a)-x),abs(int(b)-z)) for x,z in sites)!=1:continue
  target=region/path.name
  assert not target.exists()
  shutil.copyfile(path,target)
  assert c.sha(target)==c.sha(path)
  with target.open('rb') as f:
   header=f.read(4096)
  neighbors.append(dict(sha=c.sha(target),chunks=sum(int.from_bytes(header[i:i+4],'big')!=0 for i in range(0,4096,4))))
 assert len(neighbors)==9 and sum(n['chunks'] for n in neighbors)==1944,neighbors
 print('border files',len(neighbors),flush=True)
lines,got,m,proc=field.start(w,True,['-Drnr.cogBorder='+str(name in ('fixed','candidate')).lower(),'-Drnrahead.shadow=true','-Drnrahead.bench=true','-Drnrahead.terrain=true'])
notes=[l for l in lines if l.startswith('[field]')]
print('verified',m['verified'],len(got),proc.returncode,*notes[-17:],sep='\n')
if not (m['verified'] and proc.returncode==0 and '[field] PASS' in notes and any('All dimensions are saved' in s for s in lines)):
 for l in [s for s in lines if re.search('Caused by:|Error:|Exception in thread|[Mm]ixin apply failed|InvalidMixin|InjectionError|ModLoadingException|AssertionError|Probe.java|[Ff]ailure message',s)][-16:]: print(l[:220])
 sys.exit(1)
rows=(w/'ticks.csv').read_text().splitlines()[1:]
assert len(rows)==1296
(dest/(name+'.csv')).write_text('\n'.join(rows)+'\n')
(dest/(name+'.json')).write_text(json.dumps(dict(neighbors=neighbors,verified=True,ids=len(got),saved=True,notes=[s for s in notes if 'ready=' in s or 'border' in s],jars=[c.sha(jar),c.sha(runtime)]+([c.sha(guard)] if name in ('fixed','candidate') else []),regions=[n for n,_,_ in field.pick()]),indent=2)+'\n')
