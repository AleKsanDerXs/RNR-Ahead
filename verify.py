"""Read-only verification of an offline server directory before a manual pilot."""
import argparse
import shlex
from pathlib import Path
import sys
import zipfile

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "benchmarks/kernel"))
from preflight import verify, sha


def require(ok, message):
    if not ok:
        raise ValueError(message)


def check(server, args):
    pins = {}
    for row in (ROOT / "SHA256SUMS").read_text(encoding="utf-8").splitlines():
        digest, name = row.split("  ", 1)
        require(name not in pins and len(digest) == 64, "invalid digest list")
        pins[name] = digest
        file = server / name
        require(file.is_file() and sha(file) == digest, "missing or changed " + name)
    kernel, = [k for k in pins if k.startswith("mods/rnr-regions-")]
    checked = verify(server, pins[kernel], backpacks=True, workers=6, islands=True)
    require(not (server / "hooks.jar").exists(), "move hooks.jar to the rollback directory")
    for path in (server / "mods").iterdir():
        if path.suffix.lower() != ".jar":
            continue
        with zipfile.ZipFile(path) as z:
            require(not any(s.startswith(("bench105/", "rnr/lab/")) for s in z.namelist()),
                    "unexpected bench or agent " + path.name)
            if any(s.startswith(("dev/rnr/ahead/nearest/", "dev/rnr/ahead/fan/")) for s in z.namelist()):
                require("mods/" + path.name in pins, "unexpected auxiliary mod " + path.name)
    lines = shlex.split(args.read_text(encoding="utf-8-sig"), comments=True, posix=True)
    expected = (ROOT / "pilot.args").read_text(encoding="utf-8").splitlines()
    flags = [x for x in lines if x.startswith(("-Drnr.regions", "-Drnr.nearest", "-Drnr.fanPiles", "-Dkernel.", "-Dlab105", "-Dwide105", "-Drnr.lab.", "-javaagent:"))]
    require(sorted(flags) == sorted(expected), "check expanded agent arguments and pilot flags")
    print(f"Checked {len(checked)} adapter pins, package and arguments. Review the rest of the modpack separately.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    parser.add_argument("expanded_args", type=Path)
    ns = parser.parse_args()
    try:
        check(ns.server, ns.expanded_args)
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile) as error:
        raise SystemExit(str(error))
