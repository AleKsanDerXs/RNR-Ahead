package dev.rnr.ahead.kernel;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.alex.expeditions.AdventureLife;
import ru.alex.expeditions.ArenaReset;
import ru.alex.expeditions.ParticipantRegistry;
import ru.alex.expeditions.ScenarioEngine;
import ru.alex.expeditions.StructureService;

/** Publish protection state only for the lifetime of a fenced regional epoch. */
public final class ArenaBridge {
    private ArenaBridge(){}
    public interface View { Set<?> ahead$holding(); Map<?,?> ahead$areas(); }
    public interface Life {
        Map<UUID,?> ahead$guards();
        boolean ahead$idle(ParticipantRegistry registry);
    }
    private record Pinned(MinecraftServer server, ArenaReset reset, Set<UUID> guarded, boolean idle){}
    private static volatile Pinned published;

    public static void release(){published=null;}
    public static boolean pinned(){return published!=null;}

    // Preserve the original archive harness, which snapshots a stable set of guards.
    public static void check(MinecraftServer server){
        if(!pin(server,false))throw new IllegalStateException("arena or guards changed");
    }
    // A delayed admission must not publish a guard snapshot before the last drain.
    // Runs survive close and server restarts. Only known terminal states are safe.
    private static boolean runsIdle(MinecraftServer server,boolean allowHistory){
        for(var run:ParticipantRegistry.get(server).runs()){
            if(!allowHistory || (run.status()!=ParticipantRegistry.Status.FINISHED
                    && run.status()!=ParticipantRegistry.Status.ABORTED))return false;
        }
        return true;
    }

    static boolean canResume(MinecraftServer server){
        if(server.getRunningThread()!=Thread.currentThread() || published!=null)return false;
        if(!runsIdle(server,true))return false;
        ArenaReset reset=ArenaReset.get(server);
        return empty(reset) && idle(server,reset,(Life)(Object)AdventureLife.get(server));
    }
    private static boolean idle(MinecraftServer server,ArenaReset reset,Life life){
        return life.ahead$idle(ParticipantRegistry.get(server)) && IdleChecks.idle(server,reset);
    }
    public static boolean pin(MinecraftServer server){return pin(server,true);}
    private static boolean pin(MinecraftServer server,boolean idle){
        if(!server.isSameThread())throw new IllegalStateException("arena snapshot off thread");
        if(!runsIdle(server,idle))return false;
        ArenaReset reset=ArenaReset.get(server);
        Pinned old=published;
        if(!empty(reset))return false;
        var life=(Life)(Object)AdventureLife.get(server);
        if(idle && !idle(server,reset,life))return false;
        var keys=life.ahead$guards().keySet();
        if(old==null)published=new Pinned(server,reset,Set.copyOf(keys),idle);
        else if(old.server!=server || old.reset!=reset || old.idle!=idle || !old.guarded.equals(keys))return false;
        return true;
    }
    private static boolean empty(ArenaReset reset){
        var arena=(View)(Object)reset;
        return arena.ahead$holding().isEmpty() && arena.ahead$areas().isEmpty();
    }
    public static boolean idleWorker(MinecraftServer server){
        var pin=published;
        return pin!=null && pin.idle && pin.server==server && !server.isSameThread();
    }
    public static boolean guarded(MinecraftServer server, UUID id){
        var pin=published;
        if(pin==null || pin.server!=server)throw new IllegalStateException("unpublished guards");
        return pin.guarded.contains(id);
    }
    public static ArenaReset resolve(MinecraftServer server){
        if(server.isSameThread())return ArenaReset.get(server);
        var pin=published;
        if(pin==null || pin.server!=server)throw new IllegalStateException("unpublished arena");
        if(!pin.idle && !empty(pin.reset))throw new IllegalStateException("arena changed during archive work");
        return pin.reset;
    }

    /** Access private job types only on the server thread. Any layout change disables admission. */
    private static final class IdleChecks {
        private record Fields(Field arenaJob, Field arenaMutating, Field running,
                              Field jobs, Field structureMutating, Field phase){}
        private static final Set<String> TERMINAL=Set.of("READY","UNDONE","CANCELLED","FAILED","RELEASED");
        private static final Fields FIELDS=resolveFields();

        private static Field field(Class<?> owner,String name) throws ReflectiveOperationException{
            var field=owner.getDeclaredField(name);
            if(!field.trySetAccessible())throw new IllegalAccessException(name);
            return field;
        }
        private static Fields resolveFields(){
            try {
                Field running=field(StructureService.class,"running");
                return new Fields(field(ArenaReset.class,"job"),field(ArenaReset.class,"mutating"),
                    running,field(StructureService.class,"jobs"),
                    field(StructureService.class,"mutating"),field(running.getType(),"phase"));
            }catch(ReflectiveOperationException | RuntimeException ex){return null;}
        }
        static boolean idle(MinecraftServer server,ArenaReset arena){
            var f=FIELDS;
            if(f==null || arena.archiveBusy())return false;
            try {
                if(f.arenaJob.get(arena)!=null || f.arenaMutating.getBoolean(arena))return false;
                if(!ScenarioEngine.get(server).openRuns().isEmpty())return false;
                var structure=StructureService.get(server);
                if(f.running.get(structure)!=null || f.structureMutating.getBoolean(structure))return false;
                for(var job:((Map<?,?>)f.jobs.get(structure)).values())
                    if(!TERMINAL.contains(f.phase.get(job)))return false;
                return true;
            }catch(ReflectiveOperationException | RuntimeException ex){return false;}
        }
    }
}
