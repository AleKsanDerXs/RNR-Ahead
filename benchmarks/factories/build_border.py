import sys,os,json,shutil,subprocess,tempfile,zipfile
from pathlib import Path
here=Path(sys.argv[1]).parent/'phase107'
sys.path.insert(0,str(here.parent/'phase105'))
import field
from field import c
home=c.r/'ahead-border'
home.mkdir(exist_ok=True)
fix=home/'rnr-cog-border-0.2.0-lab.jar'
probe=home/'edge107.jar'
def build():
    out=Path(tempfile.mkdtemp(dir=home,prefix='classes-'))
    subprocess.run([c.jdk/'javac.exe','-proc:none','-encoding','UTF-8','-d',out,'@'+str(c.r/'81/compile.args'),here/'BoundaryTest.java',*sorted(Path('src/boundary/java').rglob('*.java'))],check=True)
    with zipfile.ZipFile(fix,'w',zipfile.ZIP_DEFLATED) as z,zipfile.ZipFile(probe,'w',zipfile.ZIP_DEFLATED) as p:
        z.writestr('META-INF/neoforge.mods.toml',c.toml('rnr_cog_border')+'\n[[mixins]]\nconfig="borders107.mixins.json"\n')
        z.writestr('borders107.mixins.json',json.dumps(dict(required=True,minVersion='0.8',package='dev.rnr.borders.mixin',
                   compatibilityLevel='JAVA_21',injectors=dict(defaultRequire=1),server=['AccessScope','AddScope','CogMixin','BeltScope'])))
        p.writestr('META-INF/neoforge.mods.toml',c.toml('edge107'))
        for f in sorted(out.rglob('*.class')):(p if f.is_relative_to(out/'bench107') else z).write(f,f.relative_to(out))
    print('compiled',c.sha(fix),flush=True)
def run():
    w=field.prepare('short',home,probe,add=[fix])
    lines,got,m,proc=field.start(w,False,[])
    notes=[s for s in lines if s.startswith('[107]') or 'All dimensions are saved' in s]
    print(m['verified'],len(got),*notes,sep='\n',flush=True)
    if not (m['verified'] and not proc.returncode and (w/'ok.txt').exists() and any('All dimensions are saved' in s for s in notes)):
        print(*[s[:225] for s in lines if any(k in s for k in ('Caused by:','InjectionError','InvalidMixin','AssertionError','BoundaryTest.java','Mixin apply failed'))][-9:],sep='\n')
        sys.exit(1)
    Path('benchmarks/factories/border-test.txt').write_text(c.sha(fix)+'\n'+'\n'.join(s for s in notes if s.startswith('[107]'))+'\n')
build()
run()
