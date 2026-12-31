"""Build with JDK 21 and a mapped NeoForge 21.1 Minecraft classpath."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

PINS = {
    "sable": "2bd5723181c476101591228d8a46ee38205d236cddfcd735066bd77a156ea032",
    "sable_fast_paths": "7bcb7716e18ea44fa90ba7b8e8f2354bb75d634c9c12d327d5804c605780e8e2",
    "skein": "2a64a32ff65442397273d4007ff66e4f6d36872d306c9c1eb0061ec40df61d16",
}
VERSION = "0.1.0-alpha.4"
META = f'''modLoader="javafml"
loaderVersion="[4,)"
license="All rights reserved"
[[mods]]
modId="rnrnearest"
version="{VERSION}"
displayName="RNR Ahead Nearest (Skein)"
[[mixins]]
config="rnrnearest.mixins.json"
[[dependencies.rnrnearest]]
modId="minecraft"
type="required"
versionRange="[1.21.1]"
ordering="NONE"
side="SERVER"
[[dependencies.rnrnearest]]
modId="neoforge"
type="required"
versionRange="[21.1,21.2)"
ordering="NONE"
side="SERVER"
'''
MIXINS = dict(required=True, package="dev.rnr.ahead.nearest.mixin", minVersion="0.8",
              compatibilityLevel="JAVA_21", injectors=dict(defaultRequire=1), server=["GroundQuery"])


def build(javac, classpath, sable, fast, skein):
    for name, file in zip(PINS, [sable, fast, skein]):
        if hashlib.sha256(file.read_bytes()).hexdigest() != PINS[name]:
            raise ValueError("Unexpected dependency " + name)
    root = Path(__file__).resolve().parent
    target = root / "mods" / f"rnr-nearest-{VERSION}-skein.jar"
    target.parent.mkdir(exist_ok=True)
    sources = sorted((root / "src").rglob("*.java"))
    if sorted(p.name for p in sources) != ["GroundQuery.java", "GroundSearch.java", "NearestControl.java"]:
        raise ValueError("Unexpected source set")
    with tempfile.TemporaryDirectory() as tmp:
        dest = Path(tmp)
        subprocess.run([javac, "-J-XX:ActiveProcessorCount=2", "--release", "21", "-proc:none",
                        "-encoding", "UTF-8", "-d", dest, "-classpath",
                        os.pathsep.join(map(str, [sable, fast, classpath])), *sources], check=True)
        jar = dest / target.name
        with ZipFile(jar, "x") as z:
            def add(name, data):
                z.writestr(ZipInfo(name), data, compress_type=ZIP_DEFLATED)
            add("META-INF/neoforge.mods.toml", META)
            add("rnrnearest.mixins.json", json.dumps(MIXINS, sort_keys=True))
            add("rnr-nearest.properties", "".join(f"{k}={v}\n" for k, v in PINS.items()))
            for file in sorted(dest.rglob("*.class")):
                name = file.relative_to(dest).as_posix()
                data = file.read_bytes()
                if not name.startswith("dev/rnr/ahead/nearest/") or any(
                        s in data for s in (b"bench105", b"regionstudy", b"dev/rnr/ahead/kernel", b"org/texboobcat")):
                    raise ValueError(name)
                add(name, data)
        raw = jar.read_bytes()
    if target.exists() and target.read_bytes() != raw:
        raise ValueError("Different artifact already exists")
    if not target.exists():
        target.write_bytes(raw)
    print(hashlib.sha256(raw).hexdigest(), target.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--classpath", required=True)
    for flag in ("--sable", "--fast", "--skein"):
        parser.add_argument(flag, type=Path, required=True)
    build(**vars(parser.parse_args()))
