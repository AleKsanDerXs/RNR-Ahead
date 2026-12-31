"""Build the standalone, opt-in nearest-player extension from server sources only."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
from artifact import TESS, SABLE

JAR="rnr-nearest-0.1.0-alpha.1.jar"
PACKAGE="dev.rnr.ahead.nearest"
PINS={
    "rnrregions":("0.2.0-alpha.56","522170fe0ff1f89f56cef610e5bafe84138cb763ffb04aca38013ca71f6f05a2"),
    "sable_fast_paths":("1.0.4-rc1","7bcb7716e18ea44fa90ba7b8e8f2354bb75d634c9c12d327d5804c605780e8e2"),
    "sable":("2.0.6",SABLE),
    "tessellate":("1.2.13",TESS),
}


SPLIT_JAR="rnr-nearest-0.1.0-alpha.14.jar"
SPLIT_PINS={**PINS,"rnrregions":("0.2.0-alpha.68","b9e68b5f9b620f69283347bdaef0d35c652840761255f0065d3135d742d1b3b0")}


def build(javac,cp,runtime,tess,sable,fast,folder,*,split=False):
    pins=SPLIT_PINS if split else PINS
    name_jar=SPLIT_JAR if split else JAR
    version_mod="0.1.0-alpha.14" if split else "0.1.0-alpha.1"
    src=Path("src/nearest/java")
    sources=sorted(src.rglob("*.java"))
    assert {p.name for p in sources}=={"NearestControl.java","GroundSearch.java","GroundQuery.java"}
    deps=dict(rnrregions=runtime,tessellate=tess,sable=sable,sable_fast_paths=fast)
    for key,path in deps.items():
        if hashlib.sha256(path.read_bytes()).hexdigest()!=pins[key][1]:
            raise ValueError("unexpected dependency "+key)
    metadata=f'''modLoader="javafml"
loaderVersion="[4,)"
license="All rights reserved"
[[mods]]
modId="rnrnearest"
version="{version_mod}"
displayName="RNR Ahead Nearest"
[[mixins]]
config="rnrnearest.mixins.json"
'''
    for key,version in {"minecraft":"1.21.1","neoforge":"21.1,21.2",**{k:v for k,(v,_) in pins.items()}}.items():
        allowed=f"[{version}]" if key!="neoforge" else f"[{version})"
        metadata+=f'[[dependencies.rnrnearest]]\nmodId="{key}"\ntype="required"\nversionRange="{allowed}"\nordering="AFTER"\nside="SERVER"\n'
    spec=dict(required=True,package=PACKAGE+".mixin",minVersion="0.8",compatibilityLevel="JAVA_21",
              injectors=dict(defaultRequire=1),server=["GroundQuery"])
    folder.mkdir(exist_ok=True,parents=True)
    with TemporaryDirectory(dir=folder) as tmp:
        dest=Path(tmp)
        subprocess.run([javac,"--release","21","-proc:none","-encoding","UTF-8","-d",dest,
                        "-classpath",os.pathsep.join(map(str,[*deps.values(),cp])),*sources],check=True)
        with ZipFile(dest/name_jar,"x") as z:
            def add(name,data):
                z.writestr(ZipInfo(name),data,compress_type=ZIP_DEFLATED)
            add("META-INF/neoforge.mods.toml",metadata)
            add("rnrnearest.mixins.json",json.dumps(spec,sort_keys=True))
            add("rnr-nearest.properties","".join(f"{k}={s}\n" for k,(_,s) in pins.items()))
            for f in sorted(dest.rglob("*.class")):
                name=f.relative_to(dest).as_posix()
                data=f.read_bytes()
                if not name.startswith(PACKAGE.replace(".","/")+"/") or any(
                        bad in data for bad in (b"bench105",b"regionstudy",b"kernel.lab",b"halt",b"sites.txt")):
                    raise ValueError(name)
                add(name,data)
        raw=(dest/name_jar).read_bytes()
    jar=folder/name_jar
    if jar.exists() and jar.read_bytes()!=raw:raise FileExistsError(jar)
    if not jar.exists():jar.write_bytes(raw)
    return jar,hashlib.sha256(raw).hexdigest()
