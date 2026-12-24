import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.HashMap;
import java.util.Map;
import jdk.jfr.consumer.RecordingFile;

/** Inclusive stack counts for the chunks and spatial predictors. Categories overlap. */
public class ReadDemand {
    private static final Set<String> WAITS=Set.of("jdk.ThreadPark", "jdk.JavaMonitorEnter", "jdk.JavaMonitorWait");
    public static void main(String[] paths) throws Exception {
        var machines=new HashMap<String,Integer>();
        var calls=new HashMap<String,Integer>();
        System.out.println("file,main,createTicker,createChunk,createManaged,entities,collisions,paths,anySpatial,createSpatial,createOffMain,createWithoutChunks,cache,managed,skeinRandom,chunkWaitMs,createWaitMs,wire,wireChunk,wireManaged");
        for (String path : paths) {
            long main=0, ticks=0, chunks=0, waits=0, entities=0, collisions=0, pathsCount=0;
            long spatial=0, factorySpatial=0, elsewhere=0, local=0;
            long wire=0, wireChunk=0, wireManaged=0, cache=0, managed=0, random=0, chunkWaitNs=0, createWaitNs=0;
            try (var recording = new RecordingFile(Path.of(path))) {
                while (recording.hasMoreEvents()) {
                    var event = recording.readEvent();
                    String kind=event.getEventType().getName();
                    boolean sample=kind.equals("jdk.ExecutionSample");
                    if ((!sample && !WAITS.contains(kind)) || event.getStackTrace()==null) continue;
                    var thread=sample?event.getThread("sampledThread"):event.getThread();
                    if (thread==null) continue;
                    String owner=null,inner=null;
                    boolean notifyWire=false, skeinRandom=false, ticker=false, chunk=false, block=false, query=false, collision=false, route=false;
                    for (var frame : event.getStackTrace().getFrames()) {
                        var method=frame.getMethod();
                        if (method==null) continue;
                        String type=method.getType().getName(), name=method.getName();
                        notifyWire |= type.equals("edn.stratodonut.drivebywire.WireCommonEvents") && name.equals("onNeighborNotify");
                        skeinRandom |= name.contains("skein$writeRandValue");
                        if (!ticker && type.startsWith("com.simibubi.create.") && !type.endsWith(".SmartBlockEntityTicker")) {
                            String simple=type.substring(type.lastIndexOf('.')+1);
                            if (inner==null) inner=simple+"."+name;
                            if (simple.endsWith("BlockEntity") && name.equals("tick")) owner=simple;
                        }
                        ticker |= type.endsWith(".SmartBlockEntityTicker") && name.equals("tick");
                        chunk |= type.endsWith(".ServerChunkCache") && name.equals("getChunk");
                        block |= name.equals("managedBlock");
                        query |= type.startsWith("net.minecraft.") &&
                                (name.equals("getEntities") || name.equals("getEntitiesOfClass") || name.equals("getEntitiesOfType"));
                        collision |= type.endsWith(".BlockCollisions") || name.equals("getBlockCollisions") ||
                                type.endsWith(".Entity") && (name.equals("collide") || name.equals("collideBoundingBox"));
                        route |= type.startsWith("net.minecraft.world.level.pathfinder.") || type.endsWith(".PathNavigation") && name.equals("createPath");
                    }
                    if (!"Server thread".equals(thread.getJavaName())) {
                        if (sample && ticker) elsewhere++;
                        continue;
                    }
                    if (!sample) {
                        if (chunk) chunkWaitNs+=event.getDuration().toNanos();
                        if (chunk && ticker) createWaitNs+=event.getDuration().toNanos();
                        continue;
                    }
                    main++;
                    if (notifyWire) wire++;
                    if (notifyWire && chunk) wireChunk++;
                    if (notifyWire && chunk && block) wireManaged++;
                    if (chunk) cache++;
                    if (chunk && block) managed++;
                    if (skeinRandom) random++;
                    if (query) entities++;
                    if (collision) collisions++;
                    if (route) pathsCount++;
                    if (query || collision || route) spatial++;
                    if (!ticker) continue;
                    ticks++;
                    machines.merge(owner==null?"other":owner,1,Integer::sum);
                    calls.merge(inner==null?"other":inner,1,Integer::sum);
                    if (chunk) chunks++;
                    else local++;
                    if (chunk && block) waits++;
                    if (query || collision || route) factorySpatial++;
                }
            }
            System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f,%d,%d,%d%n",
                    Path.of(path).getFileName(),main,ticks,chunks,waits,entities,collisions,pathsCount,
                    spatial,factorySpatial,elsewhere,local,cache,managed,random,chunkWaitNs/1e6,createWaitNs/1e6,wire,wireChunk,wireManaged);
        }
        for (var group : java.util.List.of(machines,calls)) {
            System.err.println(group==machines?"Outermost Create block entity tick":"Innermost Create frame");
            group.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed()
                    .thenComparing(Map.Entry.comparingByKey())).limit(15)
                    .forEach(e->System.err.println(e.getKey()+" "+e.getValue()));
        }
    }
}
