package dev.rnr.ahead;

import java.util.IdentityHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import static dev.rnr.ahead.TerrainMask.*;

/** Only exact vanilla classes with immutable, context-free collision shapes. */
final class StaticGeometry {
    private final IdentityHashMap<BlockState,Byte> states=new IdentityHashMap<>();

    byte classify(BlockState state) {
        if (state==Blocks.AIR.defaultBlockState()) return AIR;
        if (state==Blocks.STONE.defaultBlockState()) return STONE;
        Byte value=states.get(state);
        if (value!=null) return value;
        byte code=inspect(state);
        // Treat solid or unknown contents as occupied. Only certify the outside shell:
        // BlockCollisions skips states that cannot protrude, except moving pistons.
        if (code==UNKNOWN && !state.hasLargeCollisionShape() && !state.is(Blocks.MOVING_PISTON))
            code=FULL;
        states.put(state,code);
        return code;
    }

    private static byte inspect(BlockState state) {
        Block block=state.getBlock();
        if (block==Blocks.CAVE_AIR || block==Blocks.VOID_AIR) return AIR;
        if (block==Blocks.COBBLESTONE || block==Blocks.ANDESITE || block==Blocks.GRANITE ||
            block==Blocks.DIORITE || block==Blocks.STONE_BRICKS || block==Blocks.DEEPSLATE ||
            block==Blocks.DIRT || block==Blocks.OAK_PLANKS) return STONE;
        Class<?> cls=block.getClass();
        if (cls!=SlabBlock.class && cls!=StairBlock.class && cls!=Block.class) return UNKNOWN;
        if (!state.getFluidState().isEmpty() || block.hasDynamicShape() ||
            !BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")) return UNKNOWN;
        var shape=state.getCollisionShape(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
        if (shape.isEmpty()) return UNKNOWN;
        int bits=0;
        for (var box:shape.toAabbs()) {
            if (box.minX<0 || box.minY<0 || box.minZ<0 || box.maxX>1 || box.maxY>1 || box.maxZ>1)
                return UNKNOWN;
            for (int i=0;i<8;i++) {
                double x=(i&1)*.5, z=(i&2)*.25, y=(i&4)*.125;
                if (box.intersects(x,y,z,x+.5,y+.5,z+.5)) bits|=1<<i;
            }
        }
        return bits==255 ? FULL : bits<=FULL ? UNKNOWN : (byte)bits;
    }
}
