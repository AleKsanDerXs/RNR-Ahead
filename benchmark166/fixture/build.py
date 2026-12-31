"""Build the isolated experiment from the private, pinned Sable contact probe."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
BASE = 'dcc918a1b1e0c0c7acc648a352a5421b2e6ce644cf2bd02ea6a04bf4a1aebfe4'

def build(source, output, cp, javac, lanes):
    folder=ROOT/("lanes" if lanes else "link")
    if hashlib.sha256(source.read_bytes()).hexdigest() != BASE:
        raise ValueError('unexpected base probe')
    with tempfile.TemporaryDirectory() as tmp:
        dest = Path(tmp)
        subprocess.run([javac, '-J-XX:ActiveProcessorCount=2', '-proc:none', '--release', '21',
                        '-encoding', 'UTF-8', '-classpath', str(source) + os.pathsep + cp,
                        '-d', dest, ROOT/'Corridor.java', *sorted(folder.glob('*.java'))], check=True)
        changed = {p.relative_to(dest).as_posix():p.read_bytes() for p in dest.rglob('*.class')}
        mixins = ['BridgeTime','BridgeLink']
        names = ['Ocean','Corridor','Corridor$Chunks','Corridor$Cell']
        if lanes:
            mixins += ['BridgeSlice','BridgeMember','BridgeNetwork','BridgeWrapper']
            names += ['MillLanes','MillLanes$Lane','MillLanes$Group','MillLanes$Slice',
                      'MillLanes$Wrapper','MillLanes$Direct','MillLanes$Network']
        expected = {'bench105/'+k+'.class' for k in names} | {'bench105/mixin/'+k+'.class' for k in mixins}
        if changed.keys() != expected:
            raise ValueError('unexpected fixture classes')
        with ZipFile(source) as base, ZipFile(output, 'x') as out:
            for item in base.infolist():
                name = item.filename
                if name=='bench105.mixin.json':
                    cfg = json.loads(base.read(name))
                    cfg['server'] += mixins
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
    parser.add_argument('--lanes',action='store_true',help='Use the isolated two-factory experiment')
    args=parser.parse_args()
    build(args.base,args.output,args.classpath,args.javac,args.lanes)
