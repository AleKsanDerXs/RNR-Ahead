"""Offline preflight, before NeoForge applies required mixins. Requires trusted runtime SHA-256."""
import argparse
import hashlib
import json
from pathlib import Path
import tomllib
import zipfile
from artifact import VERSIONS, BACKPACKS, DELIVERY, SABLE, recognized_versions

def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream,'sha256').hexdigest()

# A config mismatch must fail before any mod starts workers or installs callbacks.
def check_config(path,workers=5):
    if workers not in (5,6):raise ValueError('unsupported worker count')
    with path.open(encoding="utf-8-sig") as stream:
        config=tomllib.loads(stream.read())
    required={
        "regions":dict(enabled=True, parallelTicking=False, asyncRegionLoops=False, adaptiveThrottling=False,
                       parallelNaturalSpawning=False, scopedBlockEntityTicking=True, threadLocalRandom=True,
                       shardEntityStorage=True, workerThreads=workers),
        # Vinery reads the seat block even if its chunk is absent from a worker snapshot.
        "compatibility":dict(reportEndpoint="", rulesEndpoint="",
                             mainThreadEntities=["creaturefeature:toadstool", "vinery:chair"]),
    }
    # NeoForge materializes defaults on first exit. Accept omitted fields only for
    # these defaults of the pinned 1.2.13 jar.
    defaults={
        "regions":dict(scopedEntityTicking=True, scopedScheduledTicks=True, scopedBlockEvents=True,
                       directWorkerChunkReads=True, sectionShift=2, mergeRadius=2),
        "compatibility":dict(serializeEntityTicks=False, forceSerialMods=[]),
    }
    for section, fields in required.items():
        values=config.get(section)
        if not isinstance(values,dict):
            raise ValueError(f"missing config table: {section}")
        for key, wanted in (fields | defaults[section]).items():
            actual=values.get(key,defaults[section].get(key))
            if type(actual) is not type(wanted) or actual != wanted:
                raise ValueError(f"unsupported Tessellate config: {section}.{key}")


def verify_dispatch(lines,candidate=True):
    failed=[line for line in lines if '[dispatch]' in line.lower() and any(
        tag in line.lower() for tag in ('unchanged','failed','exception','error'))]
    if failed:raise RuntimeError('Dispatch transformation failed: '+failed[0][:200])
    if candidate and lines.count('[dispatch] optimized bound')!=1:
        raise RuntimeError('missing optimized bound evidence')


SPATIAL_SHA="dbbdbab406b9b65193e9c0ecc68956d4761c0fc473434065cb6fee3179dfeb3d"


def check_runtime(archive, *, islands, small, diagnostic):
    names=archive.namelist()
    entries=set(names)
    if len(entries)!=len(names):raise ValueError("duplicate runtime entry")
    meta=tomllib.loads(archive.read("META-INF/neoforge.mods.toml").decode("utf-8-sig"))
    version,=(m["version"] for m in meta["mods"] if m["modId"]=="rnrregions")
    markers={n for n in entries if n.startswith("rnr-") and n.endswith(".marker")}
    if any(archive.read(n)!=version.encode() for n in markers):
        raise ValueError("runtime marker version mismatch")
    configs={m["config"] for m in meta.get("mixins",[])}
    enabled=set()
    for path in configs:
        config=json.loads(archive.read(path))
        if config.get("required") is not True:raise ValueError("optional runtime mixin group")
        for mixin in config.get("server",[]):
            entry=config["package"].replace(".","/")+"/"+mixin+".class"
            if entry not in entries:raise ValueError("missing runtime mixin "+mixin)
            enabled.add(entry)
    compat="dev/rnr/ahead/kernel/compat/"
    if not small and version=="0.2.0-alpha.47":
        raise ValueError("invalid Drive By Wire injection count")
    if version in recognized_versions(50) and (not small or islands or compat+"BackpackRestore.class" in enabled):
        guard=compat+"BackpackSave.class"
        if guard not in enabled or not all(target in archive.read(guard) for target in
                (b"saveEverything(ZZZ)Z",b"saveAllChunks(ZZZ)Z",b"beforeSave",b"afterSave")):
            raise ValueError("incomplete player and world save guard")
    if not small and version in recognized_versions(49):
        arena=("ExpeditionFence","GuardFence","ArenaFence","StructureFence","ScenarioFence",
               "ArenaView","LifeView","Resources","PlayerEvents","Intro")
        if (not all(compat+name+".class" in enabled for name in arena) or
                not all("dev/rnr/ahead/kernel/"+name+".class" in entries
                        for name in ("ArenaBridge","ArenaBridge$IdleChecks","RegionAdmission"))):
            raise ValueError("incomplete expedition guard")
    if not small and version in recognized_versions(48):
        if compat+"WireRestore.class" not in enabled or "dev/rnr/ahead/kernel/KineticHandoff.class" not in entries:
            raise ValueError("incomplete wire restore adapter")
    if not small and version in recognized_versions(46):
        if compat+"WireMap.class" not in enabled or "dev/rnr/ahead/kernel/WireChannels.class" not in entries:
            raise ValueError("incomplete atomic wire channel adapter")
    spawn={"dev/rnr/ahead/kernel/mixin/"+k+".class" for k in ("SpawnCaps","SpawnDispatch")}
    if (not small and "rnr-sable-islands.marker" in markers and version in recognized_versions(45)) or (
            spawn & enabled or "rnr-owner-spawn.marker" in markers):
        if small or not spawn<=enabled or not {"rnr-owner-spawn.marker","rnr-sable-islands.marker"}<=markers:
            raise ValueError("incomplete regional spawn adapter")
        if "dev/rnr/ahead/kernel/SpawnPlan.class" not in entries:
            raise ValueError("missing spawn ledger")
    if not diagnostic and (markers & {"rnr-radar-delivery.marker","rnr-sable-radar.marker"} or
                           any(compat+m+".class" in enabled for m in DELIVERY)):
        raise ValueError("experimental Radar delivery requires an isolated diagnostic fixture")
    if islands or "rnr-sable-islands.marker" in markers:
        if not {"rnr-sable-islands.marker","rnr-sable-ground.marker"}<=markers:
            raise ValueError("missing Sable island marker")
        if ("rnr-ship-change.marker" in markers or version in recognized_versions(41)) and (
                "rnr-ship-change.marker" not in markers or
                not all(compat+m+".class" in enabled for m in
                        ("ShipChangeGuard","ShipGuard","ShipAllocation","ShipRemoval","ShipQuery","ShipMotionGuard"))):
            raise ValueError("incomplete Sable change guard")
        if not small and ("rnr-ship-links.marker" not in markers or
                          not all(compat+m+".class" in enabled for m in
                                  ("SwivelLink","WinchLink","RecipeTicker","ShipDispatch","ShipQuery"))):
            raise ValueError("unsafe full island runtime without Sable link owners")
        return True
    return False


def verify(root, expected, small=False, *, backpacks=False,workers=5,islands=False,fixture_sha=None):
    check_config(root/'config/tessellate-common.toml',workers)
    jars=sorted(p for p in (root/'mods').iterdir() if p.suffix.lower()=='.jar')
    targets={'tessellate','create'} if small else set(VERSIONS)
    if islands:targets.add('sable')
    if backpacks:targets.update(BACKPACKS,{'polymorph'})
    by_id={}
    spatial=[]
    fixture=None
    for path in jars:
        with zipfile.ZipFile(path) as archive:
            diagnostic=any(n.startswith('bench105/') for n in archive.namelist())
            if diagnostic or path.name.lower()=='regionstudy.jar':
                if fixture_sha is None or fixture or path.name!='regionstudy.jar' or not diagnostic or sha(path)!=fixture_sha:
                    raise ValueError('test fixture is not a server mod')
                fixture=path
            try:body=archive.read('META-INF/neoforge.mods.toml')
            except KeyError:continue
            entries=tomllib.loads(body.decode('utf-8-sig')).get('mods',[])
        for entry in entries:
            key=entry['modId']
            if key=='regionstudy' and path!=fixture:raise ValueError('unapproved regionstudy')
            if key=='sable_spatial_index':spatial.append(path)
            if key in {'skein','rnrgridreader','rnr_skein_bridge','be_tick_sleep','rnr_observed_sleep'}:
                raise ValueError(f'incompatible: {key}')
            if key not in VERSIONS and key!='rnrregions':continue
            if key in by_id:raise ValueError(f'duplicate: {key}')
            if key!='rnrregions' and (key not in targets or entry.get('version')!=VERSIONS[key]):
                raise ValueError(f'wrong version or profile: {key}')
            by_id[key]=path
    if fixture_sha is not None and not fixture:raise ValueError('missing test fixture')
    if by_id.keys()!=targets|{'rnrregions'}:
        raise ValueError(f'missing: {sorted((targets|{"rnrregions"})-by_id.keys())}')
    runtime=by_id['rnrregions']
    if sha(runtime)!=expected:raise ValueError('runtime hash')
    with zipfile.ZipFile(runtime) as archive:
        has_islands=check_runtime(archive,islands=islands,small=small,diagnostic=fixture is not None)
        if has_islands:
            if len(spatial)!=1 or sha(spatial[0])!=SPATIAL_SHA:
                raise ValueError("missing, duplicate or unverified Sable Spatial Index")
        pins=dict(line.split('=',1) for line in archive.read('rnr-regions.properties').decode().splitlines())
    if pins.keys()!=targets:raise ValueError('adapter manifest')
    if has_islands and not fixture and pins["sable"]!=SABLE:
        raise ValueError("unapproved Sable solver for a standalone island server")
    for key in sorted(targets):
        if sha(by_id[key])!=pins[key]:raise ValueError(f'changed bytes: {key}')
    return sorted(targets)
