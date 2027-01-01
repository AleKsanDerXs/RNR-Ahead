package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.ArenaBridge;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import ru.alex.expeditions.ExpeditionsMod;
import ru.alex.expeditions.StructureService;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.alex.expeditions.AdventureLife;
import ru.alex.expeditions.ParticipantRegistry;
import ru.alex.expeditions.IntroProtection;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import ru.alex.expeditions.ArenaEvents;
import ru.alex.expeditions.ArenaReset;
import org.patryk3211.powergrid.circuits.editor.CircuitDesignTableBlockEntity;

@Mixin(value=ArenaReset.class,remap=false)
abstract class ArenaView implements ArenaBridge.View {
    @Shadow @Final private Set<?> holdingResources;
    @Shadow @Final private Map<?,?> areas;
    public Map<?,?> ahead$areas(){return areas;}
    public Set<?> ahead$holding(){return holdingResources;}
}

@Mixin(value=ArenaEvents.class,remap=false)
abstract class Resources {
    // Replace only the SavedData lookup. Both original predicates still run.
    @Redirect(method={"tick","interact","placing","breaking","piston","join","leave","lambda$explosion$0"},
        require=8,at=@At(value="INVOKE",
        target="Lru/alex/expeditions/ArenaReset;get(Lnet/minecraft/server/MinecraftServer;)Lru/alex/expeditions/ArenaReset;"))
    private static ArenaReset ahead$arena(MinecraftServer server){return ArenaBridge.pinned()?ArenaBridge.resolve(server):ArenaReset.get(server);}

    // With no construction job, these predicates are false in the original implementation.
    @Redirect(method="tick",at=@At(value="INVOKE",
        target="Lru/alex/expeditions/StructureService;holdsResource(Lnet/minecraft/world/entity/Entity;)Z"))
    private static boolean ahead$holds(Entity entity){
        return !ArenaBridge.idleWorker(entity.getServer()) && StructureService.holdsResource(entity);
    }

    @Redirect(method={"interact","breaking"},require=2,at=@At(value="INVOKE",
        target="Lru/alex/expeditions/StructureService;recoveryAccess(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/BlockPos;)Z"))
    private static boolean ahead$recovery(ServerPlayer player,BlockPos pos){
        return !ArenaBridge.idleWorker(player.server) && StructureService.recoveryAccess(player,pos);
    }

    // ScenarioEngine.interact returns immediately without a current run. Main thread checks that
    // there are no open runs before every epoch. Do not query ParticipantRegistry from a worker.
    @Inject(method="objective",at=@At("HEAD"),cancellable=true)
    private static void ahead$objective(PlayerInteractEvent.RightClickBlock event, CallbackInfo ci){
        if(event.getEntity() instanceof ServerPlayer player && ArenaBridge.pinned() && !player.server.isSameThread()){
            ArenaBridge.resolve(player.server);
            ci.cancel();
        }
    }
}

@Mixin(value=CircuitDesignTableBlockEntity.class,remap=false)
abstract class Circuit {
    @Redirect(method="read",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;registryAccess()Lnet/minecraft/core/RegistryAccess;"))
    private RegistryAccess ahead$registries(Level level, CompoundTag tag, HolderLookup.Provider provider, boolean packet){
        if(level!=null)return level.registryAccess();
        if(provider instanceof RegistryAccess access)return access;
        throw new IllegalStateException("unbound circuit without registry");
    }
}

@Mixin(value=AdventureLife.class,remap=false)
abstract class LifeView implements ArenaBridge.Life {
    @Shadow @Final private Map<UUID,?> guards;
    @Shadow @Final private Map<?,?> tickets;
    @Shadow @Final private Map<?,?> sessions;
    @Shadow @Final private Map<?,?> consent;
    @Shadow public abstract boolean canArchive(String id);
    public boolean ahead$idle(ParticipantRegistry registry){
        if(!guards.isEmpty() || !tickets.isEmpty() || !consent.isEmpty())return false;
        try{
            for(Object key:sessions.keySet()){
                if(!(key instanceof String id) || !canArchive(id) || registry.run(id).open())return false;
            }
            return true;
        }catch(RuntimeException orphan){return false;}
    }
    public Map<UUID,?> ahead$guards(){return guards;}
}

@Mixin(value=IntroProtection.class,remap=false)
abstract class Intro {
    @Inject(method="frozen",at=@At("HEAD"),cancellable=true)
    private static void ahead$check(Entity target,CallbackInfoReturnable<Boolean> result){
        if(target instanceof ServerPlayer player && ArenaBridge.pinned() && !player.server.isSameThread())
            result.setReturnValue(ArenaBridge.guarded(player.server,player.getUUID()));
    }
}

@Mixin(value=ExpeditionsMod.class,remap=false)
abstract class PlayerEvents {
    // At strict idle there is no PvP execution or current run. Preserve other event listeners.
    @Inject(method="pvpDamage",at=@At("HEAD"),cancellable=true)
    private void ahead$pvp(LivingIncomingDamageEvent event,CallbackInfo ci){
        if(event.getEntity() instanceof ServerPlayer player && ArenaBridge.idleWorker(player.server))ci.cancel();
    }

    @Inject(method="death",at=@At("HEAD"),cancellable=true)
    private void ahead$death(LivingDeathEvent event,CallbackInfo ci){
        if(event.getEntity() instanceof ServerPlayer player && ArenaBridge.idleWorker(player.server))ci.cancel();
    }
}
