package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Terrain;
import org.spongepowered.asm.mixin.*;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(LevelChunkSection.class)
abstract class TerrainRevision implements Terrain.Revision {
    @Unique private volatile long ahead$revision;
    @Override public long ahead$revision() { return ahead$revision; }

    @Inject(method="setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
            at=@At("RETURN"))
    private void ahead$set(CallbackInfoReturnable<?> ci) { ahead$revision++; }

    @Inject(method={"read","recalcBlockCounts"}, at=@At("RETURN"))
    private void ahead$bulk(CallbackInfo ci) { ahead$revision++; }
}
