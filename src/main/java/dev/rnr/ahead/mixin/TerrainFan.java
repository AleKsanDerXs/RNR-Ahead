package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Terrain;
import org.spongepowered.asm.mixin.*;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

@Pseudo
@Mixin(targets="com.simibubi.create.content.kinetics.fan.AirCurrent",remap=false)
abstract class TerrainFan {
    @WrapMethod(method="getFlowLimit")
    private static float ahead$flow(Level level, BlockPos pos, float range, Direction dir, Operation<Float> original) {
        if (!Terrain.flow(level,pos,range,dir)) return original.call(level,pos,range,dir);
        if (Terrain.apply()) return range;
        float actual=original.call(level,pos,range,dir);
        if (actual!=range) Terrain.mismatch("Create fan");
        return actual;
    }
}
