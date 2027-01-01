package dev.rnr.ahead.kernel;

import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.util.HexFormat;
import java.util.Properties;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.*;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.*;

@Mod(value="rnrregions",dist=Dist.DEDICATED_SERVER)
public final class Controller {
    private static final Logger LOG=LogUtils.getLogger();
    private static volatile MinecraftServer owner;
    private static volatile boolean running, transition;
    private static boolean insideTick, draining;
    private static boolean expeditions,activity,configReported;
    private static final boolean SERIAL_PACKS=Boolean.getBoolean("rnr.regions.serialBackpacks");
    private static volatile boolean shipFallback;
    static final boolean ISLANDS=Boolean.getBoolean("rnr.regions.sableIslands");
    private static String refusal, reason="waiting for startup";
    private static final String CONFIG_RELOAD="Tessellate config reload deferred. Restart to apply settings";
    private static final RegionAdmission admission=new RegionAdmission();
    private static final AdmissionChunks admissionChunks=new AdmissionChunks();
    private static final boolean RESUME_EXPEDITIONS=Boolean.getBoolean("rnr.regions.resumeAfterExpeditions");

    public Controller(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.LOWEST,this::starting);
        bus.addListener(EventPriority.LOWEST,this::started);
        bus.addListener(EventPriority.HIGHEST,this::stopping);
        bus.addListener(EventPriority.LOWEST,this::stopped);
        bus.addListener(EventPriority.LOWEST,this::pre);
        bus.addListener(EventPriority.HIGHEST,this::post);
        bus.addListener(this::commands);
        bus.addListener(SpawnWarmup::loaded);
    }

    private void starting(ServerAboutToStartEvent event){
        ConfigGate.attach();
        configReported=false;
        owner=event.getServer();
        Kernel.groupRuns=Boolean.getBoolean("rnr.regions.groupRuns");
        Kernel.passes=Kernel.slots=Kernel.remembered=0;
        Kernel.pagesReused=Kernel.pagesBuilt=Kernel.pagesCleared=0;
        TickerSwap.reset();
        SpawnPlan.reset();
        TrackHandoff.start();
        KineticHandoff.start();
        RadarOwner.reset();
        if(GroundUpdates.ENABLED)GroundUpdates.reset();
        if(ISLANDS){ShipIslands.reset();RapierSections.reset();}
        insideTick=transition=running=draining=shipFallback=false;
        admission.reset();
        Config.parallelTicking=false;
        Config.asyncRegionLoops=false;
        expeditions=ModList.get().isLoaded("expeditions");
        activity=ModList.get().isLoaded("chunkactivitytracker");
        refusal=verify();
        if(refusal==null)RadarDelivery.start(owner);
        SpawnWarmup.start(owner,refusal==null);
        BackpackLoads.start(owner,refusal==null && ModList.get().isLoaded("sophisticatedbackpacks"));
        if(refusal!=null)LOG.error("[RNR regions] {}",refusal);
    }

    private void started(ServerStartedEvent event){
        interlock(event.getServer(),"startup");
        if(!Boolean.getBoolean("rnr.regions") || refusal!=null)return;
        boolean follow=Boolean.getBoolean("rnr.regions.followShips");
        if(follow && (!ISLANDS || RadarDelivery.ENABLED)){
            reason="automatic follow requires Sable islands without Radar delivery";
            LOG.error("[RNR regions] {}",reason);
            return;
        }
        int tick=event.getServer().getTickCount();
        admission.request(follow?RegionAdmission.Mode.FOLLOW:RegionAdmission.Mode.START,tick,200);
        if(follow)LOG.info("[RNR regions] follow-ships startup tick={} earliest={}",tick,tick+200);
    }

    private void stopping(ServerStoppingEvent event){
        insideTick=false;
        interlock(event.getServer(),"shutdown");
        if(UnloadGuard.ENABLED && refusal==null)UnloadGuard.start();
        BackpackLoads.stop();
        SpawnWarmup.stop();
        LOG.info("[RNR groups] enabled={} passes={} slots={} hits={}",Kernel.groupRuns,Kernel.passes,Kernel.slots,Kernel.remembered);
        if(Kernel.OWNER_PAGES)LOG.info("[RNR pages] reused={} built={} cleared={}",
                Kernel.pagesReused,Kernel.pagesBuilt,Kernel.pagesCleared);
        if(TickerSwap.ENABLED)LOG.info("[RNR swaps] {}",TickerSwap.status());
        LOG.info("[RNR tracks] {}",TrackHandoff.status());
        LOG.info("[RNR kinetics] {}",KineticHandoff.status());
        if(RadarOwner.ENABLED)LOG.info("[RNR radar] {}",RadarOwner.status());
        if(RadarOwner.LINKS)LOG.info("[RNR links] {}",RadarOwner.linkStatus());
        if(GroundUpdates.ENABLED){
            LOG.info("[RNR terrain] {}",GroundUpdates.status());
            LOG.info("[RNR fluid] {}",GroundUpdates.fluidStatus());
            LOG.info("[RNR resolution] {}",GroundUpdates.resolution());
        }
        if(ISLANDS)LOG.info("[RNR sections] {}",RapierSections.status());
        if(RadarDelivery.ENABLED && refusal==null)LOG.info("[RNR delivery] {}",RadarDelivery.stop());
        owner=null;
    }

    private void stopped(ServerStoppedEvent event){
        try{UnloadGuard.finish();}finally{ConfigGate.detach();}
    }

    private static String verify(){
        var mods=ModList.get();
        if(mods.isLoaded("skein") || mods.isLoaded("rnr_skein_bridge"))return "Skein cannot share region ownership";
        // Parked ticks belong to one mutable wheel per level, even in the serial-lab build.
        if(mods.isLoaded("be_tick_sleep") || mods.isLoaded("rnr_observed_sleep"))
            return "shared sleep scheduler cannot share region ownership";
        try(InputStream in=Controller.class.getResourceAsStream("/rnr-regions.properties")){
            if(in==null)return "missing compatibility manifest";
            var pins=new Properties();
            pins.load(in);
            if(GroundUpdates.ENABLED && (!pins.containsKey("sable") ||
                    Controller.class.getResource("/rnr-sable-ground.marker")==null))
                return "missing Sable terrain adapter";
            if(SpawnPlan.AVAILABLE && (!ISLANDS || RadarDelivery.ENABLED ||
                    Controller.class.getResource("/rnr-owner-spawn.marker")==null))
                return "regional spawning requires the full island profile";
            boolean combined=Controller.class.getResource("/rnr-sable-radar.marker")!=null;
            if(combined!=(ISLANDS && RadarDelivery.ENABLED) ||
                    (ISLANDS && RadarOwner.ENABLED && (!RadarOwner.LINKS || Kernel.OWNER_PAGES)))
                return "combined Radar adapter requires island routing, Radar owner and frame delivery";
            if(ISLANDS && pins.containsKey("aeronautics_bundled") && (!RadarOwner.LINKS || Kernel.OWNER_PAGES))
                return "missing or conflicting Simulated links";
            if(ISLANDS && (!GroundUpdates.ENABLED || SERIAL_PACKS ||
                    Controller.class.getResource("/rnr-sable-islands.marker")==null ||
                    Controller.class.getResource("/rnr-ship-change.marker")==null))
                return "missing or conflicting Sable island adapter";
            if(TickerSwap.GRACE && !TickerSwap.ENABLED)return "ticker grace requires replacement adapter";
            if(TickerSwap.ENABLED && (RadarOwner.ENABLED || Controller.class.getResource("/rnr-ticker-swap.marker")==null
                    || !mods.getModContainerById("neoforge").map(c->c.getModInfo().getVersion().toString())
                            .filter("21.1.252"::equals).isPresent()))
                return "missing or conflicting replacement adapter";
            if(RadarOwner.ENABLED && !pins.containsKey("create_radar"))return "missing Radar owner adapter";
            if(RadarDelivery.ENABLED && (!RadarOwner.ENABLED ||
                    Controller.class.getResource("/rnr-radar-delivery.marker")==null))
                return "Radar delivery requires the experimental adapter and Radar owner";
            if(!pins.containsKey("tessellate") || !pins.containsKey("create"))return "incomplete manifest";
            var hash=MessageDigest.getInstance("SHA-256");
            for(String id:pins.stringPropertyNames()){
                var file=mods.getModFileById(id);
                if(file==null)return "missing dependency "+id;
                try(var stream=new DigestInputStream(Files.newInputStream(file.getFile().getFilePath()),hash)){
                    stream.transferTo(OutputStream.nullOutputStream());
                }
                if(!HexFormat.of().formatHex(hash.digest()).equals(pins.getProperty(id)))return "changed dependency "+id;
            }
            for(String id:new String[]{"expeditions","sable","tick_trims","chunkactivitytracker","powergrid","drivebywire","sophisticatedbackpacks","sophisticatedcore","polymorph","aeronautics_bundled","create_radar"})
                if(mods.isLoaded(id)!=pins.containsKey(id))return "wrong adapter set for "+id;
            return null;
        }catch(IOException|GeneralSecurityException|RuntimeException ex){
            LOG.error("[RNR regions] dependency verification failed",ex);
            return "unverified dependencies";
        }
    }

    public static boolean draining(){return draining;}
    static boolean regional(){return running || transition;}
    public static boolean running(){return running;}
    public static boolean islandTrial(){return ISLANDS && running;}
    public static Thread sceneOwner(){
        var server=owner;
        return server==null?null:server.getRunningThread();
    }
    public static boolean canGroup(){
        var server=owner;
        return running && server!=null && server.getRunningThread()==Thread.currentThread() && !Config.adaptiveThrottling;
    }
    public static boolean inline(){
        var server=owner;
        return transition && server!=null && server.isSameThread();
    }

    static boolean shipMode(){return shipFallback && !regional();}
    static boolean serialLoads(){
        return shipMode() && !draining && !Config.parallelTicking && !Config.asyncRegionLoops
            && ShipState.idle();
    }
    public static void expeditionChange(){
        if(!running && !shipFallback && !admission.following())return;
        if(!RESUME_EXPEDITIONS || !admission.following()){
            interlock(owner,"expedition change");
            return;
        }
        var server=owner;
        if(server==null || server.getRunningThread()!=Thread.currentThread())
            throw new IllegalStateException("off-thread expedition transition");
        boolean paused=admission.waitingForArena();
        admission.expedition(server.getTickCount());
        // Repeated guard callbacks only move the deadline while already fully serial.
        if(paused && !regional() && !shipFallback && !draining && !ArenaBridge.pinned()
                && !Config.parallelTicking && !Config.asyncRegionLoops)return;
        interlock(server,"expedition change",false,true);
    }

    public static void interlock(MinecraftServer server,String why){
        interlock(server,why,false);
    }
    static void shipInterlock(MinecraftServer server,String why){
        interlock(server,why,true);
    }
    static void motionChange(MinecraftServer server,String why){
        if(server!=owner || Thread.currentThread()!=server.getRunningThread())
            throw new IllegalStateException("off-thread motion change");
        admission.motion(server.getTickCount());
        interlock(server,why,true,true);
    }
    static void rosterChange(MinecraftServer server,String why){
        interlock(server,why,true,true);
    }
    static void serialChange(MinecraftServer server){
        if(server==owner && server.getRunningThread()==Thread.currentThread() && admission.following())
            admission.topology(server.getTickCount());
    }
    static void failedChange(){
        if(Thread.currentThread()==sceneOwner() && admission.following()){
            admission.stop();
            LOG.error("[RNR regions] ship change did not complete, automatic admission cancelled");
        }
    }
    private static void interlock(MinecraftServer server,String why,boolean ship){
        interlock(server,why,ship,false);
    }
    private static void interlock(MinecraftServer server,String why,boolean ship,boolean topology){
        if(server==null || server!=owner)return;
        if(server.getRunningThread()!=Thread.currentThread())throw new IllegalStateException("off-thread transition: "+why);
        if(topology)admission.topology(server.getTickCount());
        else admission.stop();
        try{RadarDelivery.flush();}
        catch(RuntimeException | Error failure){admission.stop();throw failure;}
        if(draining || (insideTick && transition)){
            if(!ship)shipFallback=false;
            return;
        }
        shipFallback=SERIAL_PACKS && ship && refusal==null && (regional() || shipFallback || ShipState.ACTIVE.equals(why));
        draining=true;
        try{
            if(insideTick && running){
                // The level may have already captured scheduled ticks and chunk work.
                // Keep the full-tick predicate true until all level callbacks have run.
                transition=true;
                RegionWorkers.awaitIdle();
                Config.asyncRegionLoops=false;
            }else{
                Kernel.switchTo(false,false,false);
                transition=false;
            }
            if(ISLANDS)ShipIslands.disarm();
            running=false;
            if(!transition){
                if(TickerSwap.ENABLED && !TickerSwap.checkStopped())
                    LOG.error("[RNR regions] registration replay fault, restart blocked in this session. {}",TickerSwap.status());
                TrackHandoff.clear();
                BackpackLoads.flush();
                ShipState.replay(server);
            }
            if(expeditions)ArenaBridge.release();
            reason=why;
            LOG.info("[RNR regions] {} ({})",transition?"finishing inline":"serial",why);
        }catch(RuntimeException | Error failure){
            admission.stop();
            throw failure;
        }finally{
            draining=false;
        }
    }

    private void post(ServerTickEvent.Post event){
        insideTick=false;
        if(transition)interlock(event.getServer(),reason,shipFallback,admission.following());
        else if(ShipState.pending())rosterChange(event.getServer(),"Simulated assembly");
        BackpackLoads.settle();
    }

    private static final class ActivityMaps {
        static boolean ready(MinecraftServer server){
            try{
                for(var level:server.getAllLevels()){
                    var key=level.dimension();
                    if(toni.chunkactivitytracker.data.ChunkActivityMap.instances.containsKey(key))continue;
                    // The cold path loads and saves files. Only initialize between ownership epochs.
                    if(running)return false;
                    if(toni.chunkactivitytracker.data.ChunkActivityMap.getOrCreateChunkMap(key)==null)return false;
                }
                return true;
            }catch(RuntimeException | LinkageError failure){
                LOG.error("[RNR regions] activity initialization failed",failure);
                return false;
            }
        }
    }

    private static String unsafe(MinecraftServer server){
        if(refusal!=null)return refusal;
        if(TickerSwap.ENABLED && TickerSwap.invalid())return "ticker registration replay fault";
        if(GroundUpdates.ENABLED && GroundUpdates.invalid())return "terrain delivery guard";
        if(SpawnPlan.failed())return "regional spawn reservation fault";
        if(ISLANDS && RapierSections.invalid())return "unverified Rapier section owner";
        if(ISLANDS && admission.following() && ShipIslands.faulted())return "previous island ownership fault";
        if(ConfigGate.changed())return CONFIG_RELOAD;
        if(!Config.regionsEnabled || !Config.scopedBlockEntityTicking || !Config.scopedEntityTicking
            || !Config.scopedScheduledTicks || !Config.scopedBlockEvents || !Config.threadLocalRandom
            || !Config.shardEntityStorage || Config.adaptiveThrottling || Config.parallelNaturalSpawning
            || !Config.directWorkerChunkReads || Config.serializeEntityTicks
            || Config.sectionShift!=2 || Config.mergeRadius!=2)
            return "unsupported Tessellate config";
        if(!RegionTracker.parallelAllowed())return "Tessellate degraded: "+RegionTracker.degradeReason();
        if(RegionTracker.unavailableChunks()!=0)return "previous unavailable chunk read";
        if(expeditions && !ArenaBridge.pin(server))return "expedition active or guard changed";
        String ship=ShipState.issue(server);
        if(ISLANDS && ShipIslands.armed()){
            if(!ShipState.ACTIVE.equals(ship) || !ShipIslands.ready(server))return "island ownership changed";
        }else if(ship!=null)return ship;
        if(activity && !ActivityMaps.ready(server))return "activity maps not ready";
        return null;
    }

    // Only the server tick boundary may acquire ownership. Refusal is sticky until operator retry.
    private void pre(ServerTickEvent.Pre event){
        if(event.getServer()!=owner)return;
        if(ShipState.pending())rosterChange(event.getServer(),"Simulated assembly");
        try{boundary(event.getServer());}
        catch(RuntimeException | Error failure){admission.stop();throw failure;}
        TrackHandoff.tick();
        SpawnWarmup.tick();
        BackpackLoads.tick();
        insideTick=true;
    }

    private static boolean admissionBacklog(){
        return BackpackLoads.outstanding() || BackpackLoads.busy()
            || RegionWorkers.anyTaskInFlight() || DeferredMainThreadWork.pendingCount()!=0;
    }

    private static void boundary(MinecraftServer server){
        if(ConfigGate.changed() && !configReported){
            configReported=true;
            LOG.error("[RNR regions] {}",CONFIG_RELOAD);
            interlock(server,CONFIG_RELOAD);
            return;
        }
        if(running){
            String issue=unsafe(server);
            if(ISLANDS && "island ownership changed".equals(issue) && ShipIslands.fenceAtBoundary(server))return;
            if(issue!=null || !Config.parallelTicking || !Config.asyncRegionLoops || !RegionWorkers.isRunning())
                interlock(server,issue!=null?issue:"worker state changed",ShipState.ACTIVE.equals(issue));
            return;
        }
        if(Config.parallelTicking || Config.asyncRegionLoops)interlock(server,"external config change");
        var ticket=admission.due(server.getTickCount());
        if(ticket==null)return;
        boolean resuming=admission.waitingForArena();
        if(resuming && !admission.arenaReady(ticket,server.getTickCount(),ArenaBridge.canResume(server)))return;
        // A start request must not force a cold chunk or steal a worker's pending writes.
        // Leave serial service active. Access, save, movement and stop still own their fences.
        if(!admission.quiescent(ticket, admissionBacklog()))return;
        Kernel.drain();
        // A cold Create/Simulated neighbor read can promote a chunk after the topology snapshot.
        // Delay admission while the player windows are still loading. Do not override blocked owners.
        if(!admission.quiescent(ticket, admissionBacklog() || !admissionChunks.ready(server)))return;
        shipFallback=false;
        if(ShipState.pending()){shipInterlock(server,"pending assembly before start");return;}
        String issue=unsafe(server);
        boolean ships=ticket.discover(ShipState.ACTIVE.equals(issue));
        if(ships && !ShipState.ACTIVE.equals(issue)){
            interlock(server,issue==null?"no active Sable ships":issue);
            return;
        }
        if(!ships && issue!=null){interlock(server,issue,ShipState.ACTIVE.equals(issue));return;}
        if(ships && ISLANDS && admission.following() && ShipIslands.inTransit(server)){
            admission.motion(server.getTickCount());
            if(expeditions)ArenaBridge.release();
            return;
        }
        if(!RegionWorkers.isRunning())RegionWorkers.start();
        if(!RegionWorkers.isRunning()){interlock(server,"worker pool unavailable");return;}
        Kernel.switchTo(true,true,true);
        // switchTo performs one last drain. No worker may dispatch before this check.
        if(!admission.current(ticket) || ShipState.pending() || ConfigGate.changed()){
            interlock(server,"start cancelled during drain");
            return;
        }
        if(ships && (!ISLANDS || (admission.following() && ShipIslands.faulted()) || !ShipIslands.discover(server))){
            interlock(server,"unsupported Sable ownership");
            return;
        }
        issue=unsafe(server);
        if(issue!=null || !admission.accept(ticket)){
            interlock(server,issue!=null?issue:"start changed during discovery");
            return;
        }
        running=true;
        if(resuming)LOG.info("[RNR regions] expedition resumed tick={}",server.getTickCount());
        if(admission.following())LOG.info("[RNR regions] follow-ships admitted ships={} tick={}",ShipIslands.activeShips(),server.getTickCount());
        reason="parallel";
        if(ships)LOG.info("[RNR regions] Sable ships={}",ShipIslands.activeShips());
        LOG.info("[RNR regions] parallel workers={}",RegionWorkers.poolSize());
    }

    private void commands(RegisterCommandsEvent event){
        var root=Commands.literal("rnrregions").requires(source->source.hasPermission(4));
        root.then(Commands.literal("prepare").then(Commands.argument("destination",
                net.minecraft.commands.arguments.coordinates.BlockPosArgument.blockPos()).executes(ctx -> {
            var source = ctx.getSource();
            var pos = net.minecraft.commands.arguments.coordinates.BlockPosArgument.getBlockPos(ctx, "destination");
            if (!Arrival.prepare(source.getLevel(), pos)) {
                source.sendFailure(Component.literal("Arrival hint rejected. Check bounds, regional mode and tick budget."));
                return 0;
            }
            source.sendSuccess(() -> Component.literal("Arrival hint submitted for 40 ticks."), false);
            return 1;
        })));
        for(String action:new String[]{"start","start-ships","follow-ships","stop","status","backpacks-on","backpacks-off","spawn-on","spawn-off","owner-spawn-on","owner-spawn-off","queues-watch","queues-on","queues-off"}){
            root.then(Commands.literal(action).executes(ctx->{
                var server=ctx.getSource().getServer();
                if(server!=owner || server.getRunningThread()!=Thread.currentThread())return 0;
                if(action.equals("stop")){SpawnWarmup.enable(false);interlock(server,"operator");}
                if(action.startsWith("queues-") && (!ISLANDS || !IslandQueues.select(action))){
                    ctx.getSource().sendFailure(Component.literal("Queue pilot unavailable, faulted or busy"));
                    return 0;
                }
                if(action.startsWith("spawn-") && !SpawnWarmup.enable(action.equals("spawn-on")))return 0;
                if(action.startsWith("owner-spawn-") && !SpawnPlan.enable(action.equals("owner-spawn-on"))){
                    ctx.getSource().sendFailure(Component.literal("Regional spawning unavailable or faulted"));
                    return 0;
                }
                boolean ships=action.equals("start-ships");
                boolean follow=action.equals("follow-ships");
                if((ships || follow) && (!ISLANDS || running || draining || transition || (follow && RadarDelivery.ENABLED))){
                    ctx.getSource().sendFailure(Component.literal("Requires idle server with Sable islands enabled"));
                    return 0;
                }
                if((ships || follow || action.equals("start")) && !running){
                    if(draining || transition)return 0;
                    if(TickerSwap.ENABLED && TickerSwap.invalid()){
                        ctx.getSource().sendFailure(Component.literal("Ticker registration replay fault"));
                        return 0;
                    }
                    if(refusal!=null || ConfigGate.changed()){
                        ctx.getSource().sendFailure(Component.literal(refusal!=null?refusal:CONFIG_RELOAD));
                        return 0;
                    }
                    admission.request(follow?RegionAdmission.Mode.FOLLOW:ships?RegionAdmission.Mode.SHIPS:
                        RegionAdmission.Mode.START,server.getTickCount(),1);
                }
                if(action.startsWith("backpacks-") && !BackpackLoads.enable(action.equals("backpacks-on")))return 0;
                String cause=refusal!=null?refusal:ConfigGate.changed()?CONFIG_RELOAD:reason;
                String status=admission.waitingForArena()?"serial (waiting for expeditions)":admission.pending()?"pending":running?"parallel":"serial ("+cause+")";
                String detail=BackpackLoads.status()+" "+admission.delayStatus()+" spawn: "+SpawnWarmup.status()+" owner-spawn: "+SpawnPlan.status()+" kinetics: "+KineticHandoff.status()
                    +(ISLANDS?" ships="+ShipIslands.activeShips()+" follow="+admission.following()+" "+ShipIslands.motionStatus():"");
                String queues=ISLANDS && IslandQueues.ENABLED?" "+IslandQueues.status():"";
                String swaps=TickerSwap.ENABLED?" swaps: "+TickerSwap.status():"";
                String radar=RadarOwner.ENABLED?" radar: "+RadarOwner.status():"";
                String delivery=RadarDelivery.ENABLED?" delivery: "+RadarDelivery.status():"";
                ctx.getSource().sendSuccess(()->Component.literal("RNR regions: "+status+" backpacks: "+detail+radar+delivery+swaps+queues),false);
                return 1;
            }));
        }
        event.getDispatcher().register(root);
    }
}
