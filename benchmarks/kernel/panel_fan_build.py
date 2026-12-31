"""Steel Sky: separate fan compatibility and offline observations."""
import json
import os
import subprocess
import tempfile
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile,ZipInfo,ZIP_DEFLATED

ROOT=Path(__file__).resolve().parents[2]
MOD="rnr-fan-piles-0.1.0-alpha.1.jar"
PINS={
    "DnDesires-1.21.1-2.3a-BETA.jar":"d3f7f2384e8327c81671f2d48df15a0bba98ef04b727a430079cfc9145a7a379",
    "staaaaaaaaaaaack-neoforge-1.21.1-1.8.jar":"02ff3bf8aa1bc5410e4ef1d0a114f078f96831c0fa69da35587ca4683acb1e5d",
    "create-1.21.1-6.0.10.jar":"ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a",
    "stack-fan-fix-1.21.1-1.0.0.jar":"b85dd906ed2f51abee0660d4b50eb32afaac85e190c6aa9f724314d03a182007"}
META="""modLoader="javafml"
loaderVersion="[4,)"
license="All rights reserved"
[[mods]]
modId="rnr_fan_piles"
version="0.1.0-alpha.1"
displayName="RNR Fan Piles"
[[mixins]]
config="rnr-fan-piles.json"
"""
for name,version in [("minecraft","1.21.1"),("dndesires","2.3a-BETA"),
                     ("create","6.0.10"),("staaaaaaaaaaaack","1.21.1-1.8")]:
    META+=f'\n[[dependencies.rnr_fan_piles]]\nmodId="{name}"\ntype="required"\nversionRange="[{version}]"\nside="SERVER"\n'


def build(javac,classpath,mods):
    for name,digest in PINS.items():
        if sha256((mods/name).read_bytes()).hexdigest()!=digest:
            raise ValueError(name)
    extra=os.pathsep.join(str(mods/n) for n in PINS)
    with tempfile.TemporaryDirectory() as tmp:
        src=ROOT/"src/fan/java/dev/rnr/ahead/fan"
        subprocess.run([javac,"-proc:none","--release","21","-encoding","UTF-8","-d",tmp,
                        "-cp",extra+os.pathsep+classpath,src/"FanPiles.java",src/"mixin/IndustrialGravel.java"],check=True)
        files={p.relative_to(tmp).as_posix():p.read_bytes() for p in Path(tmp).rglob("*.class")}
    if set(files)!={"dev/rnr/ahead/fan/FanPiles.class","dev/rnr/ahead/fan/mixin/IndustrialGravel.class"}:
        raise ValueError("unexpected runtime class")
    if any(key in data for data in files.values() for key in [b"bench105",b"dev/rnr/ahead/kernel"]):
        raise ValueError("unexpected runtime dependency")
    files["META-INF/neoforge.mods.toml"]=META.encode()
    files["rnr-fan-piles.json"]=json.dumps(dict(required=True,package="dev.rnr.ahead.fan.mixin",
        minVersion="0.8",compatibilityLevel="JAVA_21",injectors=dict(defaultRequire=1),server=["IndustrialGravel"])).encode()
    out=BytesIO()
    with ZipFile(out,"w") as dst:
        for name,data in sorted(files.items()):
            dst.writestr(ZipInfo(name),data,compress_type=ZIP_DEFLATED)
    return out.getvalue()
