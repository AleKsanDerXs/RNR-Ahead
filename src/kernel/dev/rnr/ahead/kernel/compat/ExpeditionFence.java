package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.Controller;
import java.util.Map;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.alex.expeditions.AdventureLife;
import ru.alex.expeditions.ArenaReset;
import ru.alex.expeditions.ParticipantRegistry;
import ru.alex.expeditions.ScenarioEngine;
import ru.alex.expeditions.StructureService;

@Mixin(value=ParticipantRegistry.class,remap=false)
abstract class ExpeditionFence {
    @Inject(method={"create","add","remove","start","state","close","archive"},at=@At("HEAD"),require=7)
    private void ahead$change(CallbackInfo ci){Controller.expeditionChange();}
}

@Mixin(value=AdventureLife.class,remap=false)
abstract class GuardFence {
    @Shadow @Final private Map<?,?> guards;
    @Shadow @Final private Map<?,?> tickets;
    @Shadow @Final private Map<?,?> sessions;

    @Inject(method={"guard","begin","close","recover","memberState","rescueReturn","resolveBodies","archive",
        "accept","revoke","checkpoint","leave"},at=@At("HEAD"),require=12)
    private void ahead$change(CallbackInfo ci){Controller.expeditionChange();}

    @Inject(method={"unguard","death","reconcile","logout","retryReturn","tick"},
        at=@At("HEAD"),require=6)
    private void ahead$existing(CallbackInfo ci){
        // These callbacks need a guard or a ticket. tick runs even with only closed history.
        if(!guards.isEmpty() || !tickets.isEmpty())Controller.expeditionChange();
    }

    @Inject(method="confirmBody",at=@At("HEAD"),require=1)
    private void ahead$body(CallbackInfo ci){
        if(!sessions.isEmpty())Controller.expeditionChange();
    }
}

@Mixin(value=ArenaReset.class,remap=false)
abstract class ArenaFence {
    @Shadow @Final private Map<?,?> areas;

    @Inject(method={
        "capture(Lnet/minecraft/server/MinecraftServer;Ljava/lang/String;)V",
        "capture(Lnet/minecraft/server/MinecraftServer;Lru/alex/expeditions/ScenarioDefinition;)V",
        "reserved","started","closed","forget","retry","archive","recover","stop","confirmBodies"},at=@At("HEAD"),require=11)
    private void ahead$change(CallbackInfo ci){Controller.expeditionChange();}

    // Workers may see a Corpse event in a pinned empty arena. The original loop is then empty.
    @Inject(method={"corpseJoined","corpseLeft"},at=@At("HEAD"),require=2)
    private void ahead$corpse(Entity entity,CallbackInfo ci){
        if(!areas.isEmpty())Controller.expeditionChange();
    }
}

@Mixin(value=ScenarioEngine.class,remap=false)
abstract class ScenarioFence {
    @Inject(method={"create","createSnapshot","bind","start","close","recover","purge","abort"},
        at=@At("HEAD"),require=8)
    private void ahead$change(CallbackInfo ci){Controller.expeditionChange();}
}

@Mixin(value=StructureService.class,remap=false)
abstract class StructureFence {
    @Inject(method="mutate",at=@At("HEAD"),require=1)
    private void ahead$mutate(CallbackInfoReturnable<?> ci){Controller.expeditionChange();}

    @Inject(method={"start","stop"},at=@At("HEAD"),require=2)
    private static void ahead$lifecycle(CallbackInfo ci){Controller.expeditionChange();}
}
