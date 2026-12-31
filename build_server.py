"""Compile the three server mods against an existing NeoForge 1.21.1 development classpath."""
from pathlib import Path
import argparse
import hashlib
import os
import sys

root = Path(__file__).resolve().parent
os.chdir(root)
sys.path.insert(0, str(root / "benchmarks/kernel"))
import artifact
import panel_fan_build as fan
import nearest_artifact as near

if not __debug__:
    raise SystemExit("Run with assertions enabled")
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("mods", type=Path)
parser.add_argument("classpath", type=Path, help="UTF-8 file with one absolute classpath entry per line")
parser.add_argument("output", type=Path)
parser.add_argument("--javac", type=Path, required=True, help="Full path to javac in JDK 21")
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=False)
cp = os.pathsep.join(args.classpath.read_text(encoding="utf-8-sig").splitlines())
checks = {Path(name).name: digest for digest,name in
          (r.split("  ",1) for r in (root/"SHA256SUMS").read_text().splitlines())}
tess = args.mods / "tessellate-neoforge-1.2.13.jar"
runtime = artifact.build(args.javac, cp, args.output, tess, args.mods, checks, True,
                         backpacks=True, ground=True, islands=True)
nearest, _ = near.build(args.javac, cp, runtime, tess, args.mods / "sable-neoforge-1.21.1-2.0.6.jar",
                        args.mods / "sable-fast-paths-1.21.1-1.0.4-rc1.jar", args.output, split=True)
piles = args.output / fan.MOD
piles.write_bytes(fan.build(args.javac, cp, args.mods))
for path in (runtime, nearest, piles):
    if hashlib.sha256(path.read_bytes()).hexdigest() != checks[path.name]:
        raise SystemExit(f"Unexpected bytes in {path.name}")
    print(path.name, "OK")
