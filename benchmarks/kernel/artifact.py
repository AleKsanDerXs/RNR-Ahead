"""Build the dedicated-server artifact from runtime sources only. No test classes on this classpath."""
import hashlib, json, os, subprocess, sys, tempfile, zipfile
from pathlib import Path

TESS="e0b79277e1fdf6906f29e2fce2d2a63c9f2dfb69c345075c6086c4ad4a38e5b9"
SABLE="2bd5723181c476101591228d8a46ee38205d236cddfcd735066bd77a156ea032"
NS="dev.rnr.ahead.kernel"
RUNTIME_VERSION="0.2.0-alpha.68"

def recognized_versions(first):
    return tuple(f"0.2.0-alpha.{n}" for n in range(first,int(RUNTIME_VERSION.rsplit(".",1)[1])+1))

DELIVERY=["DeliverWeapons","DeliverRegistry","DeliveryContacts","DeliveryEmitters",
          "DeliveryActions","DeliveryCommands","DeliveryServer","DeliveryChunk"]
CORE=["Owner","Dispatch","EmptyRules","KineticGuard","ConfigReload"]
POLYMORPH="polymorph-neoforge-1.2.0+1.21.1.jar"
ADAPTERS=["ActivityGuard","ArenaView","Resources","Circuit","LifeView","Intro","WireMap","WireRestore"]

VERSIONS={"polymorph":"1.2.0+1.21.1","tessellate":"1.2.13","create":"6.0.10","expeditions":"0.15.0","powergrid":"0.6.2",
          "tick_trims":"1.1.0","chunkactivitytracker":"1.0.1",
          "drivebywire":"0.3.0","sable":"2.0.6","aeronautics_bundled":"1.3.2","create_radar":"5.1.3-1.21.1",
          "sophisticatedbackpacks":"3.26.27","sophisticatedcore":"1.5.52"}
BACKPACKS={"sophisticatedbackpacks":"sophisticatedbackpacks-1.21.1-3.26.27.2292.jar",
           "sophisticatedcore":"sophisticatedcore-1.21.1-1.5.52.2544.jar"}

def verify_wire_calls(javac,wire,source):
    """Fail before packaging when a strict WireMap injection counts another method's calls."""
    import re
    javap=Path(javac).with_name("javap"+Path(javac).suffix)
    target="edn.stratodonut.drivebywire.wire.WireNetworkManager"
    raw=subprocess.check_output([javap,"-p","-c","-classpath",wire,target],text=True,errors="replace")
    methods=re.split(r"(?m)(?=^  [^ \n])",raw)
    wrappers=re.findall(r'@WrapOperation\(\s*method=(\{[^}]+\}|"\w+")\s*,\s*require=(\d+),\s*allow=(\d+),\s*'
                        r'at=@At\(value="INVOKE",target="Ljava/util/Map;([^"]+)"\)\)',source)
    if len(wrappers)!=3:
        raise ValueError("unrecognized WireMap wrappers")
    for selector,minimum,maximum,descriptor in wrappers:
        name,signature=descriptor.split("(",1)
        count=0
        for method in re.findall(r'"(\w+)"',selector):
            body,=[block for block in methods if (" "+method+"(") in block.partition("\n")[0]]
            count+=body.count("InterfaceMethod java/util/Map."+name+":("+signature)
        if count!=int(minimum) or count!=int(maximum):
            raise ValueError(f"WireMap {selector} {name}: {count} sites, expected {minimum}..{maximum}")


def build(javac,classpath,folder,tess,mods,proof,full,*,backpacks=False,delivery=False,ground=False,islands=False):
    if islands and not ground:raise ValueError("Sable islands require the terrain adapter")
    if ground and ((delivery and not islands) or not (full or islands and backpacks)):
        raise ValueError("use full Sable terrain or the integrated short islands profile")
    if delivery and not full:raise ValueError("Radar delivery requires the full assembly")
    pins={"tessellate":(tess,TESS)}
    names={"create":"create-1.21.1-6.0.10.jar"}
    if full:
        names.update(expeditions="expeditions-0.15.0.jar",powergrid="powergrid-mc1.21.1-0.6.2.jar",
                     tick_trims="tick-trims-1.21.1-1.1.0.jar",chunkactivitytracker="chunkactivitytracker-neoforge-1.0.1-1.21.1.jar",
                     drivebywire="drivebywire-0.3.0.jar",sable="sable-neoforge-1.21.1-2.0.6.jar",
                     aeronautics_bundled="create-aeronautics-bundled-1.21.1-1.3.2.jar",
                     create_radar="create_radar-5.1.3-1.21.1.jar")
        if proof[names["drivebywire"]]!="256600adcd4c811dba480752d76048a053760038ff0a45b37d5d3a0164145f8f":
            raise ValueError("unverified wire map write sites")
        if (proof[names["tick_trims"]]!="48f6e57aab26b966da43f88a66571baa13c1723b2441c88ae2eedb35a0bedcd3" or
            proof[names["chunkactivitytracker"]]!="4b0dc7252b626c80be0fb9e3e72ea3b461f33cdc66d6c08bad320a4ed4b864e3"):
            raise ValueError("unverified activity cache or miss path")
    if islands and not full:names["sable"]="sable-neoforge-1.21.1-2.0.6.jar"
    if full or backpacks:
        names.update(BACKPACKS,polymorph=POLYMORPH)
        if proof[POLYMORPH]!='4a09b7a3c8ea4f5b79acadb405a18140fe20d882e6930403c46cc7ad49c5ec06':raise ValueError('unverified Polymorph')
    for key,name in names.items():
        pins[key]=(mods/name,SABLE) if key=="sable" else (mods/name,proof[name])
    for key,(path,sha) in pins.items():
        if hashlib.sha256(path.read_bytes()).hexdigest()!=sha:
            raise ValueError(f"unverified {key}")
    if full:
        verify_wire_calls(javac,pins["drivebywire"][0],
                          Path("src/kernel/dev/rnr/ahead/kernel/compat/WireMap.java").read_text(encoding="utf8"))
    sources=sorted(Path("src/kernel/dev").rglob("*.java"))
    classes=folder/"runtime-classes"
    classes.mkdir()
    subprocess.run([javac,"--release","21","-proc:none","-encoding","UTF-8","-d",classes,
                    "-classpath",classpath,*sources],check=True)
    metadata=f'modLoader="javafml"\nloaderVersion="[4,)"\nlicense="All rights reserved"\n[[mods]]\nmodId="rnrregions"\nversion="{RUNTIME_VERSION}"\ndisplayName="RNR Ahead Regions"\n'
    for key in ["minecraft","neoforge",*pins]:
        versions={"minecraft":"[1.21.1]","neoforge":"[21.1,21.2)"}.get(key) or f"[{VERSIONS[key]}]"
        metadata+=f'\n[[dependencies.rnrregions]]\nmodId="{key}"\ntype="required"\nversionRange="{versions}"\nordering="AFTER"\nside="SERVER"\n'
    metadata+='\n[[dependencies.rnrregions]]\nmodId="skein"\ntype="incompatible"\nversionRange="[0,)"\nside="SERVER"\n'
    configs={"mixin":CORE+["ArrivalRequest","FinishInline","VisibleChunks","ReplayTail","ReplayScope"],"compat":["Tunnel","CurvedTrack"]}
    if full or backpacks:configs["compat"]+=["WorkerRecipes","BoundSource","RecipeTicker","SeparateTicker","ReceiverLoad","RegionalLoad","SerialLoad","RecipeBlock","BackpackRestore","BackpackSignal","BackpackSave","BackpackAutosave"]
    if full:
        configs["compat"]+=ADAPTERS+["SableVectors","SwivelIntent","PhysicsIntent","ShipGuard","ShipAllocation","ExpeditionFence","GuardFence","ArenaFence","StructureFence","PlayerEvents","ScenarioFence"]
    elif islands:
        configs["compat"]+=["SableVectors","ShipGuard","ShipAllocation"]
    if delivery:
        if pins["create_radar"][1]!="f06300fe8a5e663720f38944094b2f367d6912e15a4e1c6c0daf4369cb6d2c25":
            raise ValueError("unsupported Radar delivery target")
        configs["compat"]+=DELIVERY
    if ground:configs["compat"]+=["SableTerrain","BoundaryFluid"]
    if islands:configs["mixin"]+=["UnloadRetry","PromotionFence"]
    if islands and full:configs["mixin"]+=["SpawnCaps","SpawnDispatch"]
    if islands and full:configs["compat"]+=["SwivelLink","WinchLink"]
    if islands:configs["compat"]+=["FactoryMembership","ShipDispatch","ShipClaimGuard","ShipQuery","ShipRemoval","ShipChangeGuard","ShipMotionGuard","RapierTerrain"]
    suffix=("-islands" if islands else "-ground" if ground else "")+("-delivery" if delivery else "")
    jar=folder/(f"rnr-regions-{RUNTIME_VERSION}{suffix}.jar" if full else f"rnr-regions-small{suffix}.jar")
    with zipfile.ZipFile(jar,"x") as z:
        def add(name,data):
            z.writestr(zipfile.ZipInfo(name),data,compress_type=zipfile.ZIP_DEFLATED)
        for package,names in configs.items():
            name="rnrregions."+package+".json"
            metadata+=f'\n[[mixins]]\nconfig="{name}"\n'
            add(name,json.dumps(dict(required=True,package=NS+"."+package,minVersion="0.8",
                                     compatibilityLevel="JAVA_21",injectors=dict(defaultRequire=1),server=names)))
        if delivery:add("rnr-radar-delivery.marker",RUNTIME_VERSION)
        if ground:add("rnr-sable-ground.marker",RUNTIME_VERSION)
        if islands:
            add("rnr-sable-islands.marker",RUNTIME_VERSION)
            add("rnr-ship-change.marker",RUNTIME_VERSION)
        if delivery and islands:add("rnr-sable-radar.marker",RUNTIME_VERSION)
        if full and islands:
            add("rnr-ship-links.marker",RUNTIME_VERSION)
            add("rnr-owner-spawn.marker",RUNTIME_VERSION)
        if full or backpacks:add("rnr-ticker-swap.marker",RUNTIME_VERSION)
        add("META-INF/neoforge.mods.toml",metadata)
        add("rnr-regions.properties","".join(f"{key}={sha}\n" for key,(_,sha) in pins.items()))
        for path in sorted(classes.rglob("*.class")):
            name=path.relative_to(classes).as_posix()
            data=path.read_bytes()
            # The wrapper names the invocation in a descriptor. A direct method reference
            # would still contain the standalone constant pool name and fail this check.
            scan=data
            if name==NS.replace(".","/")+"/compat/BackpackRestore.class":
                descriptor=b"Lnet/minecraft/world/level/Level;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"
                if data.count(descriptor)!=1:raise ValueError("unexpected backpack hook")
                scan=data.replace(descriptor,b"")
            if not name.startswith("dev/rnr/ahead/kernel/") or any(marker in scan for marker in
                 (b"bench105",b"regionstudy",b"lab105",b"kernel.lab",b"ReadMargin",b"sites.txt",b"halt",b"setBlockAndUpdate")):
                raise ValueError("unexpected runtime content: "+name)
            add(name,data)
    with zipfile.ZipFile(jar) as z:
        if islands:
            hook=z.read("dev/rnr/ahead/kernel/compat/RapierTerrain.class")
            if b"getServer" in hook or b"sceneOwner" not in hook:
                raise ValueError("Rapier scene may access a partially constructed level")
        if z.testzip() or "dev/rnr/ahead/kernel/Controller.class" not in z.namelist():
            raise ValueError("broken archive")
    return jar
