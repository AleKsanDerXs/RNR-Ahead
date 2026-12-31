"""Rebuild the reader without compiling Regions. Match the original class debug line numbers."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

NS="dev.rnr.ahead.kernel"

def build_reader(classes,folder,grid):
    """The fallback server needs the same registry fix without any region hooks."""
    if hashlib.sha256(grid.read_bytes()).hexdigest()!="e40d67a874431925d502af88e85064883c67936cfd689033d7df560cffcf19e7":
        raise ValueError("unverified PowerGrid")
    jar=folder/"rnr-grid-reader-0.1.0.jar"
    metadata="""modLoader="javafml"
loaderVersion="[4,)"
license="All rights reserved"
[[mods]]
modId="rnrgridreader"
version="0.1.0"
displayName="RNR PowerGrid Reader"
[[dependencies.rnrgridreader]]
modId="powergrid"
type="required"
versionRange="[0.6.2]"
side="SERVER"
[[dependencies.rnrgridreader]]
modId="rnrregions"
type="incompatible"
versionRange="[0,)"
side="SERVER"
[[mixins]]
config="rnrgridreader.json"
"""
    with zipfile.ZipFile(jar,"x") as z:
        z.writestr(zipfile.ZipInfo("META-INF/neoforge.mods.toml"),metadata)
        z.writestr(zipfile.ZipInfo("rnrgridreader.json"),json.dumps(dict(required=True,
            package=NS+".compat",minVersion="0.8",compatibilityLevel="JAVA_21",
            injectors=dict(defaultRequire=1),server=["Circuit"])))
        for name in ("dev/rnr/powergrid/GridReader.class","dev/rnr/ahead/kernel/compat/Circuit.class"):
            data=(classes/name).read_bytes()
            if any(s in data for s in (b"bench105",b"tessellate",b"Controller",b"regionstudy")):
                raise ValueError(name)
            z.writestr(zipfile.ZipInfo(name),data)
    return jar


def build(javac, classpath, powergrid):
    root = Path(__file__).resolve().parent
    circuit = (root/"grid/Circuit.java").read_text(encoding="utf-8")
    location = circuit.index("@Mixin(")
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        # Preserve Resources.java:70 of the tested build in the class debug table.
        source = folder/"Resources.java"
        source.write_text(circuit[:location] + "\n" * (69 - circuit[:location].count("\n")) +
                          circuit[location:], encoding="utf-8")
        subprocess.run([javac, "-J-XX:ActiveProcessorCount=2", "--release", "21", "-proc:none",
                        "-encoding", "UTF-8", "-d", folder, "-classpath",
                        str(powergrid) + os.pathsep + classpath, source, root/"grid/GridReader.java"], check=True)
        jar = build_reader(folder, folder, powergrid)
        raw = jar.read_bytes()
        target = root/"mods"/jar.name
    digest = hashlib.sha256(raw).hexdigest()
    if digest != "5adcdd95199bd873c975ea5ef53e385518c746551c6b3aa3257f23a60b06d71a":
        raise ValueError("Unexpected reader digest " + digest)
    target.parent.mkdir(exist_ok=True)
    if target.exists() and target.read_bytes() != raw:
        raise ValueError("Different artifact already exists")
    if not target.exists():
        target.write_bytes(raw)
    print(digest, target.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--classpath", required=True)
    parser.add_argument("--powergrid", type=Path, required=True)
    build(**vars(parser.parse_args()))
