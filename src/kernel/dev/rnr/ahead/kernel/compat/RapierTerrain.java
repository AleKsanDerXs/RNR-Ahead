package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.kernel.ShipState;
import dev.rnr.ahead.kernel.Controller;
import dev.rnr.ahead.kernel.RapierSections;
import dev.rnr.ahead.kernel.ShipIslands;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline",remap=false)
abstract class RapierTerrain implements RapierSections.View {
    @WrapMethod(method="teleport",require=1,allow=1)
    private void ahead$teleport(PhysicsPipelineBody body,Vector3dc pos,Quaterniondc rot,Operation<Void> original){
        if(!(body instanceof ServerSubLevel ship)){
            original.call(body,pos,rot);
            return;
        }
        ShipState.guardChange(()->{
            ShipIslands.teleport(ship,pos,rot);
            original.call(body,pos,rot);
            return true;
        });
    }

    @Shadow protected abstract long getSceneHandle();
    @Unique private final RapierSections ahead$sections=new RapierSections();

    @Override public boolean ahead$unusedVoxel(int x,int y,int z){
        return ahead$sections.unused(getSceneHandle(),x>>4,y>>4,z>>4,x&15,y&15,z&15);
    }

    @Override public boolean ahead$untouchedScene(){
        return ahead$sections.untouched(getSceneHandle());
    }

    @Inject(method="init",at=@At("RETURN"),require=1,allow=1)
    private void ahead$scene(CallbackInfo ci){
        // Sable creates its pipeline before ServerLevel's server field has been assigned.
        ahead$sections.start(getSceneHandle(),Controller.sceneOwner());
    }

    // Cover a section before insertion and until native removal has completed.
    @Inject(method="handleChunkSectionAddition",require=1,allow=1,
        at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;addChunk(JIII[IZI)V"))
    private void ahead$upload(LevelChunkSection section,int x,int y,int z,boolean global,CallbackInfo ci){
        ahead$sections.upload(getSceneHandle(),x,y,z);
    }

    @Inject(method="handleChunkSectionRemoval",require=1,allow=1,
        at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;removeChunk(JIIIZ)V",
               shift=At.Shift.AFTER))
    private void ahead$remove(int x,int y,int z,CallbackInfo ci){
        ahead$sections.remove(getSceneHandle(),x,y,z);
    }

    // Keep mass changes, plot handling and all other Sable events outside this hook.
    @Inject(method="handleBlockChange",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private void ahead$outside(SectionPos section,LevelChunkSection chunk,int x,int y,int z,
                               BlockState before,BlockState after,CallbackInfo ci){
        if(Controller.islandTrial() && ahead$sections.unused(getSceneHandle(),section.x(),section.y(),section.z(),x,y,z))
            ci.cancel();
    }
}
