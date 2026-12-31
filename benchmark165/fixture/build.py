"""Build the isolated experiment from the private, pinned alpha.68 early-arrival probe."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
BASE = 'a6c88e09846bf845039de5a8a8c959dc83b46c8497641ba5bfedaa18a4232d66'

def build(source, output, cp, javac):
    if hashlib.sha256(source.read_bytes()).hexdigest() != BASE:
        raise ValueError('unexpected base probe')
    with tempfile.TemporaryDirectory() as tmp:
        dest = Path(tmp)
        subprocess.run([javac, '-J-XX:ActiveProcessorCount=2', '-proc:none', '--release', '21',
                        '-encoding', 'UTF-8', '-classpath', str(source) + os.pathsep + cp,
                        '-d', dest, *sorted(ROOT.glob('*.java'))], check=True)
        changed = {p.relative_to(dest).as_posix():p.read_bytes() for p in dest.rglob('*.class')}
        expected = {f'bench105/{name}.class' for name in
                    ('Transit','Ocean','ContactRun','mixin/SceneSpan','mixin/MillSpan')}
        if changed.keys() != expected:
            raise ValueError('unexpected fixture classes')
        with ZipFile(source) as base, ZipFile(output, 'x') as out:
            for item in base.infolist():
                name = item.filename
                if name=='bench105.mixin.json':
                    cfg = json.loads(base.read(name))
                    cfg['server'] += ['SceneSpan','MillSpan']
                    out.writestr(item,json.dumps(cfg).encode())
                else:
                    out.writestr(item,changed.pop(name,base.read(name)))
            for name, data in sorted(changed.items()):
                out.writestr(ZipInfo(name),data,compress_type=ZIP_DEFLATED)
    print(hashlib.sha256(output.read_bytes()).hexdigest())

if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('base',type=Path)
    parser.add_argument('output',type=Path)
    parser.add_argument('--classpath',required=True,help='Java 21 NeoForge runtime and pinned mods including the embedded Sable Rapier JAR')
    parser.add_argument('--javac',default='javac')
    args=parser.parse_args()
    build(args.base,args.output,args.classpath,args.javac)
