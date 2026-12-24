import sys,os,re,shutil,tempfile,json,zipfile,subprocess,hashlib
from pathlib import Path
sys.path.insert(0,str(Path(sys.argv[1])/'phase105'))
import field
from field import c,pack
if not __debug__ or sys.argv[2] not in ('sample','steady','confirm'):
 raise ValueError("Expect a fresh sample, steady or confirm trial with assertions enabled")
base=c.r/'ahead-bench'
base.mkdir(exist_ok=True)
w=Path(tempfile.mkdtemp(dir=base,prefix='world-'))
label=sys.argv[2]
assert not (base/(label+'.path')).exists()
(base/(label+'.path')).write_text(str(w))
print('WORLD',w.name,flush=True)
source=Path((pack.lab/'template.path').read_text().strip())
shutil.copytree(source/'libraries',w/'libraries')
shutil.copyfile(source/'eula.txt',w/'eula.txt')
(w/'server.properties').write_text('''server-port=0
server-ip=127.0.0.1
enable-rcon=false
enable-query=false
online-mode=true
max-players=1
level-seed=81234199
level-type=minecraft:flat
generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":3}],"biome":"minecraft:plains","structures":{"structures":{}}}
generate-structures=false
view-distance=4
simulation-distance=4
difficulty=peaceful
''')
mods=w/'mods'
mods.mkdir()
if label!='terrainPlain':
 artifact=Path('build/libs/rnr-ahead-0.1.0-alpha.1.jar').resolve()
 print('runtime',c.sha(artifact))
 shutil.copyfile(artifact,mods/artifact.name)
shutil.copyfile(Path("build/test-fixtures/aheadbench-0.1.0-alpha.1.jar"),mods/'aheadbench.jar')
print('fixture',c.sha(mods/'aheadbench.jar'),flush=True)
cur=Path((pack.lab/'current.path').read_text().strip())
proof=json.loads((Path(sys.argv[1])/'phase97/current.json').read_text())['jars']
for name in ['create-1.21.1-6.0.10.jar','sable-neoforge-1.21.1-2.0.6.jar','create-aeronautics-bundled-1.21.1-1.3.2.jar']:
 assert c.sha(cur/'mods'/name)==proof[name]
 shutil.copyfile(cur/'mods'/name,mods/name)
li=next(cur.glob("mods/lithium-neoforge-*.jar"))
assert c.sha(li)==proof[li.name]
shutil.copyfile(li,mods/li.name)
lines,got,m,proc=field.start(w,False,['-Drnrahead.shadow=true','-Drnrahead.bench=true','-Drnrahead.terrainTest=true','-Drnrahead.terrain=true','-Xlog:gc,safepoint:file=pauses.log:uptime,level,tags'])
print('loaded',sorted(got),'verified',m['verified'],'exit',proc.returncode)
for l in [s for s in lines if re.search(r'AssertionError|Exception:|aheadbench|Terrain|\[aheadbench\] FAIL|RNR Ahead|All dimensions are saved|Caused by:|Error:|Exception in thread|[Mm]ixin apply failed|InvalidMixin|InjectionError|ModLoadingException',s)][-18:]: print(l[:235])
assert not proc.returncode and m['verified'] and got==({'rnrahead'} if label!='terrainPlain' else set())|{'minecraft','neoforge','aheadbench','create','flywheel','ponder','sable','sablecompanion','veil','aeronautics','aeronautics_bundled','offroad','simulated','lithium'}
assert any('All dimensions are saved' in l for l in lines)
assert any('[aheadbench] PASS' in s for s in lines)
assert any('[aheadbench] partial=' in s for s in lines)
import csv
rows=list(csv.DictReader((w/'measure.csv').open()))
assert len(rows)==736
a=[r for r in rows if r['mode']=='2']
b=[r for r in rows if r['mode']=='0']
sig=lambda data:[(r['round'],r['frame'],r['collisions'],r['nodes'],r['routeHash'],r['flowHash'],r['blocked']) for r in data]
assert len(a)==len(b)==320 and sig(a)==sig(b)
print('shape checks',sum(int(r['empty']) for r in a),sum(int(r['walkable']) for r in a))

dest=Path('benchmarks/factories/shapes')
dest.mkdir(parents=True,exist_ok=True)
shutil.copyfile(w/'measure.csv',dest/(label+'.csv'))
versions=next(w.rglob('win_args.txt')).parent.name
(dest/(label+'.json')).write_text(json.dumps(dict(loaded=sorted(got),neo=versions,jars=m['jars'],verified=m['verified'],end=[s for s in lines if s.startswith(('[aheadbench] PASS','[aheadbench] partial='))]),indent=2))
import collections
traces=collections.Counter([' '.join('.'.join(c.split('.')[-2:]) for c in l.split()[1:17]) for l in (w/'stalls.txt').read_text().splitlines() if int(l.split()[0])>=0])
for s,n in traces.most_common(3):print(n,s)
print('PASS',label,versions)
